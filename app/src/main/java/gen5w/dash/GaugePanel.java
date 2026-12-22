package gen5w.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/** 270° arc gauge per series. */
final class GaugePanel extends PanelView {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint value, label, unit;
    private final RectF oval = new RectF();

    GaugePanel(Context c, Model.PanelDef def, SignalEngine engine) {
        super(c, def, engine);
        track.setStyle(Paint.Style.STROKE);
        track.setColor(0xFF2A2D32);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        value = Ui.text(c, Ui.TEXT, 28);
        value.setTextAlign(Paint.Align.CENTER);
        value.setFakeBoldText(true);
        label = Ui.text(c, Ui.TEXT_DIM, 12);
        label.setTextAlign(Paint.Align.CENTER);
        unit = Ui.text(c, Ui.TEXT_DIM, 12);
        unit.setTextAlign(Paint.Align.CENTER);
    }

    @Override void drawBody(Canvas c, float l, float t, float r, float b) {
        int n = Math.max(1, def.series.size());
        float cw = (r - l) / n;
        double lo = Double.isNaN(def.min) ? 0 : def.min, hi = Double.isNaN(def.max) ? 100 : def.max;
        for (int i = 0; i < def.series.size(); i++) {
            Model.SeriesDef s = def.series.get(i);
            float cl = l + cw * i;
            float labelH = Ui.dp(getContext(), 18);
            float size = Math.min(cw - Ui.dp(getContext(), 8), b - t - labelH);
            if (size < 20) continue;
            float cx = cl + cw / 2, cy = t + (b - t - labelH) / 2;
            float stroke = size * 0.1f;
            oval.set(cx - size / 2 + stroke, cy - size / 2 + stroke, cx + size / 2 - stroke, cy + size / 2 - stroke);
            track.setStrokeWidth(stroke);
            arc.setStrokeWidth(stroke);
            c.drawArc(oval, 135, 270, false, track);
            double v = current(s.signal);
            if (!Double.isNaN(v)) {
                double f = Math.max(0, Math.min(1, (v - lo) / (hi - lo)));
                arc.setColor(colorFor(v, s.color));
                if (!def.thresholds.isEmpty()) arc.setColor(Model.colorFor(def.thresholds, v, def.thresholds.get(0).color));
                c.drawArc(oval, 135, (float) (270 * f), false, arc);
            }
            String txt = shownText(s, v, def.decimals);
            Ui.fit(value, txt, size * 0.6f, size * 0.26f);
            c.drawText(txt, cx, cy + value.getTextSize() * 0.3f, value);
            String u = shownUnit(s);
            if (u.length() > 0) { unit.setTextSize(Math.max(Ui.dp(getContext(), 9), value.getTextSize() * 0.4f)); c.drawText(u, cx, cy + value.getTextSize() * 0.3f + unit.getTextSize() * 1.3f, unit); }
            c.drawText(labelFor(s), cx, b - Ui.dp(getContext(), 2), label);
        }
    }
}
