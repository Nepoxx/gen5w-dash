package gen5w.dash;

/** Simulates an EV drive cycle so dashboards can be developed and demoed without the car. */
public final class DemoSource {
    private static final double MASS = 2100, CDA = 0.62, CRR = 0.011, RHO = 1.2, G = 9.81;
    private static final double PACK_KWH = 77.4, MOTOR_MAX_KW = 168;

    private double v;             // m/s
    private double soc = 82;      // %
    private double tMotor = 38, tInverter = 36, tBattery = 29, tCabinLoop = 24;
    private double pedal, steer, steerTarget;
    private long last = -1;
    private final double[] phase = {0};

    /** Advance the simulation to {@code t} (ms) and push all signals into {@code engine}. */
    public void step(SignalEngine engine, long t) {
        if (last < 0) last = t;
        double dt = Math.min(0.25, (t - last) / 1000.0);
        last = t;
        if (dt <= 0) return;
        phase[0] += dt;
        double cycle = phase[0] % 120;

        // Target speed profile: pull away, cruise, hard accel, lift, brake to a stop.
        double target;
        if (cycle < 15) target = 50 / 3.6 * (cycle / 15);
        else if (cycle < 35) target = 50 / 3.6;
        else if (cycle < 48) target = (50 + 90 * (cycle - 35) / 13) / 3.6;
        else if (cycle < 70) target = 140 / 3.6 - (cycle - 48) * 0.2;
        else if (cycle < 95) target = Math.max(0, 135 / 3.6 * (1 - (cycle - 70) / 25));
        else target = 0;

        double err = target - v;
        double accel = Math.max(-3.2, Math.min(cycle >= 35 && cycle < 48 ? 4.2 : 2.0, err * 1.4));
        double drag = 0.5 * RHO * CDA * v * v + CRR * MASS * G * (v > 0.2 ? 1 : 0);
        double wheelW = (MASS * accel + drag) * v;
        double kw = wheelW >= 0 ? wheelW / 1000 / 0.90 : wheelW / 1000 * 0.65; // regen is less efficient
        kw = Math.max(-90, Math.min(MOTOR_MAX_KW, kw)) + 0.4 /* hotel load */;
        v = Math.max(0, v + accel * dt);

        double hvV = 690 - (82 - soc) * 1.1 - Math.max(0, kw) * 0.35 + Math.min(0, kw) * 0.18;
        double hvA = kw * 1000 / hvV;
        soc -= kw / PACK_KWH / 36.0 * dt; // kW * h / kWh * 100 → dt seconds
        pedal = Math.max(0, Math.min(100, accel > 0 ? 18 + accel * 18 : 0));
        double brake = accel < -1.0 ? Math.min(100, -accel * 22) : 0;
        if (cycle > 5 && Math.abs(steer - steerTarget) < 1 && Math.random() < dt * 0.4) steerTarget = (Math.random() - 0.5) * 120 * (v > 1 ? 1 : 0);
        steer += (steerTarget - steer) * Math.min(1, dt * 3);

        double load = Math.abs(kw) / MOTOR_MAX_KW;
        tMotor += ((38 + 55 * load * load) - tMotor) * dt / 25;
        tInverter += ((35 + 42 * load) - tInverter) * dt / 18;
        tBattery += ((27 + 14 * load + 0.1 * (82 - soc)) - tBattery) * dt / 90;
        tCabinLoop += ((24 + 4 * load) - tCabinLoop) * dt / 60;

        double rpmEquiv = v / 0.33 * 9.0 * 60 / (2 * Math.PI) * 0.82; // motor speed through the reduction gear
        engine.putDirect("speed", v * 3.6, t);
        engine.putDirect("motor_rpm", rpmEquiv, t);
        engine.putDirect("motor_torque", rpmEquiv < 50 ? 0 : kw * 9549 / rpmEquiv, t);
        // what the head unit really offers: cluster battery packet (whole °C, 0.5 % SOC, energy in coarse steps) and HEV flags
        double energyWh = Math.floor(soc / 100 * PACK_KWH * 1000 * 0.85 / 70) * 70;   // the real counter moves in ~70 Wh steps
        engine.putDirect("energy_kwh", energyWh / 1000, t);
        engine.putDirect("gom_base", Math.round(energyWh / 1000 / 0.185), t);   // the car's own range estimate
        engine.putDirect("gom_add", 0, t);
        engine.putDirect("batt_temp_min", Math.round(tBattery), t);
        engine.putDirect("out_temp", 8, t);
        engine.putDirect("climate_kw", 0.3 + 0.9 * Math.max(0, 1 - phase[0] / 60 % 1), t);
        engine.putDirect("motor_kw", Math.round(kw), t);   // the real flag is whole kW
        engine.putDirect("ecu_kw", 0.5 + 0.2 * Math.sin(phase[0] / 7), t);
        engine.putDirect("batheat_kw", tBattery < 20 ? 1.5 : 0, t);
        engine.putDirect("hv_v", hvV, t);
        engine.putDirect("hv_a", hvA, t);
        engine.putDirect("hv_soc", soc, t);
        engine.putDirect("coolant_motor", tMotor, t);
        engine.putDirect("coolant_inverter", tInverter, t);
        engine.putDirect("coolant_battery", tBattery, t);
        engine.putDirect("coolant_cabin", tCabinLoop, t);
        engine.putDirect("pedal", pedal, t);
        engine.putDirect("brake", brake, t);
        engine.putDirect("steering", steer, t);
        engine.putDirect("soc12v", 92 + Math.sin(phase[0] / 30) * 2, t);
        engine.evaluateDerived(t);
    }
}
