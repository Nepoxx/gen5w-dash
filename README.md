# gen5w-dash

A Grafana-style "nerd stats" dashboard for a Hyundai/Kia **Gen5W** head unit, shipped as a
[NEMESIS](https://github.com/xwtk/hmg_nemesis/wiki/Packages) package. Live time-series graphs, stat tiles,
gauges and bar gauges on a fit-to-screen grid, defined in plain JSON.

> **Status: 0.1, untested on a real car.** Rendering, the engine and the install package are tested in a KitKat
> emulator with simulated data. Which signals your car exposes is unknown until you run the Signal explorer on it.

## What is in it

- **Panels**: `timeseries` (auto-scaling axis, fill, legend with live values, drag for a crosshair tooltip),
  `stat` (big number + sparkline, threshold colours), `gauge` (270° arc), `bar` (horizontal bars, e.g. temperatures).
- Tap a panel to focus it full screen; time range 30s/1m/5m/15m; pause to inspect.
- **Units** (MENU → Settings): km (kWh/100km) or miles (mi/kWh, topping out at "10+"), °C or °F. Only the display is converted: dashboard JSON (units,
  thresholds, `min`/`max`) and recordings stay metric. Assumes the car reports metric values; untested on a car set to miles.
- **Derived signals**: `"expr": "hv_v * hv_a / 1000"` (motor kW from pack volts × amps), and
  `"integrate": "motor_kw"` (kWh used). Expressions support `+ - * / ^`, `abs min max sqrt pow clamp`.
- **Signal explorer** (MENU → Signal explorer): lists every numeric getter on the head unit's OEM services
  (`tm_hscan_service`, `com.hkmc.micom.system`, and any other non-Android binder service whose interface class
  is loadable) with live raw values. Tick **changing only** while driving to find the getter behind a coolant
  temperature or power figure; tap a row for a live graph; **Save snapshot** writes the full list to USB.
- **Record ALL signals** (MENU → Record, or the button in the explorer): polls *every* readable getter on *every*
  OEM service twice a second, plus all mapped/derived dashboard signals (`sig:<name>`), into a wide CSV
  (`t_ms,wall_ms,hscan.getX,…,sig:motor_kw,…`, blank = no value, flushed every row, 150 MB cap). A
  `.meta.txt` next to it records head-unit firmware/build properties and every service, interface and getter
  with its read status. Header shows `● REC` with time and size. MENU → Show / export recordings copies
  them to `<usb>/gen5w/logs/` — and stopping a recording copies it to a plugged-in stick automatically. Android 4.4 often
  forbids apps from writing a stick's root, so it also tries `<usb>/Android/data/gen5w.dash/files/gen5w/logs/`;
  if both fail, the message lists exactly what it tried and the recording stays on the head unit (**USB writes are unverified on real hardware**). Files live in the app's external files dir
  (`/sdcard/Android/data/gen5w.dash/files/gen5w/logs/`, `adb pull`-able), or internal storage if that is
  unavailable. Recording works in demo mode too (signals only).
- **Demo data**: simulates an EV drive cycle so you can design dashboards at the desk.
- Read-only: only methods named `getXxx`/`isXxx` with no arguments (plus `getCarSpeed(byte 0)`) are ever called.
  Nothing is written to the car. Same approach as [NDash](https://github.com/MDVibeCode7/NDash).

## Quiet Start (separate app)

`quietstart/` is a second, tiny NEMESIS package (`gen5w.quietstart`) that does one thing: after the head unit starts,
it calls the factory service's `hideConsentScreen()` (the call HMG-API's "dismiss startup notice" uses) — only in Park,
only if you turn it on (off by default), a handful of attempts then it stops. Gen5W Dash itself stays read-only; this is
the only part that sends a command, so it is a separate install with its own switch and log. Untested on a real car:
the "Dismiss now" button reports whether the car accepts the call from a normal app ("REFUSED by the car" if not).

## What the head unit can and cannot tell you (Ioniq-class EV, found by recording on a real car)

Available: speed, pedals, steering, gear, charging state and charger power, and — via the cluster battery packet
(`cluster.*` sources, subscribed automatically when a dashboard uses them) — display SOC, **minimum cell temperature
(whole °C)**, remaining battery energy (~2 Wh units), outside temperature and range. HEV flags
(`com_hkmc_micom_hev.flag.<NAME>`, from `HEVManager$HEVFlag`) add climate power and energy sums.
**Not available:** live motor power, pack voltage/current, per-cell temperatures/voltages, coolant temperatures — the
car's BMS answers those only over OBD-II diagnostics. The *EV (head unit)* dashboard estimates battery power as the
rate of change of the energy counter over 30 s (`"derive"`), which is coarse; a Bluetooth/WiFi ELM327 source would
give real values. Method credit: documented by the HMG-API / EV Routing projects (Open-HMG, xwtk).

## Find your signals, then map them

1. Install, open Gen5W Dash, MENU → Signal explorer, drive around, tick *changing only*, filter by `temp`, `coolant`,
   `kw`, `batt`, … Note the keys, e.g. `hscan.getBatSoc`.
2. MENU → Export dashboards to USB. Edit `gen5w/dashboards/ev.json` on a PC and add mappings:
   ```json
   "signals": {
     "hv_v":  {"source": "hscan.getSomeVoltage", "unit": "V",  "scale": 0.1},
     "hv_a":  {"source": "hscan.getSomeCurrent", "unit": "A",  "scale": 0.1, "offset": -1000},
     "coolant_motor": {"source": "hscan.getSomeTemp", "unit": "°C", "offset": -40}
   }
   ```
   value = raw × scale + offset.
3. Put it back on the stick, MENU → Import dashboards from USB. Bad files are reported with the reason and skipped.

Dashboard schema (see `app/src/main/assets/dashboards/*.json`): `title`, `order`, `signals`, `derived`, `panels`
with `pos: [x, y, w, h]` on a 24-column grid, `type`, `signal` or `series[]`, `min`/`max`, `unit`, `decimals`,
`spark`, `thresholds: [{"value": n, "color": "#rrggbb"}]` (first one is the base colour).

The built-in **Overview** dashboard uses the getters NDash is known to read on Gen5W (speed, accelerator,
brake pressure, steering angle, 12V charge). **EV Power** is a template: it works in demo mode and needs your
mappings on the car.

## Build

Needs JDK 17, Android SDK platform 19 and build-tools (see `scripts/env.sh`); no Gradle.

```sh
./scripts/test.sh      # pure-JVM tests of the core
./scripts/build.sh     # build/gen5w-<version>.apk (debug-signed, key in ~/.config/gen5w)
./scripts/build.sh quietstart   # the startup-notice app
./scripts/package.py   # NEMESIS package zips + build/nemesis-usb/ (a package list for the stick)
```

Install: copy the contents of `build/gen5w.dash-<v>-nemesis-usb/` to a USB stick root and plug it into a
head unit that already runs NEMESIS (it asks to confirm). The APK declares `WRITE_EXTERNAL_STORAGE` only for the
USB import/export.

## Layout

```
app/src/main/java/gen5w/dash/
  Series, Expr, Model, SignalEngine, DemoSource   pure Java core (unit-tested)
  FactoryService, DataRunner                      reflection onto OEM services, polling loop
  PanelView + TimeSeries/Stat/Gauge/BarPanel      rendering
  DashActivity, ExplorerActivity, Storage         screens, USB import/export
```

## Ideas / not done yet

In-app log viewer/replay, in-app dashboard editing, N-mode listener signals (oil/coolant on N cars), swipe between tabs.
