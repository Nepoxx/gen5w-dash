package cherrise.dash;

import android.content.Context;
import android.os.IBinder;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One OEM binder service on the head unit, reached by reflection (the interface classes are supplied by
 * the firmware, not bundled). Only side-effect-free looking getters are ever called: names must look like
 * {@code getXxx}/{@code isXxx}, take no arguments (except the known {@code getCarSpeed(byte)}), and return a
 * number or boolean. Nothing is ever set or sent to the car.
 */
final class FactoryService {
    static final String[][] KNOWN = {
        {"tm_hscan_service", "hscan"},
        {"com.hkmc.micom.system", "system"},
    };
    private static final Pattern GETTER_NAME = Pattern.compile("^([a-z]+_)?(get|is)[A-Z0-9_].*");
    /** Read-only looking EV/energy getters whose names do not start with get/is. */
    private static final Set<String> EXTRA_NAMES = new LinkedHashSet<>(java.util.Arrays.asList(
        "driveLineEleConsum", "electricConsum", "airConEleConsum", "heaterEleConsum",
        "remainBatteryPercentage", "realTimeAbleDriveDistance"));
    /** One-argument getters we are willing to call, and the argument values to try. */
    private static final java.util.Map<String, Object[]> ARG_GETTERS = new java.util.LinkedHashMap<>();
    static {
        ARG_GETTERS.put("getCarSpeed", new Object[]{(byte) 0});
        ARG_GETTERS.put("ableDriveDistance", new Object[]{(byte) 0});
        ARG_GETTERS.put("getCurrentFuelEconomy", new Object[]{(byte) 0});
        ARG_GETTERS.put("getHEVInfo", new Object[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9});
    }
    private static final Pattern LISTENER_METHOD = Pattern.compile("^(add\\w*Listener|register\\w*Listener|regStatusListener)$");

    static final class Getter {
        final String key, name;
        final Method method;
        final Object arg;         // null, Byte 0, or Integer index for allowlisted getters that take one argument
        final boolean array;      // returns byte[]/short[]/int[]/long[]/float[]/double[]: read via readText()
        volatile String status = "not read";
        private boolean disabled;
        private long retryAt;

        Getter(String key, String name, Method method, Object arg) {
            this.key = key; this.name = name; this.method = method; this.arg = arg;
            this.array = method.getReturnType().isArray();
        }

        /** For array getters: elements as hex (byte[]) or space-separated numbers; null when unavailable. */
        String readText(Object proxy, long now) {
            if (disabled || now < retryAt) return null;
            try {
                Object r = arg != null ? method.invoke(proxy, arg) : method.invoke(proxy);
                if (r == null) { status = "null"; return null; }
                StringBuilder sb = new StringBuilder();
                int n = java.lang.reflect.Array.getLength(r);
                boolean bytes = r instanceof byte[];
                for (int i = 0; i < n; i++) {
                    Object e = java.lang.reflect.Array.get(r, i);
                    if (bytes) sb.append(String.format("%02x", ((Byte) e) & 0xff));
                    else { if (i > 0) sb.append(' '); sb.append(e); }
                }
                status = "ok (" + n + (bytes ? " bytes)" : " values)");
                return sb.toString();
            } catch (java.lang.reflect.InvocationTargetException e) {
                Throwable c = e.getCause();
                if (c instanceof SecurityException) { disabled = true; status = "access denied"; return null; }
                retryAt = now + 1000; status = (c == null ? "error" : c.getClass().getSimpleName()) + " (retrying)"; return null;
            } catch (IllegalAccessException | RuntimeException | LinkageError e) {
                disabled = true; status = "error " + e.getClass().getSimpleName(); return null;
            }
        }

        /** Returns NaN when there is no value (see {@link #status}). */
        double read(Object proxy, long now) {
            if (disabled || now < retryAt) return Double.NaN;
            try {
                Object r = arg != null ? method.invoke(proxy, arg) : method.invoke(proxy);
                double v = r instanceof Number ? ((Number) r).doubleValue()
                        : r instanceof Boolean ? (((Boolean) r) ? 1 : 0) : Double.NaN;
                status = Double.isNaN(v) || Double.isInfinite(v) ? "no value" : "ok";
                return status.equals("ok") ? v : Double.NaN;
            } catch (InvocationTargetException e) {
                Throwable c = e.getCause();
                if (c instanceof SecurityException) return stop("access denied");
                if (c instanceof LinkageError) return stop("not exposed");
                return retry(now, c == null ? "error" : c.getClass().getSimpleName());
            } catch (IllegalAccessException | SecurityException e) {
                return stop("access denied");
            } catch (LinkageError e) {
                return stop("not exposed");
            } catch (RuntimeException e) {
                return retry(now, e.getClass().getSimpleName());
            }
        }

        private double stop(String why) { disabled = true; status = why; return Double.NaN; }
        private double retry(long now, String why) { retryAt = now + 1000; status = why + " (retrying)"; return Double.NaN; }
    }

    /** Constants of OEM helper classes (e.g. HEVFlag names → ids), filled by discover(); written to the recording metadata. */
    static volatile List<String> constantsReport = new ArrayList<>();

    final String alias, serviceName, iface;
    final Object proxy;
    final IBinder binder;
    final List<Getter> getters;
    final Class<?> api;
    final List<String> listenerInventory;   // methods of the callback interfaces this service accepts
    final List<String> inventory;   // every public method of the interface (signature only; for reverse-engineering)
    volatile boolean explore;   // poll every getter (explorer), not just those a dashboard needs

    private FactoryService(String alias, String serviceName, String iface, IBinder binder, Object proxy, List<Getter> getters, List<String> inventory, Class<?> api, List<String> listenerInventory) {
        this.api = api;
        this.listenerInventory = listenerInventory;
        this.inventory = inventory;
        this.alias = alias; this.serviceName = serviceName; this.iface = iface;
        this.binder = binder; this.proxy = proxy; this.getters = getters;
    }

    /** Finds the known services plus any other non-Android service whose interface class is loadable. */
    static List<FactoryService> discover(Context context) {
        List<FactoryService> out = new ArrayList<>();
        ClassLoader loader = context.getClassLoader();
        Method check, list;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            check = sm.getMethod("checkService", String.class);
            list = sm.getMethod("listServices");
        } catch (ReflectiveOperationException | LinkageError e) {
            return out;
        }
        Set<String> names = new LinkedHashSet<>();
        for (String[] k : KNOWN) names.add(k[0]);
        try {
            String[] all = (String[]) list.invoke(null);
            if (all != null) {
                List<String> sorted = new ArrayList<>();
                Collections.addAll(sorted, all);
                Collections.sort(sorted);
                names.addAll(sorted);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) { }
        constantsReport = dumpConstants(loader);
        for (String name : names) {
            FactoryService s = open(loader, check, name);
            if (s != null && !s.getters.isEmpty()) out.add(s);
        }
        return out;
    }

    /** Public static primitive/String constants of classes that name the OEM data ids, plus the TM_HSCANAdapter method list. */
    private static List<String> dumpConstants(ClassLoader loader) {
        List<String> out = new ArrayList<>();
        List<Class<?>> classes = new ArrayList<>();
        String[] names = {"com.hkmc.Service", "com.hkmc.hev.HEVManager", "com.hkmc.telematics.hscan.tm_interface.TM_HSCANAdapter"};
        for (String n : names) {
            try {
                Class<?> c = Class.forName(n, false, loader);
                classes.add(c);
                for (Class<?> d : c.getDeclaredClasses()) classes.add(d);
            } catch (ReflectiveOperationException | LinkageError e) {
                out.add("# " + n + ": " + e.getClass().getSimpleName());
            }
        }
        for (Class<?> c : classes) {
            out.add("[" + c.getName() + "]");
            java.lang.reflect.Field[] fields = c.getFields();
            for (java.lang.reflect.Field f : fields) {
                int mod = f.getModifiers();
                if (!java.lang.reflect.Modifier.isStatic(mod) || !(f.getType().isPrimitive() || f.getType() == String.class)) continue;
                try { out.add("  " + f.getName() + " = " + f.get(null)); } catch (ReflectiveOperationException | RuntimeException ignored) { }
            }
            if (c.getName().endsWith("TM_HSCANAdapter")) {
                List<String> ms = new ArrayList<>();
                for (Method m : c.getMethods()) {
                    StringBuilder sb = new StringBuilder("  # ").append(m.getReturnType().getSimpleName()).append(' ').append(m.getName()).append('(');
                    Class<?>[] ps = m.getParameterTypes();
                    for (int i = 0; i < ps.length; i++) sb.append(i > 0 ? ", " : "").append(ps[i].getSimpleName());
                    ms.add(sb.append(')').toString());
                }
                Collections.sort(ms);
                out.addAll(ms);
            }
        }
        return out;
    }

    private static String aliasFor(String name) {
        for (String[] k : KNOWN) if (k[0].equals(name)) return k[1];
        return name.replaceAll("[^A-Za-z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    private static FactoryService open(ClassLoader loader, Method check, String name) {
        try {
            IBinder binder = (IBinder) check.invoke(null, name);
            if (binder == null) return null;
            String desc = binder.getInterfaceDescriptor();
            if (desc == null || desc.isEmpty() || desc.startsWith("android.") || desc.startsWith("com.android.")
                    || desc.startsWith("com.google.") || desc.startsWith("libcore.")) return null;
            Class<?> api = Class.forName(desc, false, loader);
            Class<?> stub = Class.forName(desc + "$Stub", false, loader);
            Object proxy = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
            if (!api.isInstance(proxy)) return null;
            String alias = aliasFor(name);
            List<Getter> getters = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            for (Method m : api.getMethods()) {
                String mn = m.getName();
                Class<?>[] p = m.getParameterTypes();
                Class<?> r = m.getReturnType();
                boolean numeric = r.isPrimitive() ? r != void.class : (Number.class.isAssignableFrom(r) || r == Boolean.class);
                boolean numArray = r.isArray() && r.getComponentType().isPrimitive() && r.getComponentType() != boolean.class
                        && r.getComponentType() != char.class;
                if (!numeric && !numArray) continue;
                if (p.length == 0 && (GETTER_NAME.matcher(mn).matches() || EXTRA_NAMES.contains(mn))) {
                    if (seen.add(mn)) getters.add(new Getter(alias + "." + mn, mn, m, null));
                } else if (p.length == 1 && ARG_GETTERS.containsKey(mn) && seen.add(mn)) {
                    for (Object a : ARG_GETTERS.get(mn)) {
                        boolean ok = (a instanceof Byte && p[0] == byte.class) || (a instanceof Integer && p[0] == int.class);
                        if (!ok) continue;
                        // byte-arg getters keep the plain key (getCarSpeed); indexed ones get [n]
                        getters.add(new Getter(alias + "." + mn + (a instanceof Integer ? "[" + a + "]" : ""), mn, m, a));
                    }
                }
            }
            // HEV service: getHEVStatus(int flag) with flag ids named by HEVManager$HEVFlag (a keyed table of EV values)
            try {
                Method status = null;
                for (Method m : api.getMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (m.getName().equals("getHEVStatus") && p.length == 1 && p[0] == int.class) status = m;
                }
                if (status != null) {
                    Class<?> flags = Class.forName("com.hkmc.hev.HEVManager$HEVFlag", false, loader);
                    for (java.lang.reflect.Field f : flags.getFields()) {
                        if (!java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) continue;
                        getters.add(new Getter(alias + ".flag." + f.getName(), "getHEVStatus(" + f.getName() + ")", status, f.getInt(null)));
                    }
                }
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) { }
            Collections.sort(getters, new Comparator<Getter>() {
                @Override public int compare(Getter a, Getter b) { return a.name.compareToIgnoreCase(b.name); }
            });
            List<String> inv = new ArrayList<>();
            for (Method m : api.getMethods()) {
                StringBuilder sb = new StringBuilder(m.getReturnType().getSimpleName()).append(' ').append(m.getName()).append('(');
                Class<?>[] ps = m.getParameterTypes();
                for (int i = 0; i < ps.length; i++) sb.append(i > 0 ? ", " : "").append(ps[i].getName());
                inv.add(sb.append(')').toString());
            }
            Collections.sort(inv);
            List<String> li = new ArrayList<>();
            Set<String> seenIfaces = new LinkedHashSet<>();
            for (Method m : api.getMethods()) {
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length == 0 || !ps[0].isInterface() || !LISTENER_METHOD.matcher(m.getName()).matches()) continue;
                if (!seenIfaces.add(ps[0].getName())) continue;
                li.add(ps[0].getName());
                for (Method lm : ps[0].getMethods()) {
                    StringBuilder sb = new StringBuilder("    ").append(lm.getReturnType().getSimpleName()).append(' ').append(lm.getName()).append('(');
                    Class<?>[] lp = lm.getParameterTypes();
                    for (int i = 0; i < lp.length; i++) sb.append(i > 0 ? ", " : "").append(lp[i].getSimpleName());
                    li.add(sb.append(')').toString());
                }
            }
            return new FactoryService(alias, name, desc, binder, proxy, getters, inv, api, li);
        } catch (ReflectiveOperationException | LinkageError | android.os.RemoteException | RuntimeException e) {
            return null;
        }
    }
}
