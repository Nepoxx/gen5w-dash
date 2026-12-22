package gen5w.dash;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.List;

/** Lays panels out on a 24-column grid scaled to fit the screen (no scrolling). Tapping a panel focuses it full-size. */
final class DashboardView extends ViewGroup implements PanelView.Host {
    private final List<PanelView> panels = new ArrayList<>();
    private Model.Dashboard dashboard;
    private PanelView focused;
    private final int gap;

    DashboardView(Context c) {
        super(c);
        gap = (int) Ui.dp(c, 4);
        setBackgroundColor(Ui.BG);
    }

    void setDashboard(Model.Dashboard d, SignalEngine engine, Units units) {
        removeAllViews();
        panels.clear();
        focused = null;
        dashboard = d;
        if (d == null) return;
        for (Model.PanelDef def : d.panels) {
            PanelView v = PanelView.create(getContext(), def, engine);
            v.host = this;
            v.units = units;
            panels.add(v);
            addView(v);
        }
    }

    void tick(long now, long windowMs) {
        for (PanelView p : panels) if (p.getVisibility() == VISIBLE) p.tick(now, windowMs);
    }

    @Override public void toggleFocus(PanelView v) {
        focused = focused == v ? null : v;
        for (PanelView p : panels) p.setVisibility(focused == null || p == focused ? VISIBLE : INVISIBLE);
        requestLayout();
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w), height = MeasureSpec.getSize(h);
        setMeasuredDimension(width, height);
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            c.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST));
        }
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l, height = b - t;
        int rows = dashboard == null ? 1 : dashboard.rows();
        float cw = width / (float) Model.GRID_COLUMNS, ch = height / (float) rows;
        for (PanelView p : panels) {
            int x0, y0, x1, y1;
            if (focused != null) {
                x0 = gap; y0 = gap; x1 = width - gap; y1 = height - gap;
                if (p != focused) { p.layout(0, 0, 0, 0); continue; }
            } else {
                x0 = Math.round(p.def.x * cw) + gap / 2; y0 = Math.round(p.def.y * ch) + gap / 2;
                x1 = Math.round((p.def.x + p.def.w) * cw) - gap / 2; y1 = Math.round((p.def.y + p.def.h) * ch) - gap / 2;
            }
            p.measure(MeasureSpec.makeMeasureSpec(x1 - x0, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(y1 - y0, MeasureSpec.EXACTLY));
            p.layout(x0, y0, x1, y1);
        }
    }
}
