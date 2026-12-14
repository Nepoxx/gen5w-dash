package cherrise.quietstart;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private TextView status, log;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF111217);
        root.setPadding(p, p, p, p);

        root.addView(text("Quiet Start", 22, 0xFFFF9830, true));
        root.addView(text("Hides the notice the car shows when it starts (the same call HMG-API's \"dismiss startup notice\" uses). "
                + "It only acts while the car is in Park, and does nothing else. It is a notice the driver is meant to read, "
                + "so it is off until you turn it on.", 14, 0xFF8E9298, false));

        Switch auto = new Switch(this);
        auto.setText("Dismiss it automatically after the head unit starts");
        auto.setTextColor(0xFFD8D9DA);
        auto.setTextSize(16);
        auto.setPadding(0, p, 0, p);
        auto.setChecked(Store.auto(this));
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) { Store.setAuto(MainActivity.this, on); refresh(); }
        });
        root.addView(auto);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Button now = new Button(this);
        now.setText("Dismiss now (needs Park)");
        now.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Notice.Result r = Notice.dismiss(MainActivity.this);
                Store.log(MainActivity.this, "manual: " + r.text);
                refresh();
            }
        });
        row.addView(now);
        status = text("", 14, 0xFFD8D9DA, false);
        status.setPadding(p, 0, 0, 0);
        row.addView(status);
        root.addView(row);

        root.addView(text("Log", 14, 0xFF8E9298, true));
        ScrollView sv = new ScrollView(this);
        log = text("", 13, 0xFFD8D9DA, false);
        log.setTypeface(Typeface.MONOSPACE);
        sv.addView(log);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        refresh();
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 6, 0, 6);
        return t;
    }

    private void refresh() {
        int park = Notice.inPark(this);
        status.setText(park == 1 ? "Gear: Park" : park == 0 ? "Gear: not in Park" : "Gear: unknown (not a Gen5W head unit?)");
        status.setTextColor(park == 1 ? 0xFF73BF69 : 0xFFFF9830);
        log.setText(Store.log(this));
    }

    @Override protected void onResume() { super.onResume(); refresh(); }
}
