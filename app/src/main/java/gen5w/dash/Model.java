package gen5w.dash;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Dashboard definition (parsed from JSON). Pure data; no Android types so it is unit-testable. */
public final class Model {
    private Model() {}

    public static final int[] PALETTE = {
        0xFF73BF69, 0xFF5794F2, 0xFFFF9830, 0xFFB877D9, 0xFFF2CC0C, 0xFF19C3D2, 0xFFF2495C, 0xFFFADE2A
    };

    /** A named signal fed from a raw source key: value = raw * scale + offset. */
    public static final class SignalDef {
        public String name, source, unit = "", label;
        public double scale = 1, offset = 0;
        /** if > 0, the raw value is a two's-complement integer of this many bits (e.g. 10: 1023 means -1) */
        public int signedBits = 0;
    }

    /** A signal computed from other signals. Either {@code expr}, or {@code integrate} (value integrated over hours). */
    public static final class DerivedDef {
        public String name, expr, integrate, derive, delta, schmitt, unit = "", label;
        public double windowS = 30, factor = 1;
        /** when the value is unavailable (e.g. efficiency while stopped), keep showing the last good one */
        public boolean hold;
        /** schmitt: switch to +1/-1 beyond +-enter, back to 0 only inside +-exit (hysteresis) */
        public double enter = 1, exit = 0.5;
    }

    public static final class Threshold {
        public double value;
        public int color;
    }

    public static final class SeriesDef {
        public String signal, label, unit;
        public int color;
        public boolean fill;
    }

    public static final class PanelDef {
        public String type = "timeseries", title = "";
        public int x, y, w = 6, h = 6;
        public double min = Double.NaN, max = Double.NaN;
        public int decimals = -1;
        public boolean spark;
        public String unit;
        /** stat: text shown instead of the number when the value rounds to the key (e.g. -1 -> "WORSENING") */
        public Map<Long, String> texts = new LinkedHashMap<>();
        public List<SeriesDef> series = new ArrayList<>();
        public List<Threshold> thresholds = new ArrayList<>();
    }

    public static final class Dashboard {
        public String id, title;
        public int order = 100;
        public Map<String, SignalDef> signals = new LinkedHashMap<>();
        public List<DerivedDef> derived = new ArrayList<>();
        public List<PanelDef> panels = new ArrayList<>();
        public int rows() {
            int r = 1;
            for (PanelDef p : panels) r = Math.max(r, p.y + p.h);
            return r;
        }
    }

    public static final int GRID_COLUMNS = 24;

    public static int parseColor(String s, int fallback) {
        if (s == null) return fallback;
        s = s.trim();
        if (s.startsWith("#")) s = s.substring(1);
        try {
            long v = Long.parseLong(s, 16);
            if (s.length() == 6) return (int) (0xFF000000L | v);
            if (s.length() == 8) return (int) v;
        } catch (NumberFormatException ignored) { }
        return fallback;
    }

    public static Dashboard parse(String id, String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        Dashboard d = new Dashboard();
        d.id = id;
        d.title = root.optString("title", id);
        d.order = root.optInt("order", 100);

        JSONObject sigs = root.optJSONObject("signals");
        if (sigs != null) {
            JSONArray names = sigs.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String name = names.getString(i);
                JSONObject o = sigs.getJSONObject(name);
                SignalDef s = new SignalDef();
                s.name = name;
                s.source = o.getString("source");
                s.unit = o.optString("unit", "");
                s.label = o.optString("label", name);
                s.scale = o.optDouble("scale", 1);
                s.offset = o.optDouble("offset", 0);
                s.signedBits = o.optInt("signed_bits", 0);
                if (s.signedBits < 0 || s.signedBits > 31) throw new JSONException("signal '" + name + "': signed_bits must be 0..31");
                d.signals.put(name, s);
            }
        }
        JSONArray der = root.optJSONArray("derived");
        for (int i = 0; der != null && i < der.length(); i++) {
            JSONObject o = der.getJSONObject(i);
            DerivedDef e = new DerivedDef();
            e.name = o.getString("name");
            e.expr = o.optString("expr", null);
            e.integrate = o.optString("integrate", null);
            e.derive = o.optString("derive", null);
            e.delta = o.optString("delta", null);
            e.schmitt = o.optString("schmitt", null);
            e.enter = o.optDouble("enter", 1);
            e.exit = o.optDouble("exit", e.enter / 2);
            e.hold = o.optBoolean("hold", false);
            e.windowS = o.optDouble("window_s", 30);
            e.factor = o.optDouble("factor", 1);
            if (e.expr == null && e.integrate == null && e.derive == null && e.delta == null && e.schmitt == null) throw new JSONException("derived '" + e.name + "' needs expr, integrate, derive, delta or schmitt");
            if (e.derive != null && (e.windowS < 1 || e.windowS > 3600)) throw new JSONException("derived '" + e.name + "': window_s must be 1..3600");
            if (e.schmitt != null && (!(e.enter > 0) || e.exit < 0 || e.exit >= e.enter)) throw new JSONException("derived '" + e.name + "': need 0 <= exit < enter");
            if (e.expr != null) Expr.parse(e.expr); // validate now, not at runtime
            e.unit = o.optString("unit", "");
            e.label = o.optString("label", e.name);
            d.derived.add(e);
        }
        JSONArray panels = root.optJSONArray("panels");
        for (int i = 0; panels != null && i < panels.length(); i++) {
            JSONObject o = panels.getJSONObject(i);
            PanelDef p = new PanelDef();
            p.type = o.optString("type", "timeseries");
            p.title = o.optString("title", "");
            JSONArray pos = o.optJSONArray("pos");
            if (pos != null && pos.length() == 4) {
                p.x = pos.getInt(0); p.y = pos.getInt(1); p.w = pos.getInt(2); p.h = pos.getInt(3);
            }
            if (p.x < 0 || p.w < 1 || p.x + p.w > GRID_COLUMNS || p.y < 0 || p.h < 1) {
                throw new JSONException("panel '" + p.title + "' pos must fit a " + GRID_COLUMNS + "-column grid");
            }
            p.min = o.has("min") ? o.getDouble("min") : Double.NaN;
            p.max = o.has("max") ? o.getDouble("max") : Double.NaN;
            p.decimals = o.optInt("decimals", -1);
            p.spark = o.optBoolean("spark", false);
            p.unit = o.optString("unit", null);
            JSONArray series = o.optJSONArray("series");
            if (series == null && o.has("signal")) {
                series = new JSONArray().put(new JSONObject().put("signal", o.getString("signal")));
            }
            for (int j = 0; series != null && j < series.length(); j++) {
                Object item = series.get(j);
                JSONObject so = item instanceof JSONObject ? (JSONObject) item : new JSONObject().put("signal", item.toString());
                SeriesDef s = new SeriesDef();
                s.signal = so.getString("signal");
                s.label = so.optString("label", null);
                s.unit = so.optString("unit", null);
                s.color = parseColor(so.optString("color", null), PALETTE[j % PALETTE.length]);
                s.fill = so.optBoolean("fill", false);
                p.series.add(s);
            }
            JSONObject tx = o.optJSONObject("texts");
            JSONArray txNames = tx == null ? null : tx.names();
            for (int j = 0; txNames != null && j < txNames.length(); j++) {
                String k = txNames.getString(j);
                try { p.texts.put(Math.round(Double.parseDouble(k)), tx.getString(k)); }
                catch (NumberFormatException ex) { throw new JSONException("panel '" + p.title + "': texts key '" + k + "' is not a number"); }
            }
            JSONArray th = o.optJSONArray("thresholds");
            for (int j = 0; th != null && j < th.length(); j++) {
                JSONObject to = th.getJSONObject(j);
                Threshold t = new Threshold();
                t.value = to.has("value") ? to.getDouble("value") : Double.NEGATIVE_INFINITY;
                t.color = parseColor(to.optString("color", null), PALETTE[0]);
                p.thresholds.add(t);
            }
            d.panels.add(p);
        }
        return d;
    }

    /** Colour for {@code v}: the last threshold whose value is <= v, or {@code base} with none. */
    public static int colorFor(List<Threshold> thresholds, double v, int base) {
        int c = base;
        for (Threshold t : thresholds) if (v >= t.value) c = t.color;
        return c;
    }
}
