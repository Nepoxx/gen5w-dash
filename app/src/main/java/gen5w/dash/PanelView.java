package gen5w.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** Base for all panels: frame, title, touch handling (tap = focus, drag = crosshair). Subclasses draw the body. */
abstract class PanelView extends View {
    interface Host { void toggleFocus(PanelView v); }

    final Model.PanelDef def;
    final SignalEngine engine;
    Host host;
    Units units = Units.METRIC;
    long now;
    long windowMs = 60000;
    float cursorX = Float.NaN;

    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint title;
    private final RectF frame = new RectF();
    private final float radius, pad, titleH;
    private final int slop;
    private float downX, downY;
    private boolean dragging;

    PanelView(Context c, Model.PanelDef def, SignalEngine engine) {
        super(c);
        this.def = def;
        this.engine = engine;
        bg.setColor(Ui.PANEL);
        border.setColor(Ui.BORDER);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Ui.dp(c, 1));
        title = Ui.text(c, Ui.TEXT, 13);
        radius = Ui.dp(c, 3);
        pad = Ui.dp(c, 8);
        titleH = Ui.dp(c, 24);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    void tick(long now, long windowMs) {
        this.now = now;
        this.windowMs = windowMs;
        invalidate();
    }

    abstract void drawBody(Canvas c, float l, float t, float r, float b);

    /** Whether to reserve a title row (stat panels draw their own). */
    boolean showsTitle() { return true; }

    float pad() { return pad; }

    String unitFor(Model.SeriesDef s) {
        if (s.unit != null) return s.unit;
        if (def.unit != null && def.series.size() > 0) return def.unit;
        return engine.unit(s.signal);
    }

    /** A signal value converted for display. Thresholds and bar/gauge fill keep using the unconverted one. */
    double shown(Model.SeriesDef s, double v) { return units.value(unitFor(s), v); }

    String shownUnit(Model.SeriesDef s) { return units.label(unitFor(s)); }

    String shownText(Model.SeriesDef s, double v, int decimals) {
        return units.capped(unitFor(s), v) ? Ui.format(Units.MAX_MI_PER_KWH, 0) + "+" : Ui.format(shown(s, v), decimals);
    }

    String labelFor(Model.SeriesDef s) { return s.label != null ? s.label : engine.label(s.signal); }

    @Override protected void onDraw(Canvas c) {
        frame.set(0, 0, getWidth(), getHeight());
        frame.inset(border.getStrokeWidth() / 2, border.getStrokeWidth() / 2);
        c.drawRoundRect(frame, radius, radius, bg);
        c.drawRoundRect(frame, radius, radius, border);
        float top = pad;
        if (showsTitle() && def.title.length() > 0) {
            c.drawText(units.title(def.title), pad, pad + title.getTextSize() * 0.85f, title);
            top = titleH;
        }
        drawBody(c, pad, top, getWidth() - pad, getHeight() - pad);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && (Math.abs(e.getX() - downX) > slop || Math.abs(e.getY() - downY) > slop)) dragging = true;
                if (dragging) { cursorX = e.getX(); invalidate(); getParent().requestDisallowInterceptTouchEvent(true); }
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging && host != null) host.toggleFocus(this);
                cursorX = Float.NaN; invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                cursorX = Float.NaN; invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    static PanelView create(Context c, Model.PanelDef def, SignalEngine engine) {
        switch (def.type) {
            case "stat": return new StatPanel(c, def, engine);
            case "gauge": return new GaugePanel(c, def, engine);
            case "bar": return new BarPanel(c, def, engine);
            default: return new TimeSeriesPanel(c, def, engine);
        }
    }

    /** Signal is stale if it has not been updated for a few seconds. */
    boolean stale(Series s) { return s.size() == 0 || now - s.lastTime() > 3000; }

    double current(String signal) {
        Series s = engine.series(signal);
        if (stale(s)) return Double.NaN;
        return s.valueAt(now);
    }

    int colorFor(double v, int base) {
        return Double.isNaN(v) ? Ui.TEXT_DIM : Model.colorFor(def.thresholds, v, base);
    }
}
