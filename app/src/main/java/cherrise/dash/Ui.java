package cherrise.dash;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;

/** Grafana-dark look: palette and small drawing helpers. */
final class Ui {
    private Ui() {}

    static final int BG = 0xFF111217;
    static final int PANEL = 0xFF181B1F;
    static final int BORDER = 0xFF2C3235;
    static final int GRID = 0x22FFFFFF;
    static final int TEXT = 0xFFD8D9DA;
    static final int TEXT_DIM = 0xFF8E9298;
    static final int ACCENT = 0xFFFF9830;
    static final int OK = 0xFF73BF69;

    static float dp(Context c, float v) { return v * c.getResources().getDisplayMetrics().density; }

    static Paint text(Context c, int color, float sp) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setTextSize(dp(c, sp));
        return p;
    }

    static Paint mono(Context c, int color, float sp) {
        Paint p = text(c, color, sp);
        p.setTypeface(Typeface.MONOSPACE);
        return p;
    }

    static int alpha(int color, int a) { return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color)); }

    /** Largest text size (≤ {@code max}) for which {@code s} fits {@code width}. */
    static void fit(Paint p, String s, float width, float max) {
        p.setTextSize(max);
        float w = p.measureText(s);
        if (w > width && w > 0) p.setTextSize(Math.max(6, max * width / w));
    }

    static String format(double v, int decimals) {
        if (Double.isNaN(v)) return "—";
        if (decimals < 0) {
            double a = Math.abs(v);
            decimals = a >= 1000 ? 0 : a >= 100 ? 0 : a >= 10 ? 1 : 2;
        }
        if (decimals == 0) return Long.toString(Math.round(v));
        return String.format(java.util.Locale.US, "%." + decimals + "f", v);
    }

    /** "Nice" axis ticks covering [lo, hi]; returns {first, step}. */
    static double[] niceTicks(double lo, double hi, int target) {
        double span = hi - lo;
        if (span <= 0) { span = Math.max(1, Math.abs(hi)); lo = hi - span / 2; }
        double raw = span / Math.max(1, target);
        double mag = Math.pow(10, Math.floor(Math.log10(raw)));
        double n = raw / mag;
        double step = (n < 1.5 ? 1 : n < 3.5 ? 2 : n < 7.5 ? 5 : 10) * mag;
        return new double[]{Math.ceil(lo / step) * step, step};
    }

    static String relTime(long msAgo) {
        long s = Math.round(msAgo / 1000.0);
        if (s <= 0) return "now";
        if (s < 120 && s % 60 != 0) return "-" + s + "s";
        return "-" + (s / 60) + "m" + (s % 60 == 0 ? "" : (s % 60) + "s");
    }
}
