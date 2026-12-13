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
    private static final Set<String> BYTE_ARG_ALLOWED = new LinkedHashSet<>();
    static { BYTE_ARG_ALLOWED.add("getCarSpeed"); }

    static final class Getter {
        final String key, name;
        final Method method;
        final boolean byteArg;
        final boolean array;      // returns byte[]/short[]/int[]/long[]/float[]/double[]: read via readText()
        volatile String status = "not read";
        private boolean disabled;
        private long retryAt;

        Getter(String key, String name, Method method, boolean byteArg) {
            this.key = key; this.name = name; this.method = method; this.byteArg = byteArg;
            this.array = method.getReturnType().isArray();
        }

        /** For array getters: elements as hex (byte[]) or space-separated numbers; null when unavailable. */
        String readText(Object proxy, long now) {
            if (disabled || now < retryAt) return null;
            try {
                Object r = method.invoke(proxy);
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
                Object r = byteArg ? method.invoke(proxy, (byte) 0) : method.invoke(proxy);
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

    final String alias, serviceName, iface;
    final Object proxy;
    final IBinder binder;
    final List<Getter> getters;
    final List<String> inventory;   // every public method of the interface (signature only; for reverse-engineering)
    volatile boolean explore;   // poll every getter (explorer), not just those a dashboard needs

    private FactoryService(String alias, String serviceName, String iface, IBinder binder, Object proxy, List<Getter> getters, List<String> inventory) {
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
        for (String name : names) {
            FactoryService s = open(loader, check, name);
            if (s != null && !s.getters.isEmpty()) out.add(s);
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
                if (!GETTER_NAME.matcher(mn).matches() || !seen.add(mn)) continue;
                Class<?>[] p = m.getParameterTypes();
                boolean byteArg = p.length == 1 && p[0] == byte.class && BYTE_ARG_ALLOWED.contains(mn);
                if (p.length != 0 && !byteArg) continue;
                Class<?> r = m.getReturnType();
                boolean numeric = r.isPrimitive() ? r != void.class : (Number.class.isAssignableFrom(r) || r == Boolean.class);
                boolean numArray = r.isArray() && r.getComponentType().isPrimitive() && r.getComponentType() != boolean.class
                        && r.getComponentType() != char.class && p.length == 0;
                if (!numeric && !numArray) continue;
                getters.add(new Getter(alias + "." + mn, mn, m, byteArg));
            }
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
            return new FactoryService(alias, name, desc, binder, proxy, getters, inv);
        } catch (ReflectiveOperationException | LinkageError | android.os.RemoteException | RuntimeException e) {
            return null;
        }
    }
}
