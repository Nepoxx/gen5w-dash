package cherrise.quietstart;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The auto switch (off by default) and a short activity log. */
final class Store {
    private Store() {}

    private static SharedPreferences p(Context c) { return c.getSharedPreferences("quietstart", Context.MODE_PRIVATE); }

    static boolean auto(Context c) { return p(c).getBoolean("auto", false); }
    static void setAuto(Context c, boolean on) { p(c).edit().putBoolean("auto", on).apply(); log(c, on ? "automatic mode turned ON" : "automatic mode turned OFF"); }

    static synchronized void log(Context c, String line) {
        String now = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
        String all = now + "  " + line + "\n" + p(c).getString("log", "");
        if (all.length() > 4000) all = all.substring(0, all.lastIndexOf('\n', 4000) + 1);
        p(c).edit().putString("log", all).apply();
    }

    static String log(Context c) { return p(c).getString("log", "(nothing yet)"); }
}
