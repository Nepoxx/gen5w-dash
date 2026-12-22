package gen5w.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/** Big number(s) coloured by threshold, with an optional sparkline behind. */
final class StatPanel extends PanelView {
    private final Paint value, unit, label, title, spark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final long[] pt = new long[600];
    private final float[] pv = new float[600];
    private final double[] stats = new double[4];

    StatPanel(Context c, Model.PanelDef def, SignalEngine engine) {
        super(c, def, engine);
        value = Ui.text(c, Ui.TEXT, 40);
        value.setTextAlign(Paint.Align.CENTER);
        value.setFakeBoldText(true);
        unit = Ui.text(c, Ui.TEXT_DIM, 14);
        label = Ui.text(c, Ui.TEXT_DIM, 12);
        label.setTextAlign(Paint.Align.CENTER);
        title = Ui.text(c, Ui.TEXT, 13);
        spark.setStyle(Paint.Style.STROKE);
        spark.setStrokeWidth(Ui.dp(c, 1.4f));
    }

    @Override boolean showsTitle() { return false; }

    @Override void drawBody(Canvas c, float l, float t, float r, float b) {
        Context ctx = getContext();
        c.drawText(units.title(def.title), l, t + title.getTextSize() * 0.85f - Ui.dp(ctx, 2), title);
        float top = t + Ui.dp(ctx, 20);
        int n = Math.max(1, def.series.size());
        float cw = (r - l) / n;
        for (int i = 0; i < def.series.size(); i++) {
            Model.SeriesDef s = def.series.get(i);
            float cl = l + cw * i, cr = cl + cw, cx = (cl + cr) / 2;
            double v = current(s.signal);
            int color = colorFor(v, def.thresholds.isEmpty() ? s.color : Ui.TEXT);
            if (!def.thresholds.isEmpty() && !Double.isNaN(v)) color = Model.colorFor(def.thresholds, v, def.thresholds.get(0).color);
            if (def.spark) drawSpark(c, s, cl + 2, top, cr - 2, b, color);

            String unitText = shownUnit(s);
            boolean hasLabel = def.series.size() > 1 || s.label != null;
            // Too short to stack a label under the number: put it beside the unit instead.
            boolean inline = hasLabel && b - top < Ui.dp(ctx, 40);
            if (inline) unitText = (unitText + " " + labelFor(s)).trim();
            String txt = Double.isNaN(v) || !def.texts.containsKey(Math.round(v)) ? shownText(s, v, def.decimals) : def.texts.get(Math.round(v));
            float avail = cw - Ui.dp(ctx, 8);
            float uw = (Double.isNaN(v) && !inline) || unitText.length() == 0 ? 0 : unit.measureText(unitText) + Ui.dp(ctx, 4);
            float maxSize = Math.min((b - top) * (inline ? 0.9f : 0.6f), Ui.dp(ctx, 72));
            Ui.fit(value, txt, avail - uw, maxSize);
            value.setColor(color);
            float baseY = top + (b - top) * 0.5f + value.getTextSize() * 0.35f;
            float tw = value.measureText(txt);
            value.setTextAlign(Paint.Align.LEFT);
            float startX = cx - (tw + uw) / 2;
            c.drawText(txt, startX, baseY, value);
            if (uw > 0) {
                unit.setTextSize(Math.max(Ui.dp(ctx, 10), value.getTextSize() * 0.32f));
                c.drawText(unitText, startX + tw + Ui.dp(ctx, 4), baseY, unit);
            }
            if (hasLabel && !inline) c.drawText(labelFor(s), cx, b - Ui.dp(ctx, 2), label);
        }
    }

    private void drawSpark(Canvas c, Model.SeriesDef s, float l, float t, float r, float b, int color) {
        long from = now - windowMs;
        if (!engine.series(s.signal).stats(from, now, stats)) return;
        int n = engine.series(s.signal).decimate(from, now, pt, pv);
        double a = shown(s, stats[0]), z = shown(s, stats[1]);
        double lo = Math.min(a, z), hi = Math.max(a, z);
        if (hi - lo < 1e-9) { hi = lo + 1; }
        float top = t + (b - t) * 0.62f;
        path.rewind();
        for (int i = 0; i < n; i++) {
            float x = l + (r - l) * (pt[i] - from) / (float) windowMs;
            float y = (float) (b - (shown(s, pv[i]) - lo) / (hi - lo) * (b - top));
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        spark.setColor(Ui.alpha(color, 150));
        c.drawPath(path, spark);
    }
}
