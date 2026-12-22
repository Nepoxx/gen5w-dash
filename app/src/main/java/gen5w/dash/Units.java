package gen5w.dash;

/**
 * Display units. Signals, thresholds, derived expressions and recordings are always metric; panels convert only what
 * they draw. No Android types so it is unit-testable.
 */
public final class Units {
    private static final double MI_PER_KM = 0.621371192;

    /** Top of the mi/kWh scale: coasting and regen would otherwise read as infinite or negative. */
    public static final double MAX_MI_PER_KWH = 10;

    public final boolean miles, fahrenheit;

    public Units(boolean miles, boolean fahrenheit) {
        this.miles = miles;
        this.fahrenheit = fahrenheit;
    }

    public static final Units METRIC = new Units(false, false);

    /** {@code v}, given in the metric {@code unit}, as shown on screen. NaN stays NaN; unknown units pass through. */
    public double value(String unit, double v) {
        if (miles && (unit.equals("km") || unit.equals("km/h"))) return v * MI_PER_KM;
        // miles users read efficiency the other way up, as distance per energy
        if (inverts(unit)) return v <= 100 * MI_PER_KM / MAX_MI_PER_KWH ? MAX_MI_PER_KWH : 100 * MI_PER_KM / v;
        if (fahrenheit && unit.equals("°C")) return v * 9 / 5 + 32;
        return v;
    }

    /** Whether a larger metric value is shown as a smaller number. */
    public boolean inverts(String unit) { return miles && unit.equals("kWh/100km"); }

    /** Whether {@code v} is off the top of the mi/kWh scale. */
    public boolean capped(String unit, double v) { return inverts(unit) && value(unit, v) >= MAX_MI_PER_KWH; }

    /** The name to show for the metric {@code unit}. */
    public String label(String unit) {
        if (miles && unit.equals("km")) return "mi";
        if (miles && unit.equals("km/h")) return "mph";
        if (miles && unit.equals("kWh/100km")) return "mi/kWh";
        if (fahrenheit && unit.equals("°C")) return "°F";
        return unit;
    }

    /** Rewrites unit names written into a panel title, e.g. "Range (km)". */
    public String title(String s) {
        if (miles) s = s.replace("kWh/100km", "mi/kWh").replace("km/h", "mph").replace("(km)", "(mi)");
        if (fahrenheit) s = s.replace("°C", "°F");
        return s;
    }
}
