package gen5w.dash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public final class DashActivity extends Activity {
    private static final long[] RANGES = {30000, 60000, 300000, 900000};
    private static final String[] RANGE_LABELS = {"30s", "1m", "5m", "15m"};

    private DashApp app;
    private final Handler ui = new Handler();
    private DashboardView dashView;
    private LinearLayout tabs, ranges;
    private TextView status, pauseBtn;
    private final List<TextView> tabViews = new ArrayList<>();
    private final List<TextView> rangeViews = new ArrayList<>();
    private int selected, rangeIndex = 1;
    private boolean paused;
    private long pausedAt;
    private boolean running;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        app = DashApp.instance;
        selected = app.prefs.getInt("tab", 0);
        rangeIndex = app.prefs.getInt("range", 1);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.addView(buildHeader(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) Ui.dp(this, 40)));
        dashView = new DashboardView(this);
        root.addView(dashView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        rebuildTabs();
        if (!app.loaded.errors.isEmpty()) showErrors();
    }

    private View buildHeader() {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setBackgroundColor(0xFF0B0C0E);
        h.setPadding((int) Ui.dp(this, 10), 0, (int) Ui.dp(this, 6), 0);

        TextView brand = label("◉ gen5w", Ui.ACCENT, 15, true);
        h.addView(brand);
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        tp.leftMargin = (int) Ui.dp(this, 16);
        h.addView(tabs, tp);

        status = label("", Ui.TEXT_DIM, 11, false);
        status.setPadding(0, 0, (int) Ui.dp(this, 12), 0);
        h.addView(status);

        ranges = new LinearLayout(this);
        for (int i = 0; i < RANGES.length; i++) {
            final int idx = i;
            TextView t = chip(RANGE_LABELS[i]);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { rangeIndex = idx; app.prefs.edit().putInt("range", idx).apply(); styleChips(); }
            });
            rangeViews.add(t);
            ranges.addView(t);
        }
        h.addView(ranges);
        pauseBtn = chip("❚❚");
        pauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                paused = !paused;
                pausedAt = SystemClock.elapsedRealtime();
                pauseBtn.setText(paused ? "▶" : "❚❚");
                styleChips();
            }
        });
        h.addView(pauseBtn);
        TextView menu = chip("MENU");
        menu.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showMenu(); } });
        h.addView(menu);
        styleChips();
        return h;
    }

    private TextView label(String s, int color, float sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(sp);
        t.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView chip(String s) {
        TextView t = label(s, Ui.TEXT, 13, false);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth((int) Ui.dp(this, 44));
        t.setPadding((int) Ui.dp(this, 10), 0, (int) Ui.dp(this, 10), 0);
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return t;
    }

    private void styleChips() {
        for (int i = 0; i < rangeViews.size(); i++) {
            rangeViews.get(i).setTextColor(i == rangeIndex ? Ui.ACCENT : Ui.TEXT_DIM);
            rangeViews.get(i).setTypeface(i == rangeIndex ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        pauseBtn.setTextColor(paused ? Ui.ACCENT : Ui.TEXT);
    }

    private void rebuildTabs() {
        tabs.removeAllViews();
        tabViews.clear();
        List<Model.Dashboard> list = app.loaded.dashboards;
        if (selected >= list.size()) selected = 0;
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            TextView t = chip(list.get(i).title);
            t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { select(idx); } });
            tabViews.add(t);
            tabs.addView(t);
        }
        select(selected);
    }

    private void select(int idx) {
        selected = idx;
        app.prefs.edit().putInt("tab", idx).apply();
        List<Model.Dashboard> list = app.loaded.dashboards;
        for (int i = 0; i < tabViews.size(); i++) {
            tabViews.get(i).setTextColor(i == idx ? Ui.TEXT : Ui.TEXT_DIM);
            tabViews.get(i).setTypeface(i == idx ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        dashView.setDashboard(idx < list.size() ? list.get(idx) : null, app.engine, app.units);
    }

    private void showMenu() {
        final boolean demo = app.runner.demoMode;
        final boolean rec = app.runner.recorder.isActive();
        final String[] items = {
            "Settings…",
            "About…",
            demo ? "Demo data: ON  (tap to use the car)" : "Demo data: OFF  (tap to simulate an EV)",
            rec ? "Stop recording  (" + app.runner.recorder.rows() + " rows, " + app.runner.recorder.bytes() / 1024 + " KB)"
                : "Record ALL signals to a CSV log",
            "Signal explorer…",
            "Show / export recordings…",
            "Reload dashboards",
            "Import dashboards from USB",
            "Export dashboards to USB",
            "Reset dashboards to built-in",
            "Clear history",
        };
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK).setTitle("gen5w").setItems(items, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                switch (which) {
                    case 0: showSettings(); break;
                    case 1: showAbout(); break;
                    case 2: app.setDemo(!demo); break;
                    case 3: if (rec) app.stopRecording(); else app.startRecording(); break;
                    case 4: startActivity(new Intent(DashActivity.this, ExplorerActivity.class)); break;
                    case 5: showLogs(); break;
                    case 6: app.reloadDashboards(); rebuildTabs(); if (!app.loaded.errors.isEmpty()) showErrors(); break;
                    case 7: message("Import", Storage.importFromUsb(DashActivity.this)); app.reloadDashboards(); rebuildTabs(); break;
                    case 8: message("Export", Storage.exportToUsb(DashActivity.this)); break;
                    case 9: message("Reset", Storage.resetUser(DashActivity.this)); app.reloadDashboards(); rebuildTabs(); break;
                    default: app.engine.clearHistory();
                }
            }
        }).show();
    }

    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) Ui.dp(this, 16);
        box.setPadding(pad, pad / 2, pad, pad / 2);
        final RadioButton miles = choice(box, "Distance and speed", "km, km/h, kWh/100km",
            "miles, mph, " + new Units(true, false).label("kWh/100km"), app.units.miles);
        final RadioButton fahrenheit = choice(box, "Temperature", "°C", "°F", app.units.fahrenheit);
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK).setTitle("Settings").setView(box)
            .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    app.setUnits(miles.isChecked(), fahrenheit.isChecked());
                    select(selected);
                }
            }).setNegativeButton("Cancel", null).show();
    }

    /** Adds a titled either/or row to {@code box}; returns the second button, checked when that one is picked. */
    private RadioButton choice(LinearLayout box, String title, String first, String second, boolean useSecond) {
        box.addView(label(title, Ui.ACCENT, 14, true));
        RadioGroup group = new RadioGroup(new ContextThemeWrapper(this, android.R.style.Theme_Holo));
        group.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton[] buttons = new RadioButton[2];
        for (int i = 0; i < 2; i++) {
            buttons[i] = new RadioButton(group.getContext());
            buttons[i].setId(i + 1);
            buttons[i].setText(i == 0 ? first : second);
            buttons[i].setPadding(buttons[i].getPaddingLeft(), 0, (int) Ui.dp(this, 24), 0);
            group.addView(buttons[i]);
        }
        group.check(useSecond ? 2 : 1);
        box.addView(group);
        return buttons[1];
    }

    private void showAbout() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        int pad = (int) Ui.dp(this, 16);
        box.setPadding(pad, pad, pad, pad);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) Ui.dp(this, 72), (int) Ui.dp(this, 72));
        lp.rightMargin = pad;
        box.addView(logo, lp);
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(label("Gen5W Dash " + BuildConfigInfo.version(this), Ui.TEXT, 18, true));
        text.addView(label("by Nepoxx", Ui.ACCENT, 15, true));
        text.addView(label("github.com/Nepoxx/gen5w-dash", Ui.TEXT, 13, false));
        text.addView(label("\nLive graphs of your car's signals. It only reads from the car, never writes to it.\n"
            + "\nThanks to NDash, HMG-API / Open-HMG, and xwtk (NEMESIS).\nNot affiliated with Hyundai or Kia.", Ui.TEXT_DIM, 13, false));
        box.addView(text);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK).setTitle("About").setView(scroll).setPositiveButton("OK", null).show();
    }

    private void showLogs() {
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK).setTitle("Recordings")
            .setMessage(Storage.describeLogs(this))
            .setPositiveButton("Export to USB", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) { message("Export recordings", Storage.exportLogs(DashActivity.this)); }
            }).setNegativeButton("Close", null).show();
    }

    private void showErrors() {
        StringBuilder sb = new StringBuilder();
        for (String e : app.loaded.errors) sb.append(e).append("\n\n");
        message("Dashboard problems", sb.toString().trim());
    }

    private void message(String title, String text) {
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK).setTitle(title).setMessage(text).setPositiveButton("OK", null).show();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            long now = paused ? pausedAt : SystemClock.elapsedRealtime();
            dashView.tick(now, RANGES[rangeIndex]);
            String s = app.runner.status;
            Recorder rec = app.runner.recorder;
            if (rec.isActive()) s = "● REC " + ((SystemClock.elapsedRealtime() - rec.startedAt()) / 1000) + "s " + rec.bytes() / 1024 + "KB · " + s;
            status.setText(paused ? "PAUSED · " + s : s);
            status.setTextColor(s.startsWith("LIVE") || s.startsWith("DEMO") ? Ui.OK : Ui.ACCENT);
            ui.postDelayed(this, 100);
        }
    };

    @Override protected void onStart() {
        super.onStart();
        app.runner.acquire();
        running = true;
        ui.post(tick);
    }

    @Override protected void onStop() {
        running = false;
        ui.removeCallbacks(tick);
        app.runner.release();
        super.onStop();
    }

    @Override public void onBackPressed() {
        super.onBackPressed();
    }
}
