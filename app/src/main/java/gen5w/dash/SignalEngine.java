package gen5w.dash;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Holds every signal's history. Sources push raw readings by source key; the engine maps them to named
 * signals (scale/offset), then evaluates derived signals. Thread-safe.
 */
public final class SignalEngine {
    public static final int CAPACITY = 12000;
    public static final int RAW_CAPACITY = 1200;
    /** Gaps longer than this (app backgrounded, source lost) are not integrated across. */
    public static final long MAX_INTEGRATION_GAP_MS = 5000;

    private static final class Derived {
        final Model.DerivedDef def;
        final Expr expr;
        double accum;      // for integrate
        long lastT = -1;
        double base = Double.NaN;   // for delta: first value seen
        int state;                  // for schmitt: -1, 0, +1
        double lastGood = Double.NaN;   // for hold
        final java.util.ArrayList<double[]> hist = new java.util.ArrayList<>();   // for derive: (t, value)
        Derived(Model.DerivedDef def) {
            this.def = def;
            this.expr = def.expr == null ? null : Expr.parse(def.expr);
        }
    }

    private final Map<String, Series> series = new LinkedHashMap<>();
    private final Map<String, String> units = new HashMap<>();
    private final Map<String, String> labels = new HashMap<>();
    private final Map<String, List<Model.SignalDef>> bySource = new HashMap<>();
    private final List<Derived> derived = new ArrayList<>();
    private final Map<String, Double> current = new HashMap<>();

    /** Replaces mappings and derived definitions (history for kept names is preserved). */
    public synchronized void configure(List<Model.Dashboard> dashboards) {
        bySource.clear();
        derived.clear();
        for (Model.Dashboard d : dashboards) {
            for (Model.SignalDef s : d.signals.values()) {
                List<Model.SignalDef> l = bySource.get(s.source);
                if (l == null) bySource.put(s.source, l = new ArrayList<>());
                boolean dup = false;
                for (Model.SignalDef o : l) if (o.name.equals(s.name)) dup = true;
                if (!dup) l.add(s);
                units.put(s.name, s.unit);
                labels.put(s.name, s.label);
            }
            for (Model.DerivedDef e : d.derived) {
                boolean dup = false;
                for (Derived o : derived) if (o.def.name.equals(e.name)) dup = true;
                if (dup) continue;
                derived.add(new Derived(e));
                units.put(e.name, e.unit);
                labels.put(e.name, e.label);
            }
        }
    }

    /** Raw source keys that need polling to feed the configured signals. */
    public synchronized Set<String> sourceKeys() {
        return new LinkedHashSet<>(bySource.keySet());
    }

    public synchronized Series series(String name) {
        Series s = series.get(name);
        if (s == null) series.put(name, s = new Series(name.startsWith("raw:") ? RAW_CAPACITY : CAPACITY));
        return s;
    }

    public synchronized String unit(String name) {
        String u = units.get(name);
        return u == null ? "" : u;
    }

    public synchronized String label(String name) {
        String l = labels.get(name);
        return l == null ? name : l;
    }

    /** A raw reading from a source key at time {@code t} (ms, monotonic). */
    public void onRaw(String key, double value, long t) {
        List<Model.SignalDef> targets;
        synchronized (this) { targets = bySource.get(key); }
        series("raw:" + key).add(t, value);
        if (targets == null) return;
        for (Model.SignalDef s : targets) {
            double v = value;
            if (s.signedBits > 0) {
                double full = Math.pow(2, s.signedBits);
                if (v >= full / 2 && v < full) v -= full;
            }
            putDirect(s.name, v * s.scale + s.offset, t);
        }
    }

    /** Sets a named signal directly (demo source, or sources that already produce final units). */
    public void putDirect(String name, double value, long t) {
        series(name).add(t, value);
        synchronized (this) { current.put(name, value); }
    }

    /** Call after a batch of readings: evaluates derived signals at time {@code t}. */
    public void evaluateDerived(long t) {
        List<Derived> list;
        synchronized (this) { list = new ArrayList<>(derived); }
        Expr.Resolver r = new Expr.Resolver() {
            @Override public double get(String name) {
                synchronized (SignalEngine.this) {
                    Double v = current.get(name);
                    return v == null ? Double.NaN : v;
                }
            }
        };
        for (Derived d : list) {
            double v;
            if (d.expr != null) {
                v = d.expr.eval(r);
            } else if (d.def.derive != null) {
                v = derivative(d, r.get(d.def.derive), t);
            } else if (d.def.delta != null) {
                double in = r.get(d.def.delta);
                if (Double.isNaN(d.base) && !Double.isNaN(in)) d.base = in;
                v = Double.isNaN(in) ? Double.NaN : (in - d.base) * d.def.factor;
            } else if (d.def.schmitt != null) {
                double in = r.get(d.def.schmitt);
                if (Double.isNaN(in)) v = Double.NaN;
                else {
                    if (d.state == 0) d.state = in >= d.def.enter ? 1 : in <= -d.def.enter ? -1 : 0;
                    else if (d.state > 0 && in < d.def.exit) d.state = 0;
                    else if (d.state < 0 && in > -d.def.exit) d.state = 0;
                    v = d.state;
                }
            } else {
                double in = r.get(d.def.integrate);
                if (!Double.isNaN(in) && d.lastT >= 0 && t > d.lastT && t - d.lastT <= MAX_INTEGRATION_GAP_MS) {
                    d.accum += in * (t - d.lastT) / 3600000.0;
                }
                d.lastT = Double.isNaN(in) ? -1 : t;
                v = d.accum;
            }
            boolean ok = !Double.isNaN(v) && !Double.isInfinite(v);
            if (ok) d.lastGood = v;
            else if (d.def.hold && !Double.isNaN(d.lastGood)) { v = d.lastGood; ok = true; }
            if (ok) putDirect(d.def.name, v, t);
        }
    }

    /** Declared (mapped/derived) signal names plus any that have been fed directly; sorted. */
    public synchronized java.util.List<String> signalNames() {
        java.util.TreeSet<String> names = new java.util.TreeSet<>(units.keySet());
        names.addAll(current.keySet());
        return new ArrayList<>(names);
    }

    /** Rate of change of a held signal over a sliding window, in units per hour times factor. NaN until half a window of history. */
    private static double derivative(Derived d, double in, long t) {
        long window = (long) (d.def.windowS * 1000);
        if (Double.isNaN(in)) { d.hist.clear(); return Double.NaN; }
        long every = Math.max(250, window / 400);   // long windows are sampled more coarsely to bound memory
        if (d.hist.isEmpty() || t - d.hist.get(d.hist.size() - 1)[0] >= every) d.hist.add(new double[]{t, in});
        // keep one sample at or before the window start
        while (d.hist.size() > 1 && d.hist.get(1)[0] <= t - window) d.hist.remove(0);
        double[] first = d.hist.get(0);
        long span = t - (long) first[0];
        if (span < window / 2) return Double.NaN;
        return (in - first[1]) / (span / 3600000.0) * d.def.factor;
    }

    /** Latest value of a signal, NaN if never seen. */
    public synchronized double latest(String name) {
        Double v = current.get(name);
        return v == null ? Double.NaN : v;
    }

    public synchronized void clearHistory() {
        series.clear();
        current.clear();
        for (Derived d : derived) { d.accum = 0; d.lastT = -1; d.hist.clear(); d.base = Double.NaN; d.state = 0; d.lastGood = Double.NaN; }
    }
}
