package cherrise.quietstart;

import android.content.Context;
import android.os.IBinder;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * The one thing this app does: ask the head unit's factory service to hide the startup notice
 * (IMicomFactoryService.hideConsentScreen(), the same call HMG-API's "dismiss startup notice" uses),
 * and only while the car is in Park. Everything is reached by reflection; the firmware supplies the classes.
 */
final class Notice {
    private Notice() {}

    static final String FACTORY = "com.hkmc.factory";
    static final String SYSTEM = "com.hkmc.micom.system";

    /** Result of one attempt, for the log. {@code done} is true only when the call was accepted. */
    static final class Result {
        final boolean done;
        final String text;
        Result(boolean done, String text) { this.done = done; this.text = text; }
    }

    private static Object service(Context c, String name) throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder binder = (IBinder) sm.getMethod("checkService", String.class).invoke(null, name);
        if (binder == null) return null;
        String desc = binder.getInterfaceDescriptor();
        if (desc == null || desc.isEmpty()) return null;
        ClassLoader loader = c.getClassLoader();
        Class<?> stub = Class.forName(desc + "$Stub", false, loader);
        return stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    /** 1 = in Park, 0 = not in Park, -1 = unknown (service missing or unreadable). */
    static int inPark(Context c) {
        try {
            Object sys = service(c, SYSTEM);
            if (sys == null) return -1;
            Object r = sys.getClass().getMethod("getGearPStatus").invoke(sys);
            if (r instanceof Boolean) return ((Boolean) r) ? 1 : 0;
            if (r instanceof Number) return ((Number) r).intValue() == 1 ? 1 : 0;
        } catch (Exception ignored) { }
        return -1;
    }

    /** Hide the notice once. Refuses unless the car reports Park. */
    static Result dismiss(Context c) {
        int park = inPark(c);
        if (park == 0) return new Result(false, "skipped: not in Park");
        if (park < 0) return new Result(false, "skipped: could not read the gear (not a Gen5W head unit?)");
        try {
            Object factory = service(c, FACTORY);
            if (factory == null) return new Result(false, "factory service not found");
            Method hide = factory.getClass().getMethod("hideConsentScreen");
            hide.invoke(factory);
            return new Result(true, "hideConsentScreen() accepted");
        } catch (InvocationTargetException e) {
            Throwable t = e.getCause() != null ? e.getCause() : e;
            if (t instanceof SecurityException) return new Result(false, "REFUSED by the car: " + t.getMessage());
            return new Result(false, "failed: " + t.getClass().getSimpleName() + " " + t.getMessage());
        } catch (NoSuchMethodException e) {
            return new Result(false, "this firmware has no hideConsentScreen()");
        } catch (Exception | LinkageError e) {
            return new Result(false, "failed: " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }
}
