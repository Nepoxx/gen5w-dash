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
}
