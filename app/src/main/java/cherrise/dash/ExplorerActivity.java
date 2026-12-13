package cherrise.dash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Lists every readable getter the head unit's OEM services expose, with live raw values. "Changing only"
 * hides constants, which is the quickest way to find the getter behind a coolant temperature or power reading.
 * Tap a row for a live graph.
 */
public final class ExplorerActivity extends Activity {
    private static final class Row {
        FactoryService service;
        FactoryService.Getter getter;   // null for a service header
    }

    private CherriseApp app;
    private final Handler ui = new Handler();
    private final List<Row> rows = new ArrayList<>();
    private BaseAdapter adapter;
    private EditText filter;
    private boolean changingOnly;
    private boolean running;
    private TextView info, recBtn;
    private final double[] stats = new double[4];

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        app = CherriseApp.instance;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF0B0C0E);
        int p = (int) Ui.dp(this, 8);
        bar.setPadding(p, 0, p, 0);
        bar.addView(button("← Back", new View.OnClickListener() { @Override public void onClick(View v) { finish(); } }));
        TextView title = new TextView(this);
        title.setText("Signal explorer");
        title.setTextColor(Ui.ACCENT);
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(p, 0, p * 2, 0);
        bar.addView(title);
        filter = new EditText(this);
        filter.setHint("filter (e.g. temp, coolant, kw)");
        filter.setSingleLine();
        filter.setTextSize(13);
        filter.setTextColor(Ui.TEXT);
        filter.setHintTextColor(Ui.TEXT_DIM);
        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { refresh(); }
        });
        bar.addView(filter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        CheckBox changing = new CheckBox(this);
        changing.setText("changing only");
        changing.setTextColor(Ui.TEXT);
        changing.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) { changingOnly = on; refresh(); }
        });
        bar.addView(changing);
        recBtn = button("● Record all", new View.OnClickListener() { @Override public void onClick(View v) {
            if (app.runner.recorder.isActive()) app.stopRecording(); else app.startRecording();
        } });
        bar.addView(recBtn);
        bar.addView(button("Save snapshot", new View.OnClickListener() { @Override public void onClick(View v) { snapshot(); } }));
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) Ui.dp(this, 44)));

        info = new TextView(this);
        info.setTextColor(Ui.TEXT_DIM);
        info.setTextSize(12);
        info.setPadding(p * 2, p / 2, p, p / 2);
        root.addView(info);

        ListView list = new ListView(this);
        list.setDivider(null);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int i) { return rows.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View convert, ViewGroup parent) { return rowView(rows.get(i), convert); }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override public void onItemClick(android.widget.AdapterView<?> p, View v, int pos, long id) {
                Row r = rows.get(pos);
                if (r.getter == null) { r.service.explore = !r.service.explore; refresh(); }
                else graph(r.getter);
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    private TextView button(String s, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Ui.TEXT);
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        t.setPadding((int) Ui.dp(this, 12), 0, (int) Ui.dp(this, 12), 0);
        t.setOnClickListener(l);
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return t;
    }

    private boolean changed(String key) {
        Series s = app.engine.series("raw:" + key);
        return s.size() > 1 && s.stats(Long.MIN_VALUE, Long.MAX_VALUE, stats) && stats[1] - stats[0] > 1e-9;
    }

    private void refresh() {
        List<FactoryService> services = app.runner.services();
        rows.clear();
        if (app.runner.demoMode) {
            info.setText("Demo data is on. Turn it off in the main menu (MENU) to explore the real car.");
        } else if (services == null) {
            info.setText("Discovering OEM services…");
        } else if (services.isEmpty()) {
            info.setText("No OEM services found: this does not look like a Gen5W head unit.");
        } else {
            info.setText(services.size() + " services · tap a service to start/stop reading · tap a signal for a graph · "
                    + "start the car/drive, then tick \"changing only\" to find live signals");
            String q = filter.getText().toString().trim().toLowerCase(Locale.US);
            for (FactoryService s : services) {
                Row h = new Row();
                h.service = s;
                rows.add(h);
                if (!s.explore) continue;
                for (FactoryService.Getter g : s.getters) {
                    if (q.length() > 0 && !g.key.toLowerCase(Locale.US).contains(q)) continue;
                    if (changingOnly && !changed(g.key)) continue;
                    Row r = new Row();
                    r.service = s; r.getter = g;
                    rows.add(r);
                }
            }
        }
        adapter.notifyDataSetChanged();
    }

    private View rowView(Row r, View convert) {
        TextView t = convert instanceof TextView ? (TextView) convert : new TextView(this);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(13);
        int p = (int) Ui.dp(this, 8);
        t.setPadding(p * 2, p, p, p);
        if (r.getter == null) {
            t.setBackgroundColor(0xFF1F2328);
            t.setTextColor(Ui.TEXT);
            t.setText((r.service.explore ? "▼ " : "▶ ") + r.service.alias + "   " + r.service.iface + "   (" + r.service.getters.size() + " getters)");
        } else {
            Series s = app.engine.series("raw:" + r.getter.key);
            boolean seen = s.stats(Long.MIN_VALUE, Long.MAX_VALUE, stats);
            boolean varies = seen && stats[1] - stats[0] > 1e-9;
            boolean live = seen && SystemClock.elapsedRealtime() - s.lastTime() < 2500 && s.size() > 1 && varies
                    && Math.abs(s.valueAt(s.lastTime()) - s.valueAt(s.lastTime() - 2000)) > 1e-9;
            t.setBackgroundColor(live ? 0xFF2A2415 : Ui.BG);
            t.setTextColor(live ? Ui.ACCENT : varies ? Ui.TEXT : Ui.TEXT_DIM);
            String val = seen ? trim(stats[3]) : "—";
            String range = seen ? "[" + trim(stats[0]) + " … " + trim(stats[1]) + "]" : r.getter.status;
            t.setText(pad(r.getter.name, 34) + pad(val, 14) + pad(range, 26) + (seen ? "" : ""));
        }
        return t;
    }

    private static String pad(String s, int n) { StringBuilder b = new StringBuilder(s); while (b.length() < n) b.append(' '); return b.toString(); }
    private static String trim(double v) { return v == Math.rint(v) && Math.abs(v) < 1e9 ? Long.toString((long) v) : String.format(Locale.US, "%.3f", v); }

    private void graph(final FactoryService.Getter g) {
        Model.PanelDef def = new Model.PanelDef();
        def.title = g.key;
        Model.SeriesDef sd = new Model.SeriesDef();
        sd.signal = "raw:" + g.key;
        sd.label = g.name;
        sd.unit = "";
        sd.color = Model.PALETTE[1];
        def.series.add(sd);
        final PanelView pv = new TimeSeriesPanel(this, def, app.engine);
        final Handler h = new Handler();
        final Runnable tick = new Runnable() {
            @Override public void run() { pv.tick(SystemClock.elapsedRealtime(), 120000); h.postDelayed(this, 100); }
        };
        pv.setMinimumHeight((int) Ui.dp(this, 260));
        AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK).setView(pv)
                .setPositiveButton("Close", null).create();
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface x) { h.removeCallbacks(tick); }
        });
        d.show();
        d.getWindow().setLayout((int) Ui.dp(this, 640), (int) Ui.dp(this, 340));
        h.post(tick);
    }

    private void snapshot() {
        List<FactoryService> services = app.runner.services();
        if (services == null) return;
        StringBuilder sb = new StringBuilder("# cherrise signal snapshot\n# key\tlast\tmin\tmax\tstatus\n");
        for (FactoryService s : services) {
            sb.append("# service ").append(s.serviceName).append(" ").append(s.iface).append('\n');
            for (FactoryService.Getter g : s.getters) {
                Series ser = app.engine.series("raw:" + g.key);
                boolean seen = ser.stats(Long.MIN_VALUE, Long.MAX_VALUE, stats);
                sb.append(g.key).append('\t').append(seen ? trim(stats[3]) : "").append('\t').append(seen ? trim(stats[0]) : "")
                  .append('\t').append(seen ? trim(stats[1]) : "").append('\t').append(g.status).append('\n');
            }
        }
        String name = "signals-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
        Toast.makeText(this, Storage.writeSnapshot(this, name, sb.toString()), Toast.LENGTH_LONG).show();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            Recorder r = app.runner.recorder;
            recBtn.setText(r.isActive() ? "■ Stop (" + r.rows() + " rows)" : "● Record all");
            recBtn.setTextColor(r.isActive() ? 0xFFF2495C : Ui.TEXT);
            refresh();
            ui.postDelayed(this, 500);
        }
    };

    @Override protected void onStart() {
        super.onStart();
        app.runner.acquire();
        List<FactoryService> s = app.runner.services();
        if (s != null) for (FactoryService f : s) for (String[] k : FactoryService.KNOWN) if (k[1].equals(f.alias)) f.explore = true;
        running = true;
        ui.post(tick);
    }

    @Override protected void onStop() {
        running = false;
        ui.removeCallbacks(tick);
        List<FactoryService> s = app.runner.services();
        if (s != null) for (FactoryService f : s) f.explore = false; // stop reading everything when leaving
        app.runner.release();
        super.onStop();
    }
}
