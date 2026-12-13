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
                if (demoMode) { demo.step(engine, started); status = "DEMO DATA"; }
                else poll(started);
            } catch (RuntimeException e) {
                status = "ERROR " + e.getClass().getSimpleName();
            }
            Handler h;
            synchronized (DataRunner.this) { h = handler; }
            if (h != null) h.postDelayed(this, Math.max(10, INTERVAL_MS - (SystemClock.elapsedRealtime() - started)));
        }
    };

    private void poll(long now) {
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
            double v = g.read(owner.proxy, now);
            if (!Double.isNaN(v)) { engine.onRaw(key, v, now); ok++; }
        }
        if (cycle++ % EXPLORE_EVERY == 0) {
            for (FactoryService s : list) {
                if (!s.explore) continue;
                for (FactoryService.Getter g : s.getters) {
                    if (wanted.contains(g.key)) continue;
                    double v = g.read(s.proxy, now);
                    if (!Double.isNaN(v)) engine.onRaw(g.key, v, now);
                }
            }
        }
        engine.evaluateDerived(now);
        status = "LIVE · " + ok + "/" + total + " signals";
    }

    private static FactoryService ownerOf(List<FactoryService> list, String key) {
        for (FactoryService s : list) if (key.startsWith(s.alias + ".")) return s;
        return list.get(0);
    }
}
