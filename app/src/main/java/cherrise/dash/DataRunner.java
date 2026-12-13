package cherrise.dash;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Background loop that feeds the {@link SignalEngine} from the car (or the demo simulator) while any screen is visible. */
final class DataRunner {
    private static final long INTERVAL_MS = 125;
    private static final int EXPLORE_EVERY = 4;   // explorer getters are read at 1/4 of the dashboard rate

    final SignalEngine engine;
    private final Context context;
    private final DemoSource demo = new DemoSource();
    private HandlerThread thread;
    private Handler handler;
    private int refs;
    private int cycle;

    final Recorder recorder = new Recorder();
    final EventLog events = new EventLog();
    private ListenerTap tap;
    private String tapReport = "";
    volatile boolean demoMode;
    volatile String status = "";
    private volatile List<FactoryService> services;
    private final Map<String, FactoryService.Getter> byKey = new HashMap<>();

    DataRunner(Context context, SignalEngine engine) {
        this.context = context.getApplicationContext();
        this.engine = engine;
    }

    synchronized void acquire() {
        if (refs++ > 0) return;
        thread = new HandlerThread("cherrise-data");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(loop);
    }

    synchronized void release() {
        if (--refs > 0) return;
        refs = 0;
        handler.removeCallbacks(loop);
        thread.quitSafely();
        thread = null;
        handler = null;
    }

    /** Forget discovered services (e.g. after the user changed something); the next cycle rediscovers. */
    synchronized void rediscover() { services = null; }

    List<FactoryService> services() { return services; }

    private final Runnable loop = new Runnable() {
        @Override public void run() {
            long started = SystemClock.elapsedRealtime();
            try {
                boolean slow = cycle++ % EXPLORE_EVERY == 0;   // every 4th tick: full scan / recorder row
                if (demoMode) { demo.step(engine, started); status = "DEMO DATA"; }
                else poll(started, slow);
                if (slow && recorder.isActive()) recordRow(started);
            } catch (RuntimeException e) {
                status = "ERROR " + e.getClass().getSimpleName();
            }
            Handler h;
            synchronized (DataRunner.this) { h = handler; }
            if (h != null) h.postDelayed(this, Math.max(10, INTERVAL_MS - (SystemClock.elapsedRealtime() - started)));
        }
    };

    private void poll(long now, boolean slow) {
        List<FactoryService> list = services;
        if (list == null) {
            list = FactoryService.discover(context);
            byKey.clear();
            for (FactoryService s : list) for (FactoryService.Getter g : s.getters) byKey.put(g.key, g);
            services = list;
        }
        if (list.isEmpty()) { status = "NO FACTORY SERVICE · enable demo data in the menu"; return; }
        Set<String> wanted = engine.sourceKeys();
        int ok = 0, total = 0;
        for (String key : wanted) {
            FactoryService.Getter g = byKey.get(key);
            total++;
            if (g == null) continue;
            FactoryService owner = ownerOf(list, key);
            if (g.array) continue;
            double v = g.read(owner.proxy, now);
            if (!Double.isNaN(v)) { engine.onRaw(key, v, now); recorder.set(key, v); ok++; }
        }
        boolean rec = recorder.isActive();
        if (slow) {
            for (FactoryService s : list) {
                if (!s.explore && !rec) continue;
                for (FactoryService.Getter g : s.getters) {
                    if (wanted.contains(g.key)) continue;
                    if (g.array) {
                        if (rec) { String t = g.readText(s.proxy, now); if (t != null) recorder.setText(g.key, t); }
                        continue;
                    }
                    double v = g.read(s.proxy, now);
                    if (!Double.isNaN(v)) { engine.onRaw(g.key, v, now); recorder.set(g.key, v); }
                }
            }
        }
        engine.evaluateDerived(now);
        status = "LIVE · " + ok + "/" + total + " signals";
    }

    /** Start recording every readable getter + every named signal. Runs on the data thread. */
    void startRecording(final java.io.File dir, final String name, final String meta) {
        final Handler h;
        synchronized (this) { h = handler; }
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                if (recorder.isActive()) return;
                long now = SystemClock.elapsedRealtime();
                try {
                    if (!demoMode && services == null) poll(now, false); // make sure services are discovered
                    java.util.List<String> cols = new java.util.ArrayList<>();
                    List<FactoryService> list = services;
                    if (!demoMode && list != null) {
                        for (FactoryService s : list) {
                            s.explore = false;
                            for (FactoryService.Getter g : s.getters) cols.add(g.key);
                        }
                    }
                    for (String n : engine.signalNames()) cols.add("sig:" + n);
                    recorder.start(dir, name, cols, now);
                    tapReport = "";
                    if (!demoMode && list != null) {
                        try {
                            events.start(new java.io.File(dir, name + ".events.csv"));
                            tap = new ListenerTap(events);
                            tap.registerAll(list, context.getClassLoader());
                            StringBuilder tr = new StringBuilder("\n[callback taps]\n");
                            for (String l : tap.report) tr.append("  ").append(l).append('\n');
                            tapReport = tr.toString();
                        } catch (java.io.IOException | RuntimeException e) { tapReport = "\n[callback taps] failed: " + e + "\n"; }
                    }
                    Storage.writeAll(new java.io.File(dir, name + ".meta.txt"), meta + "\n" + tapReport + serviceReport(list, demoMode));
                    cycle = 0;
                } catch (java.io.IOException | RuntimeException e) {
                    recorder.stop();
                    status = "RECORDING FAILED: " + e.getMessage();
                }
            }
        });
    }

    void stopRecording(final java.io.File metaFile, final String meta) {
        final Handler h;
        synchronized (this) { h = handler; }
        Runnable r = new Runnable() {
            @Override public void run() {
                if (!recorder.isActive()) return;
                if (tap != null) { tap.unregisterAll(); tap = null; }
                long ev = events.events();
                events.stop();
                recorder.stop();
                try {
                    Storage.writeAll(metaFile, meta + "\nrows: " + recorder.rows() + "\nbytes: " + recorder.bytes() + "\ncallback events: " + ev
                            + (recorder.error().isEmpty() ? "" : "\nstopped: " + recorder.error()) + "\n" + tapReport + serviceReport(services, demoMode));
                } catch (java.io.IOException ignored) { }
                // Copy to a USB stick if one is plugged in; otherwise just say where it is.
                final String msg = Storage.usbDirs(context).isEmpty()
                        ? "Recording saved on the head unit: " + metaFile.getParent()
                        : Storage.exportLogs(context);
                new Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() { android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show(); }
                });
            }
        };
        if (h != null) h.post(r); else r.run();
    }

    private void recordRow(long now) {
        for (String n : engine.signalNames()) recorder.set("sig:" + n, engine.latest(n));
        recorder.row(now, System.currentTimeMillis());
        if (!recorder.isActive()) status = "RECORDING STOPPED: " + recorder.error();
    }

    static String serviceReport(List<FactoryService> list, boolean demo) {
        StringBuilder sb = new StringBuilder("\nsource: ").append(demo ? "DEMO (simulated)" : "head unit OEM services").append('\n');
        if (!FactoryService.constantsReport.isEmpty()) {
            sb.append("\n[OEM constants]\n");
            for (String c : FactoryService.constantsReport) sb.append(c).append('\n');
        }
        if (list != null) {
            for (FactoryService s : list) {
                sb.append("\n[service ").append(s.alias).append("] ").append(s.serviceName).append("  ").append(s.iface).append('\n');
                for (FactoryService.Getter g : s.getters) sb.append("  ").append(g.key).append("  ").append(g.array ? "ARRAY " : "").append(g.status).append('\n');
                if (!s.listenerInventory.isEmpty()) {
                    sb.append("  -- callback interfaces accepted by add/register…Listener methods --\n");
                    for (String l : s.listenerInventory) sb.append("  ").append(l).append('\n');
                }
                sb.append("  -- all methods (never called unless listed above) --\n");
                for (String m : s.inventory) sb.append("  # ").append(m).append('\n');
            }
        }
        return sb.toString();
    }

    private static FactoryService ownerOf(List<FactoryService> list, String key) {
        for (FactoryService s : list) if (key.startsWith(s.alias + ".")) return s;
        return list.get(0);
    }
}
