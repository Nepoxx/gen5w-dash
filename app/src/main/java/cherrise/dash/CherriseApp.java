package cherrise.dash;

import android.app.Application;
import android.content.SharedPreferences;

/** Process-wide singletons: the signal engine and the loop that feeds it. */
public final class CherriseApp extends Application {
    static CherriseApp instance;
    SignalEngine engine;
    DataRunner runner;
    SharedPreferences prefs;
    Storage.Loaded loaded = new Storage.Loaded();

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = getSharedPreferences("cherrise", MODE_PRIVATE);
        engine = new SignalEngine();
        runner = new DataRunner(this, engine);
        runner.demoMode = prefs.getBoolean("demo", false);
        reloadDashboards();
    }

    void reloadDashboards() {
        loaded = Storage.load(this);
        engine.configure(loaded.dashboards);
    }

    void setDemo(boolean on) {
        runner.demoMode = on;
        prefs.edit().putBoolean("demo", on).apply();
        engine.clearHistory();
        runner.rediscover();
    }

    private String recordMeta, recordName;
    private boolean holdingRunner;

    void startRecording() {
        if (runner.recorder.isActive()) return;
        recordName = "cherrise-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
        StringBuilder m = new StringBuilder("cherrise ").append(BuildConfigInfo.version(this)).append(" recording ").append(recordName).append('\n');
        m.append("started: ").append(new java.util.Date()).append('\n');
        m.append("device: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append(" / ").append(android.os.Build.DEVICE).append('\n');
        m.append("android: ").append(android.os.Build.VERSION.RELEASE).append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
        m.append("fingerprint: ").append(android.os.Build.FINGERPRINT).append('\n');
        for (String k : new String[]{"ro.build.display.id", "ro.product.model", "ro.product.name", "sys.product.partnumber", "ro.build.description"}) {
            m.append(k).append(": ").append(BuildConfigInfo.prop(k)).append('\n');
        }
        m.append("columns: raw getters as <service>.<getter>; sig:<name> are mapped/derived dashboard signals (scaled)\n");
        recordMeta = m.toString();
        if (!holdingRunner) { runner.acquire(); holdingRunner = true; }   // keep sampling when another app is in front
        runner.startRecording(Storage.logDir(this), recordName, recordMeta);
    }

    void stopRecording() {
        if (recordName == null) return;
        runner.stopRecording(new java.io.File(Storage.logDir(this), recordName + ".meta.txt"), recordMeta);
        if (holdingRunner) { holdingRunner = false; runner.release(); }
    }
}
