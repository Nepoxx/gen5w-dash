package gen5w.dash;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Dependency-free tests (no JUnit): run with scripts/test.sh. */
public final class CoreTest {
    static int failures = 0, checks = 0;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) { failures++; System.out.println("FAIL: " + what); }
    }

    static void near(double a, double b, String what) { check(Math.abs(a - b) < 1e-6, what + " (" + a + " vs " + b + ")"); }

    public static void main(String[] args) throws Exception {
        series();
        expr();
        engine();
        derive();
        derivedKinds();
        efficiency();
        stopAfterRegen();
        signedBits();
        model();
        units();
        demo();
        recorder();
        System.out.println(checks + " checks, " + failures + " failures");
        System.exit(failures == 0 ? 0 : 1);
    }

    static void series() {
        Series s = new Series(5);
        for (int i = 0; i < 8; i++) s.add(i * 100L, i);
        check(s.size() == 5, "ring keeps capacity");
        near(s.last(), 7, "last");
        double[] st = new double[4];
        check(s.stats(0, 10000, st), "stats has data");
        near(st[0], 3, "min after wrap"); near(st[1], 7, "max"); near(st[2], 5, "mean");
        s.add(0, 99); // older than last: ignored
        near(s.last(), 7, "non-monotonic sample ignored");
        s.add(900, Double.NaN);
        near(s.last(), 7, "NaN ignored");
        near(s.valueAt(450), 4, "valueAt");
        check(Double.isNaN(s.valueAt(2000, 500)), "valueAt ignores a sample older than maxAge");
        check(Double.isNaN(s.valueAt(10)), "valueAt before first sample is NaN");

        Series big = new Series(20000);
        for (int i = 0; i < 10000; i++) big.add(i, i == 5000 ? 1000 : Math.sin(i / 50.0));
        long[] t = new long[200]; float[] v = new float[200];
        int n = big.decimate(0, 10000, t, v);
        check(n > 0 && n <= 200, "decimate bounded: " + n);
        float max = 0; for (int i = 0; i < n; i++) max = Math.max(max, v[i]);
        near(max, 1000, "decimation keeps spikes");
        boolean sorted = true; for (int i = 1; i < n; i++) if (t[i] < t[i - 1]) sorted = false;
        check(sorted, "decimated points are time-ordered");
        check(big.decimate(20000, 30000, t, v) == 0, "empty window");
    }

    static void expr() {
        Expr.Resolver r = new Expr.Resolver() {
            @Override public double get(String n) { return n.equals("a") ? 3 : n.equals("hv.v") ? 600 : Double.NaN; }
        };
        near(Expr.parse("1 + 2 * 3").eval(r), 7, "precedence");
        near(Expr.parse("(1 + 2) * 3").eval(r), 9, "parens");
        near(Expr.parse("-a ^ 2").eval(r), -9, "unary minus vs power");
        near(Expr.parse("2 ^ 3 ^ 2").eval(r), 512, "power right-assoc");
        near(Expr.parse("hv.v * 2 / 1000").eval(r), 1.2, "dotted identifiers");
        near(Expr.parse("clamp(a * 5, 0, 10)").eval(r), 10, "clamp");
        near(Expr.parse("max(abs(-4), a)").eval(r), 4, "functions");
        near(Expr.parse("1.5e2").eval(r), 150, "exponent literal");
        check(Double.isNaN(Expr.parse("a / 0").eval(r)), "division by zero is NaN");
        near(Expr.parse("if(gt(a, 2), 10, 20)").eval(r), 10, "if/gt true");
        near(Expr.parse("if(lt(a, 2), 10, 20)").eval(r), 20, "if/lt false");
        check(Double.isNaN(Expr.parse("if(gt(a, 5), 1, nan())").eval(r)), "nan() has no value");
        check(Double.isNaN(Expr.parse("if(gt(missing, 5), 1, 2)").eval(r)), "condition on missing signal is NaN");
        near(Expr.parse("coalesce(missing, a)").eval(r), 3, "coalesce falls through NaN");
        near(Expr.parse("coalesce(a, 9)").eval(r), 3, "coalesce keeps first value");
        check(Double.isNaN(Expr.parse("missing + 1").eval(r)), "missing signal propagates NaN");
        check(Expr.parse("a * b + max(c, a)").names().equals(new java.util.LinkedHashSet<>(Arrays.asList("a", "b", "c"))), "names()");
        for (String bad : new String[]{"1 +", "(1", "foo(1)", "1 2", "max(1)", "$x"}) {
            try { Expr.parse(bad); check(false, "should reject: " + bad); } catch (IllegalArgumentException ok) { check(true, "rejects " + bad); }
        }
    }

    static String resource(String path) throws Exception {
        InputStream in = new java.io.FileInputStream("app/src/main/assets/" + path);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[4096]; int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    static void engine() throws Exception {
        Model.Dashboard d = Model.parse("t", "{\"signals\":{\"speed\":{\"source\":\"x.spd\",\"scale\":0.5,\"offset\":1}},"
            + "\"derived\":[{\"name\":\"kw\",\"expr\":\"v*a/1000\"},{\"name\":\"kwh\",\"integrate\":\"kw\"}],\"panels\":[]}");
        SignalEngine e = new SignalEngine();
        List<Model.Dashboard> l = new ArrayList<>(); l.add(d);
        e.configure(l);
        check(e.sourceKeys().contains("x.spd"), "sourceKeys");
        e.onRaw("x.spd", 100, 0);
        near(e.latest("speed"), 51, "scale+offset");
        // 600 V * 100 A = 60 kW for one hour => 60 kWh
        e.putDirect("v", 600, 0); e.putDirect("a", 100, 0); e.evaluateDerived(0);
        near(e.latest("kw"), 60, "derived expr");
        for (long t = 1000; t <= 3600000; t += 1000) { e.putDirect("v", 600, t); e.putDirect("a", 100, t); e.evaluateDerived(t); }
        e.putDirect("v", 600, 4000000); e.putDirect("a", 100, 4000000); e.evaluateDerived(4000000); // long gap: not integrated
        near(e.latest("kwh"), 60, "integral over an hour");
        e.clearHistory();
        check(Double.isNaN(e.latest("kw")), "clearHistory");
    }

    static void signedBits() throws Exception {
        Model.Dashboard d = Model.parse("t", "{\"signals\":{\"p\":{\"source\":\"x\",\"signed_bits\":10,\"scale\":2}}}");
        SignalEngine e = new SignalEngine();
        List<Model.Dashboard> l = new ArrayList<>(); l.add(d);
        e.configure(l);
        e.onRaw("x", 1023, 0); near(e.latest("p"), -2, "10-bit 1023 = -1 (x scale 2)");
        e.onRaw("x", 1005, 1); near(e.latest("p"), -38, "10-bit 1005 = -19");
        e.onRaw("x", 110, 2); near(e.latest("p"), 220, "positive stays positive");
        e.onRaw("x", 511, 3); near(e.latest("p"), 1022, "max positive");
        e.onRaw("x", 512, 4); near(e.latest("p"), -1024, "min negative");
    }

    static void derive() throws Exception {
        Model.Dashboard d = Model.parse("t", "{\"derived\":[{\"name\":\"kw\",\"derive\":\"e\",\"window_s\":20,\"factor\":-0.001}]}");
        SignalEngine e = new SignalEngine();
        List<Model.Dashboard> l = new ArrayList<>(); l.add(d);
        e.configure(l);
        // energy falls 10 Wh/s = 36 kWh/h = 36 kW of discharge
        for (long t = 0; t <= 40000; t += 500) { e.putDirect("e", 50000 - t / 100.0, t); e.evaluateDerived(t); if (t == 5000) check(Double.isNaN(e.latest("kw")), "derive waits for half a window"); }
        near(e.latest("kw"), 36, "derive: -dE/dt in kW");
        try { Model.parse("x", "{\"derived\":[{\"name\":\"a\",\"derive\":\"e\",\"window_s\":0}]}"); check(false, "bad window rejected"); }
        catch (org.json.JSONException ok) { check(true, "bad window rejected"); }
    }

    static void derivedKinds() throws Exception {
        Model.Dashboard d = Model.parse("t", "{\"derived\":["
            + "{\"name\":\"used\",\"delta\":\"e\",\"factor\":-1},"
            + "{\"name\":\"st\",\"schmitt\":\"x\",\"enter\":8,\"exit\":3},"
            + "{\"name\":\"g\",\"expr\":\"if(gt(x, 100), 1, nan())\",\"hold\":true}],\"panels\":[{\"signal\":\"st\",\"texts\":{\"-1\":\"WORSE\",\"1\":\"BETTER\"}}]}");
        check("WORSE".equals(d.panels.get(0).texts.get(-1L)) && "BETTER".equals(d.panels.get(0).texts.get(1L)), "stat texts parsed");
        SignalEngine e = new SignalEngine();
        List<Model.Dashboard> l = new ArrayList<>(); l.add(d);
        e.configure(l);
        e.putDirect("e", 50, 0); e.putDirect("x", 0, 0); e.evaluateDerived(0);
        e.putDirect("e", 48.5, 1000); e.evaluateDerived(1000);
        near(e.latest("used"), 1.5, "delta = energy used since first sample");
        // Schmitt: must pass +-8 to leave steady, then stays until inside +-3
        double[] in = {0, 5, 7.9, 8, 6, 4, 3.5, 2.9, 5, 7, -7, -8.5, -5, -3.1, -2, 0, 2};
        double[] want = {0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0, -1, -1, -1, 0, 0, 0};
        long t = 2000;
        for (int i = 0; i < in.length; i++, t += 1000) {
            e.putDirect("x", in[i], t); e.evaluateDerived(t);
            near(e.latest("st"), want[i], "schmitt step " + i + " (in " + in[i] + ")");
        }
        // hold: unavailable (NaN) result keeps the last good value; never-good stays unavailable
        check(Double.isNaN(e.latest("g")), "hold: nothing before first good value");
        e.putDirect("x", 150, t); e.evaluateDerived(t); t += 1000;
        near(e.latest("g"), 1, "hold: good value passes");
        e.putDirect("x", 10, t); e.evaluateDerived(t);
        near(e.latest("g"), 1, "hold: keeps last good value when unavailable");
        e.clearHistory();
        check(Double.isNaN(e.latest("g")), "clearHistory forgets held value");
        try { Model.parse("x", "{\"derived\":[{\"name\":\"a\",\"schmitt\":\"x\",\"enter\":3,\"exit\":5}]}"); check(false, "exit >= enter rejected"); }
        catch (org.json.JSONException ok) { check(true, "exit >= enter rejected"); }
        Model.parse("x", "{\"derived\":[{\"name\":\"a\",\"derive\":\"e\",\"window_s\":900}]}");
        check(true, "15 min derive window accepted");
    }

    static void efficiency() throws Exception {
        SignalEngine e = new SignalEngine();
        List<Model.Dashboard> l = new ArrayList<>();
        l.add(Model.parse("eff", resource("dashboards/efficiency.json")));
        e.configure(l);
        DemoSource demo = new DemoSource();
        double dist = 0, firstE = Double.NaN;
        long stoppedSince = -1;
        for (long t = 0; t <= 1200000; t += 125) {     // 20 minutes of demo driving
            demo.step(e, t);
            if (Double.isNaN(firstE) && !Double.isNaN(e.latest("energy_kwh"))) firstE = e.latest("energy_kwh");
            if (t == 200000) check(!Double.isNaN(e.latest("eff_5m")) && Double.isNaN(e.latest("eff_15m")), "5 min efficiency appears before 15 min");
        }
        double e5 = e.latest("eff_5m"), e15 = e.latest("eff_15m"), et = e.latest("eff_trip");
        check(e5 > 8 && e5 < 60, "5 min efficiency plausible: " + e5);
        check(e15 > 8 && e15 < 60 && et > 8 && et < 60, "15 min / trip efficiency plausible: " + e15 + " / " + et);
        double km = e.latest("dist_km"), used = e.latest("trip_kwh");
        near(used / km * 100, et, "trip efficiency = used / distance");
        double kwh = e.latest("energy_kwh"), range = e.latest("range_est");
        check(range > 0, "range estimate exists");
        near(range, kwh / e.latest("eff_15m") * 100, "range = remaining / 15 min efficiency");
        double tr = e.latest("trend_pct"), ts = e.latest("trend_state");
        check(!Double.isNaN(tr) && (ts == -1 || ts == 0 || ts == 1), "trend produced: " + tr + " -> " + ts);
        near(e.latest("gom_km"), Math.round(kwh / 0.185), "GoM = base + extra");
        System.out.printf("  demo 20 min: %.1f km, %.2f kWh used, eff 5m %.1f / 15m %.1f / trip %.1f kWh/100km, range %.0f km (GoM %.0f), trend %.1f %% -> %.0f%n",
            km, used, e5, e15, et, range, e.latest("gom_km"), tr, ts);
    }

    /** Seen on the car: braking to a stop, the counter gains a step while little distance is left in the 1 min window. */
    static void stopAfterRegen() throws Exception {
        SignalEngine e = new SignalEngine();
        List<Model.Dashboard> l = new ArrayList<>();
        l.add(Model.parse("eff", resource("dashboards/efficiency.json")));
        e.configure(l);
        double raw = 21200, min = 0;
        long t = 0;
        for (; t <= 200000; t += 250) {                       // 50 km/h until 100 s, brake to 0 by 110 s, then wait
            double kmh = t < 100000 ? 50 : Math.max(0, 50 - (t - 100000) / 200.0);
            if (t % 4000 == 0 && t < 100000) raw -= 10;       // 20 Wh every 4 s = 36 kWh/100km
            if (t == 108000) raw += 48;                       // +96 Wh from regen
            e.onRaw("hscan.getCarSpeed", kmh, t);
            e.onRaw("cluster.batt_energy_raw", raw, t);
            e.evaluateDerived(t);
            if (!Double.isNaN(e.latest("eff_1m"))) min = Math.min(min, e.latest("eff_1m"));
        }
        check(min > -40, "1 min efficiency stays bounded through a regen stop: " + min);
        check(t - e.series("eff_1m").lastTime() > 30000, "1 min efficiency goes blank when stopped instead of freezing");
        check(t - e.series("eff_5m").lastTime() <= 250 && e.latest("eff_5m") > 0, "5 min efficiency still shown when stopped");
    }

    static void units() {
        Units imp = new Units(true, true), m = Units.METRIC;
        near(imp.value("km", 100), 62.1371192, "km to miles");
        near(imp.value("km/h", 100), 62.1371192, "km/h to mph");
        near(imp.value("kWh/100km", 20), 3.10685596, "20 kWh/100km = 3.1 mi/kWh");
        check(imp.value("kWh/100km", 15) > imp.value("kWh/100km", 25), "using less gives more mi/kWh");
        for (double v : new double[]{3, 0, -114}) {
            near(imp.value("kWh/100km", v), 10, "mi/kWh capped at " + v);
            check(imp.capped("kWh/100km", v), "marked as capped at " + v);
        }
        check(!imp.capped("kWh/100km", 20) && !m.capped("kWh/100km", -114) && !imp.capped("km", 500), "not capped");
        check(Double.isNaN(imp.value("kWh/100km", Double.NaN)), "no efficiency stays NaN");
        near(imp.value("°C", -40), -40, "-40 C = -40 F");
        near(imp.value("°C", 100), 212, "100 C = 212 F");
        near(imp.value("kWh", 42), 42, "energy unchanged");
        check(Double.isNaN(imp.value("km", Double.NaN)), "NaN stays NaN");
        check(imp.label("km").equals("mi") && imp.label("km/h").equals("mph") && imp.label("kWh/100km").equals("mi/kWh")
            && imp.label("°C").equals("°F") && imp.label("kW").equals("kW"), "imperial labels");
        check(imp.title("Range (km): estimates").equals("Range (mi): estimates"), "title km");
        check(imp.title("Efficiency (kWh/100km), Speed km/h, Temp (°C)").equals("Efficiency (mi/kWh), Speed mph, Temp (°F)"), "title units");
        near(m.value("km", 100), 100, "metric unchanged");
        check(m.title("Range (km)").equals("Range (km)") && m.label("°C").equals("°C"), "metric names unchanged");
        Units uk = new Units(true, false);
        check(uk.label("km").equals("mi") && uk.label("°C").equals("°C"), "miles with celsius");
    }

    static void model() throws Exception {
        for (String f : new String[]{"overview", "ev", "efficiency"}) {
            Model.Dashboard d = Model.parse(f, resource("dashboards/" + f + ".json"));
            check(d.panels.size() > 3, f + " has panels");
            check(d.rows() >= 15, f + " rows");
            for (Model.PanelDef p : d.panels) check(!p.series.isEmpty(), f + "/" + p.title + " has series");
        }
        check(Model.parseColor("#73BF69", 0) == 0xFF73BF69, "color #rrggbb");
        check(Model.parseColor("80112233", 0) == 0x80112233, "color aarrggbb");
        check(Model.parseColor("nope", 7) == 7, "bad color falls back");
        try { Model.parse("x", "{\"panels\":[{\"pos\":[20,0,10,3]}]}"); check(false, "pos overflow rejected"); }
        catch (org.json.JSONException ok) { check(true, "pos overflow rejected"); }
        try { Model.parse("x", "{\"derived\":[{\"name\":\"a\",\"expr\":\"1+\"}]}"); check(false, "bad expr rejected"); }
        catch (IllegalArgumentException ok) { check(true, "bad expr rejected"); }
        Model.Dashboard d = Model.parse("x", "{\"panels\":[{\"signal\":\"s\",\"thresholds\":[{\"color\":\"#00ff00\"},{\"value\":5,\"color\":\"#ff0000\"}]}]}");
        List<Model.Threshold> th = d.panels.get(0).thresholds;
        check(Model.colorFor(th, 1, 0) == 0xFF00FF00, "threshold base");
        check(Model.colorFor(th, 5, 0) == 0xFFFF0000, "threshold step");
        check(d.panels.get(0).series.get(0).signal.equals("s"), "signal shorthand");
    }

    static void recorder() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("rec").toFile();
        Recorder r = new Recorder();
        r.start(dir, "t", Arrays.asList("hscan.getA", "sig:speed", "we,ird"), 0);
        check(r.isActive(), "recorder active");
        r.set("hscan.getA", 5); r.set("sig:speed", 12.34567891); r.set("nope", 1);
        r.row(100, 1000);
        r.set("hscan.getA", -2);
        r.row(200, 1100);
        r.stop();
        check(!r.isActive() && r.rows() == 2, "recorder rows");
        String[] lines = new String(java.nio.file.Files.readAllBytes(new java.io.File(dir, "t.csv").toPath()), "UTF-8").split("\n");
        check(lines[0].equals("t_ms,wall_ms,hscan.getA,sig:speed,\"we,ird\""), "csv header quoting: " + lines[0]);
        check(lines[1].equals("100,1000,5,12.3457,"), "csv row 1: " + lines[1]);
        check(lines[2].equals("200,1100,-2,,"), "stale values blank: " + lines[2]);
    }

    static void demo() throws Exception {
        SignalEngine e = new SignalEngine();
        List<Model.Dashboard> l = new ArrayList<>();
        l.add(Model.parse("ev", resource("dashboards/ev.json")));
        e.configure(l);
        DemoSource demo = new DemoSource();
        double maxKw = -1e9, maxSpeed = 0;
        for (long t = 0; t <= 300000; t += 125) {
            demo.step(e, t);
            double kw = e.latest("batt_kw_est");
            if (!Double.isNaN(kw)) maxKw = Math.max(maxKw, kw);
            if (!Double.isNaN(e.latest("speed"))) maxSpeed = Math.max(maxSpeed, e.latest("speed"));
        }
        check(maxKw > 20 && maxKw < 200, "demo battery power estimate plausible: " + maxKw);
        check(maxSpeed > 100 && maxSpeed < 170, "demo speed plausible: " + maxSpeed);
        double soc = e.latest("hv_soc");
        check(soc < 82 && soc > 70, "soc drains plausibly: " + soc);
        double tp = e.latest("batt_temp_min");
        check(tp >= 25 && tp < 60 && tp == Math.rint(tp), "pack temp is whole degrees and plausible: " + tp);
    }
}
