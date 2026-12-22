package gen5w.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/** Horizontal bar gauges, one row per series; handy for a set of temperatures. */
final class BarPanel extends PanelView {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label, value;
    private final RectF rect = new RectF();

    BarPanel(Context c, Model.PanelDef def, SignalEngine engine) {
        super(c, def, engine);
        track.setColor(0xFF22252B);
        label = Ui.text(c, Ui.TEXT_DIM, 12);
        value = Ui.text(c, Ui.TEXT, 14);
        value.setTextAlign(Paint.Align.RIGHT);
        value.setFakeBoldText(true);
    }

    @Override void drawBody(Canvas c, float l, float t, float r, float b) {
        int n = def.series.size();
        if (n == 0) return;
        double lo = Double.isNaN(def.min) ? 0 : def.min, hi = Double.isNaN(def.max) ? 100 : def.max;
        float rowH = (b - t) / n;
        float barH = Math.min(rowH * 0.42f, Ui.dp(getContext(), 22));
        for (int i = 0; i < n; i++) {
            Model.SeriesDef s = def.series.get(i);
            float top = t + rowH * i;
            c.drawText(labelFor(s), l, top + rowH * 0.34f, label);
            double v = current(s.signal);
            String u = shownUnit(s);
            String txt = Double.isNaN(v) ? "—" : shownText(s, v, def.decimals) + (u.length() > 0 ? " " + u : "");
            c.drawText(txt, r, top + rowH * 0.34f, value);
            float by = top + rowH * 0.46f;
            rect.set(l, by, r, by + barH);
            c.drawRoundRect(rect, 3, 3, track);
            if (!Double.isNaN(v)) {
                double f = Math.max(0, Math.min(1, (v - lo) / (hi - lo)));
                bar.setColor(colorFor(v, s.color));
                if (!def.thresholds.isEmpty()) bar.setColor(Model.colorFor(def.thresholds, v, def.thresholds.get(0).color));
                rect.set(l, by, l + (r - l) * (float) f, by + barH);
                c.drawRoundRect(rect, 3, 3, bar);
            }
        }
    }
}
