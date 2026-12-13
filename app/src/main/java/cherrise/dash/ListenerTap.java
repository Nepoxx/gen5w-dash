package cherrise.dash;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Passive tap on the OEM services' callback interfaces. For each add/register…Listener method on a few
 * vehicle-data services we register a generic receiver; when the service calls back, we store the raw
 * Parcel bytes and the transaction code, without needing to know the callback signatures. Used only while
 * recording; unregistered afterwards. Observes the same callbacks any app could subscribe to.
 */
final class ListenerTap {
    static final Set<String> SERVICES = new HashSet<>(Arrays.asList(
        "hscan", "system", "com_hkmc_micom_hev", "com_hkmc_micom_tmu", "com_hkmc_micom_cluster", "com_hkmc_micom_bcm"));

    /** Telematics/diagnostic hooks we deliberately leave alone: we only want vehicle-data callbacks. */
    private static final Set<String> EXCLUDED = new HashSet<>(Arrays.asList(
        "addLogConfListener", "addServiceListener", "addRSSListener", "addAdvancedACNListener",
        "addMILStatusListener", "registerIMSListener"));

    private static final class Reg {
        FactoryService service;
        Method add, remove;
        Object listener;
        String label;
    }

    /** Receives the cluster's decoded battery packet (8 ints, see DATA-SOURCES: [1] min pack temp °C ...). */
    interface BatterySink { void batteryInfo(long tMs, int[] v); }

    private final List<Reg> regs = new ArrayList<>();
    private final EventLog log;
    private final BatterySink sink;
    final List<String> report = new ArrayList<>();

    ListenerTap(EventLog log, BatterySink sink) { this.log = log; this.sink = sink; }

    void registerAll(List<FactoryService> services, ClassLoader loader) {
        register(services, loader, SERVICES, null);
    }

    /** Registers only {@code method} on the services whose alias is in {@code aliases} (method null = all allowed ones). */
    void register(List<FactoryService> services, ClassLoader loader, Set<String> aliases, String only) {
        for (FactoryService s : services) {
            if (!aliases.contains(s.alias)) continue;
            for (Method m : s.api.getMethods()) {
                String n = m.getName();
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 0 || !p[0].isInterface() || n.contains("Test") || EXCLUDED.contains(n)) continue;
                if (only != null && !n.equals(only)) continue;
                if (!(n.startsWith("add") && n.endsWith("Listener")) && !(n.startsWith("register") && n.endsWith("Listener")) && !n.equals("regStatusListener")) continue;
                boolean extrasOk = true;
                for (int i = 1; i < p.length; i++) if (p[i] != String.class && p[i] != IBinder.class) extrasOk = false;
                if (!extrasOk) { report.add("skip " + s.alias + "." + n + " (unsupported parameters)"); continue; }
                Reg r = new Reg();
                r.service = s;
                r.add = m;
                r.label = s.alias + "." + n;
                r.remove = findRemove(s.api, n, p[0]);
                try {
                    r.listener = newListener(loader, p[0], r.label);
                    m.invoke(s.proxy, args(p, r.listener));
                    regs.add(r);
                    report.add("registered " + r.label + (r.remove == null ? " (no unregister method found)" : ""));
                } catch (Throwable t) {
                    Throwable c = t.getCause() != null ? t.getCause() : t;
                    report.add("FAILED " + r.label + ": " + c.getClass().getSimpleName() + " " + c.getMessage());
                }
            }
        }
    }

    void unregisterAll() {
        for (Reg r : regs) {
            if (r.remove == null) continue;
            try { r.remove.invoke(r.service.proxy, args(r.remove.getParameterTypes(), r.listener)); }
            catch (Throwable ignored) { }
        }
        regs.clear();
    }

    int count() { return regs.size(); }

    private static Object[] args(Class<?>[] p, Object listener) {
        Object[] a = new Object[p.length];
        a[0] = listener;
        for (int i = 1; i < p.length; i++) a[i] = p[i] == String.class ? "cherrise" : new Binder();
        return a;
    }

    private static Method findRemove(Class<?> api, String addName, Class<?> iface) {
        String[] candidates = addName.equals("regStatusListener") ? new String[]{"unRegListener"}
                : new String[]{addName.replaceFirst("^add", "remove"), addName.replaceFirst("^register", "unregister")};
        for (Method m : api.getMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 0 || p[0] != iface) continue;
            for (String c : candidates) if (m.getName().equals(c)) return m;
        }
        return null;
    }

    /** A Proxy of the listener interface whose asBinder() is a Binder that records every incoming transaction. */
    private Object newListener(ClassLoader loader, final Class<?> iface, final String source) {
        int bc = -1;
        if (iface.getName().equals("com.hkmc.cluster.INavigationClusterListener")) {
            // AIDL stubs declare their transaction ids package-private, so getField() would not find them
            try {
                java.lang.reflect.Field f = loader.loadClass(iface.getName() + "$Stub").getDeclaredField("TRANSACTION_onHandleBatteryInfoResp");
                f.setAccessible(true);
                bc = f.getInt(null);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) { }
        }
        final int batteryCode = bc;
        final IBinder tap = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code >= IBinder.FIRST_CALL_TRANSACTION && code <= 0xFFFFFF) {
                    // if the id could not be resolved, accept any cluster callback that is exactly 8 ints with a plausible temperature
                    if (sink != null && (code == batteryCode || batteryCode < 0 && iface.getName().endsWith("INavigationClusterListener"))) {
                        try {
                            data.setDataPosition(0);
                            data.enforceInterface(iface.getName());
                            int[] v = data.createIntArray();
                            if (v != null && v.length == 8 && (code == batteryCode || v[1] >= -40 && v[1] <= 60)) sink.batteryInfo(SystemClock.elapsedRealtime(), v);
                        } catch (RuntimeException ignored) { }
                    }
                    try { log.add(SystemClock.elapsedRealtime(), System.currentTimeMillis(), source, code, data.marshall()); }
                    catch (RuntimeException ignored) { }
                    return true;
                }
                return false;
            }
        };
        return Proxy.newProxyInstance(loader, new Class<?>[]{iface}, new InvocationHandler() {
            @Override public Object invoke(Object proxy, Method method, Object[] a) {
                String n = method.getName();
                if (n.equals("asBinder")) return tap;
                if (n.equals("hashCode")) return System.identityHashCode(proxy);
                if (n.equals("equals")) return proxy == a[0];
                if (n.equals("toString")) return "cherrise-tap:" + source;
                Class<?> r = method.getReturnType();
                if (r == boolean.class) return false;
                if (r.isPrimitive() && r != void.class) return r == long.class ? (Object) 0L : r == float.class ? (Object) 0f : r == double.class ? (Object) 0d
                        : r == byte.class ? (Object) (byte) 0 : r == short.class ? (Object) (short) 0 : r == char.class ? (Object) (char) 0 : (Object) 0;
                return null;
            }
        });
    }
}
