package gen5w.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

/** Line graph with auto-scaled axis, optional fill, legend with last values, and a touch crosshair. */
final class TimeSeriesPanel extends PanelView {
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axis, line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint legendText, cursor = new Paint(Paint.ANTI_ALIAS_FLAG), tipBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tipText, noData;
    private final Path path = new Path(), area = new Path();
    private final long[] pt = new long[1600];
    private final float[] pv = new float[1600];
    private final double[] stats = new double[4];

    TimeSeriesPanel(Context c, Model.PanelDef def, SignalEngine engine) {
        super(c, def, engine);
        grid.setColor(Ui.GRID);
        grid.setStrokeWidth(Ui.dp(c, 1));
        axis = Ui.text(c, Ui.TEXT_DIM, 10);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Ui.dp(c, 1.6f));
        line.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        legendText = Ui.text(c, Ui.TEXT, 11);
        cursor.setColor(0x99FFFFFF);
        cursor.setStrokeWidth(Ui.dp(c, 1));
        tipBg.setColor(0xEE0B0C0E);
        tipText = Ui.text(c, Ui.TEXT, 11);
        noData = Ui.text(c, Ui.TEXT_DIM, 14);
    }

    @Override void drawBody(Canvas c, float l, float t, float r, float b) {
        float axisW = Ui.dp(getContext(), 40), axisH = Ui.dp(getContext(), 16), legendH = Ui.dp(getContext(), 18);
        float pl = l + axisW, pr = r - Ui.dp(getContext(), 4), pb = b - axisH - legendH, pt0 = t + Ui.dp(getContext(), 2);
        if (pr - pl < 20 || pb - pt0 < 20) return;
        long from = now - windowMs;

        // y range, in display units
        double lo = def.min, hi = def.max;
        if (!def.series.isEmpty()) {
            Model.SeriesDef first = def.series.get(0);
            boolean flip = units.inverts(unitFor(first));
            lo = shown(first, flip ? def.max : def.min);
            hi = shown(first, flip ? def.min : def.max);
        }
        boolean any = false;
        double dMin = Double.POSITIVE_INFINITY, dMax = Double.NEGATIVE_INFINITY;
        for (Model.SeriesDef s : def.series) {
            if (engine.series(s.signal).stats(from, now, stats)) {
                any = true;
                double a = shown(s, stats[0]), z = shown(s, stats[1]);
                dMin = Math.min(dMin, Math.min(a, z)); dMax = Math.max(dMax, Math.max(a, z));
            }
        }
        if (Double.isNaN(lo) || Double.isNaN(hi)) {
            if (!any) { dMin = 0; dMax = 1; }
            double pad = (dMax - dMin) * 0.08;
            if (pad == 0) pad = Math.max(1, Math.abs(dMax) * 0.1);
            if (Double.isNaN(lo)) lo = dMin >= 0 && dMin - pad < 0 ? 0 : dMin - pad;
            if (Double.isNaN(hi)) hi = dMax + pad;
        }
        if (hi <= lo) hi = lo + 1;

        // grid + y labels
        double[] ticks = Ui.niceTicks(lo, hi, Math.max(2, (int) ((pb - pt0) / Ui.dp(getContext(), 36))));
        axis.setTextAlign(Paint.Align.RIGHT);
        for (double v = ticks[0]; v <= hi + 1e-9; v += ticks[1]) {
            float y = (float) (pb - (v - lo) / (hi - lo) * (pb - pt0));
            c.drawLine(pl, y, pr, y, grid);
            c.drawText(Ui.format(v, ticks[1] >= 1 ? 0 : ticks[1] >= 0.1 ? 1 : 2), pl - Ui.dp(getContext(), 4), y + axis.getTextSize() * 0.35f, axis);
        }
        // x grid + labels
        axis.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i <= 4; i++) {
            float x = pl + (pr - pl) * i / 4f;
            if (i > 0 && i < 4) c.drawLine(x, pt0, x, pb, grid);
            c.drawText(Ui.relTime(windowMs * (4 - i) / 4), i == 0 ? x + Ui.dp(getContext(), 8) : i == 4 ? x - Ui.dp(getContext(), 8) : x, pb + axisH * 0.85f, axis);
        }

        // series
        boolean drawn = false;
        for (Model.SeriesDef s : def.series) {
            int n = engine.series(s.signal).decimate(from, now, pt, pv);
            if (n == 0) continue;
            drawn = true;
            path.rewind();
            for (int i = 0; i < n; i++) {
                float x = pl + (pr - pl) * (pt[i] - from) / (float) windowMs;
                float y = (float) (pb - (shown(s, pv[i]) - lo) / (hi - lo) * (pb - pt0));
                y = Math.max(pt0 - 4, Math.min(pb + 4, y));
                // leave a hole where the signal had no value (filled series stay joined so the area closes properly)
                if (i == 0 || (!s.fill && pt[i] - pt[i - 1] > SignalEngine.MAX_INTEGRATION_GAP_MS)) path.moveTo(x, y); else path.lineTo(x, y);
            }
            if (s.fill) {
                area.set(path);
                float xl = pl + (pr - pl) * (pt[0] - from) / (float) windowMs;
                float xr = pl + (pr - pl) * (pt[n - 1] - from) / (float) windowMs;
                float base = (float) (pb - (Math.max(lo, Math.min(hi, 0)) - lo) / (hi - lo) * (pb - pt0));
                area.lineTo(xr, base); area.lineTo(xl, base); area.close();
                fill.setShader(new LinearGradient(0, pt0, 0, pb, Ui.alpha(s.color, 110), Ui.alpha(s.color, 5), Shader.TileMode.CLAMP));
                c.save(); c.clipRect(pl, pt0, pr, pb); c.drawPath(area, fill); c.restore();
            }
            line.setColor(s.color);
            c.save(); c.clipRect(pl, pt0 - 2, pr, pb + 2); c.drawPath(path, line); c.restore();
        }
        if (!drawn) {
            noData.setTextAlign(Paint.Align.CENTER);
            c.drawText("No data", (pl + pr) / 2, (pt0 + pb) / 2, noData);
        }

        // legend: ● label  last
        float lx = pl, ly = b - Ui.dp(getContext(), 4);
        for (Model.SeriesDef s : def.series) {
            double v = current(s.signal);
            String unit = shownUnit(s);
            String txt = labelFor(s) + "  " + shownText(s, v, def.decimals) + (unit.length() > 0 && !Double.isNaN(v) ? " " + unit : "");
            line.setStyle(Paint.Style.FILL);
            line.setColor(s.color);
            c.drawRect(lx, ly - Ui.dp(getContext(), 8), lx + Ui.dp(getContext(), 10), ly - Ui.dp(getContext(), 4), line);
            line.setStyle(Paint.Style.STROKE);
            legendText.setTextAlign(Paint.Align.LEFT);
            c.drawText(txt, lx + Ui.dp(getContext(), 14), ly, legendText);
            lx += Ui.dp(getContext(), 22) + legendText.measureText(txt) + Ui.dp(getContext(), 8);
            if (lx > pr) break;
        }

        // crosshair
        if (!Float.isNaN(cursorX) && cursorX >= pl && cursorX <= pr) {
            long at = from + (long) (windowMs * (cursorX - pl) / (pr - pl));
            c.drawLine(cursorX, pt0, cursorX, pb, cursor);
            int rows = def.series.size();
            float lh = tipText.getTextSize() * 1.35f;
            String[] lines = new String[rows + 1];
            lines[0] = Ui.relTime(now - at);
            float w = tipText.measureText(lines[0]);
            for (int i = 0; i < rows; i++) {
                Model.SeriesDef s = def.series.get(i);
                double v = engine.series(s.signal).valueAt(at, SignalEngine.MAX_INTEGRATION_GAP_MS);
                lines[i + 1] = labelFor(s) + ": " + shownText(s, v, def.decimals < 0 ? 2 : def.decimals) + " " + shownUnit(s);
                w = Math.max(w, tipText.measureText(lines[i + 1]) + Ui.dp(getContext(), 14));
            }
            float bw = w + Ui.dp(getContext(), 12), bh = lh * lines.length + Ui.dp(getContext(), 8);
            float bx = cursorX + Ui.dp(getContext(), 10);
            if (bx + bw > pr) bx = cursorX - Ui.dp(getContext(), 10) - bw;
            RectF box = new RectF(bx, pt0 + 4, bx + bw, pt0 + 4 + bh);
            c.drawRoundRect(box, 4, 4, tipBg);
            tipText.setTextAlign(Paint.Align.LEFT);
            for (int i = 0; i < lines.length; i++) {
                float ty = box.top + Ui.dp(getContext(), 4) + lh * (i + 0.85f);
                if (i > 0) {
                    line.setStyle(Paint.Style.FILL); line.setColor(def.series.get(i - 1).color);
                    c.drawRect(box.left + 6, ty - 8, box.left + 12, ty - 2, line);
                    line.setStyle(Paint.Style.STROKE);
                }
                c.drawText(lines[i], box.left + (i > 0 ? Ui.dp(getContext(), 18) : 8), ty, tipText);
            }
        }
    }
}
