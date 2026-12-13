package cherrise.dash;

import android.content.Context;
import android.content.res.AssetManager;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Dashboard files: built-ins in assets, user copies in app storage, import/export via USB. */
final class Storage {
    private Storage() {}

    static final Charset UTF8 = Charset.forName("UTF-8");
    static final String USB_DIR = "cherrise";

    static final class Loaded {
        final List<Model.Dashboard> dashboards = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
    }

    static File userDir(Context c) {
        File d = new File(c.getFilesDir(), "dashboards");
        d.mkdirs();
        return d;
    }

    static String readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), UTF8);
        } finally {
            in.close();
        }
    }

    static void writeAll(File f, String text) throws IOException {
        File parent = f.getParentFile();
        if (parent != null) parent.mkdirs();
        FileOutputStream out = new FileOutputStream(f);
        try { out.write(text.getBytes(UTF8)); } finally { out.close(); }
    }

    /** Built-in dashboards, id → raw JSON. */
    static Map<String, String> builtIns(Context c) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            AssetManager am = c.getAssets();
            String[] names = am.list("dashboards");
            Arrays.sort(names);
            for (String n : names) if (n.endsWith(".json")) out.put(n.substring(0, n.length() - 5), readAll(am.open("dashboards/" + n)));
        } catch (IOException ignored) { }
        return out;
    }

    /** User files replace built-ins that have the same id. */
    static Loaded load(Context c) {
        Loaded result = new Loaded();
        Map<String, String> sources = builtIns(c);
        File[] user = userDir(c).listFiles();
        if (user != null) {
            for (File f : user) {
                if (!f.getName().endsWith(".json")) continue;
                try { sources.put(f.getName().substring(0, f.getName().length() - 5), readAll(new FileInputStream(f))); }
                catch (IOException e) { result.errors.add(f.getName() + ": " + e.getMessage()); }
            }
        }
        for (Map.Entry<String, String> e : sources.entrySet()) {
            try { result.dashboards.add(Model.parse(e.getKey(), e.getValue())); }
            catch (JSONException | IllegalArgumentException ex) { result.errors.add(e.getKey() + ".json: " + ex.getMessage()); }
        }
        Collections.sort(result.dashboards, new Comparator<Model.Dashboard>() {
            @Override public int compare(Model.Dashboard a, Model.Dashboard b) {
                return a.order != b.order ? Integer.compare(a.order, b.order) : a.id.compareTo(b.id);
            }
        });
        return result;
    }

    /** Candidate removable-storage roots, e.g. /storage/usb0. */
    static List<File> usbRoots() {
        List<File> out = new ArrayList<>();
        for (String base : new String[]{"/storage", "/mnt/media_rw", "/mnt"}) {
            File[] kids = new File(base).listFiles();
            if (kids == null) continue;
            Arrays.sort(kids);
            for (File k : kids) {
                String n = k.getName().toLowerCase();
                if (!k.isDirectory() || n.equals("emulated") || n.equals("self") || n.equals("legacy") || n.equals("sdcard0") || n.equals("sdcard")
                        || n.equals("secure") || n.equals("asec") || n.equals("obb")) continue;
                if (!n.startsWith("usb") && !n.startsWith("sd") && !n.startsWith("ext")) continue;
                out.add(k);
            }
        }
        return out;
    }

    /**
     * Folders on removable sticks. KitKat usually denies apps writes to a stick's root, but allows the
     * app-specific folder, so both are candidates (root first).
     */
    static List<File> usbDirs(Context c) {
        List<File> out = new ArrayList<>();
        for (File r : usbRoots()) {
            out.add(new File(r, USB_DIR));
            out.add(new File(r, "Android/data/" + c.getPackageName() + "/files/" + USB_DIR));
        }
        return out;
    }

    /** Really tries to create a file: File.canWrite() lies on some FAT mounts. */
    static boolean writable(File dir) {
        try {
            dir.mkdirs();
            if (!dir.isDirectory()) return false;
            File t = new File(dir, ".cherrise-write-test");
            FileOutputStream o = new FileOutputStream(t);
            o.close();
            return t.delete();
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    /** Places to look for / write files: USB sticks first, then the app's external files dir (adb-pushable). */
    static List<File> exchangeDirs(Context c) {
        List<File> out = new ArrayList<>();
        out.addAll(usbDirs(c));
        File ext = c.getExternalFilesDir(null);
        if (ext != null) out.add(new File(ext, USB_DIR));
        return out;
    }

    static String importFromUsb(Context c) {
        List<String> report = new ArrayList<>();
        int imported = 0;
        for (File dir : exchangeDirs(c)) {
            File[] files = new File(dir, "dashboards").listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (!f.getName().endsWith(".json")) continue;
                try {
                    String text = readAll(new FileInputStream(f));
                    Model.parse(f.getName(), text); // validate before accepting
                    writeAll(new File(userDir(c), f.getName()), text);
                    imported++;
                    report.add("✓ " + f.getPath());
                } catch (IOException | JSONException | IllegalArgumentException e) {
                    report.add("✗ " + f.getPath() + ": " + e.getMessage());
                }
            }
        }
        if (report.isEmpty()) return "No dashboards found. Put .json files in <usb>/" + USB_DIR + "/dashboards/";
        return imported + " imported\n" + join(report);
    }

    /** Writes built-ins (that are not already on the stick) so they can be edited on a PC. */
    static String exportToUsb(Context c) {
        File dir = writableExchangeDir(c);
        if (dir == null) return "No writable USB drive or app storage found.";
        List<String> report = new ArrayList<>();
        Map<String, String> all = builtIns(c);
        File[] user = userDir(c).listFiles();
        if (user != null) for (File f : user) {
            try { all.put(f.getName().replace(".json", ""), readAll(new FileInputStream(f))); } catch (IOException ignored) { }
        }
        for (Map.Entry<String, String> e : all.entrySet()) {
            File out = new File(new File(dir, "dashboards"), e.getKey() + ".json");
            if (out.exists()) { report.add("kept existing " + out.getName()); continue; }
            try { writeAll(out, e.getValue()); report.add("wrote " + out.getName()); }
            catch (IOException ex) { report.add("✗ " + out.getName() + ": " + ex.getMessage()); }
        }
        return dir.getPath() + "/dashboards\n" + join(report);
    }

    static File writableExchangeDir(Context c) {
        for (File d : exchangeDirs(c)) if (writable(d)) return d;
        return null;
    }

    /** Writes a text file next to the exported dashboards; returns a user-facing message. */
    static String writeSnapshot(Context c, String name, String content) {
        File dir = writableExchangeDir(c);
        if (dir == null) return "No writable USB drive or app storage found.";
        try {
            File f = new File(dir, name);
            writeAll(f, content);
            return "Saved " + f.getPath();
        } catch (IOException e) {
            return "Save failed: " + e.getMessage();
        }
    }

    /** Recordings live in the app's external files dir (no permission, adb-pullable); falls back to internal storage. */
    static File logDir(Context c) {
        File ext = c.getExternalFilesDir(null);
        if (ext != null) {
            File d = new File(new File(ext, USB_DIR), "logs");
            if (writable(d)) return d;   // the path can exist yet be read-only
        }
        File d = new File(c.getFilesDir(), "logs");
        d.mkdirs();
        return d;
    }

    static String describeLogs(Context c) {
        File[] files = logDir(c).listFiles();
        StringBuilder sb = new StringBuilder(logDir(c).getPath()).append("\n\n");
        long total = 0;
        if (files != null) {
            Arrays.sort(files);
            for (File f : files) { sb.append(f.getName()).append("  ").append(f.length() / 1024).append(" KB\n"); total += f.length(); }
        }
        return files == null || files.length == 0 ? sb + "(no recordings yet)" : sb.toString().trim() + "\n\nTotal " + total / 1024 + " KB";
    }

    /** Copies all recordings to the first writable USB stick. */
    static String exportLogs(Context c) {
        File[] files = logDir(c).listFiles();
        if (files == null || files.length == 0) return "No recordings to export.";
        StringBuilder tried = new StringBuilder();
        for (File base : usbDirs(c)) {
            File dest = new File(base, "logs");
            if (!writable(dest)) { tried.append("\n  ✗ ").append(dest.getPath()); continue; }
            int n = 0;
            String err = "";
            for (File f : files) {
                File to = new File(dest, f.getName());
                if (to.exists() && to.length() == f.length()) continue;
                try { writeAll(to, readAll(new FileInputStream(f))); n++; } catch (IOException e) { err += "\n✗ " + f.getName() + ": " + e.getMessage(); }
            }
            return n + " file(s) copied to " + dest.getPath() + err;
        }
        return (tried.length() == 0 ? "No USB drive detected under /storage or /mnt." : "Could not write to the USB drive. Tried:" + tried)
                + "\n\nRecordings stay in:\n" + logDir(c).getPath();
    }

    static String resetUser(Context c) {
        int n = 0;
        File[] user = userDir(c).listFiles();
        if (user != null) for (File f : user) if (f.delete()) n++;
        return n + " custom dashboard file(s) removed";
    }

    private static String join(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        return sb.toString().trim();
    }
}
