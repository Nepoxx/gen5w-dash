package cherrise.dash;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wide-format CSV recorder: one row per sample tick, one column per signal, blank = no value.
 * Columns are fixed at start. Single-threaded use (the data loop); {@link #isActive()} is safe from any thread.
 */
public final class Recorder {
    public static final long MAX_BYTES = 150L * 1024 * 1024;

    private BufferedWriter out;
    private String[] columns;
    private double[] values;
    private String[] texts;
    private final Map<String, Integer> index = new HashMap<>();
    private volatile boolean active;
    private volatile long bytes;
    private volatile long rows;
    private volatile long startedAt;
    private volatile String path = "";
    private volatile String error = "";
    private File csv;

    public boolean isActive() { return active; }
    public long bytes() { return bytes; }
    public long rows() { return rows; }
    public long startedAt() { return startedAt; }
    public String path() { return path; }
    public String error() { return error; }

    /** Starts {@code dir/name.csv}. Throws if already active or the file cannot be created. */
    public void start(File dir, String name, List<String> cols, long nowMs) throws IOException {
        if (active) throw new IllegalStateException("already recording");
        dir.mkdirs();
        csv = new File(dir, name + ".csv");
        out = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(csv), "UTF-8"), 1 << 16);
        columns = cols.toArray(new String[0]);
        values = new double[columns.length];
        texts = new String[columns.length];
        index.clear();
        StringBuilder h = new StringBuilder("t_ms,wall_ms");
        for (int i = 0; i < columns.length; i++) {
            index.put(columns[i], i);
            h.append(',').append(quote(columns[i]));
        }
        h.append('\n');
        out.write(h.toString());
        bytes = h.length();
        rows = 0;
        error = "";
        path = csv.getPath();
        startedAt = nowMs;
        java.util.Arrays.fill(values, Double.NaN);
        active = true;
    }

    public String[] columns() { return columns == null ? new String[0] : columns.clone(); }

    /** Latest value for a column; ignored if the column is unknown. */
    public void set(String column, double v) {
        Integer i = index.get(column);
        if (i != null) values[i] = v;
    }

    /** Text/hex cell (e.g. a byte-array getter). */
    public void setText(String column, String text) {
        Integer i = index.get(column);
        if (i != null) texts[i] = text;
    }

    /** Writes one row from the current values, then clears them so stale readings show as blanks. */
    public void row(long tMs, long wallMs) {
        if (!active) return;
        StringBuilder sb = new StringBuilder(columns.length * 7 + 32);
        sb.append(tMs).append(',').append(wallMs);
        for (int i = 0; i < values.length; i++) {
            sb.append(',');
            double v = values[i];
            if (texts[i] != null) { sb.append(texts[i]); texts[i] = null; }
            else if (!Double.isNaN(v)) {
                if (v == Math.rint(v) && Math.abs(v) < 1e12) sb.append((long) v);
                else sb.append(String.format(Locale.US, "%.6g", v));
            }
            values[i] = Double.NaN;
        }
        sb.append('\n');
        try {
            out.write(sb.toString());
            out.flush();
            bytes += sb.length();
            rows++;
            if (bytes > MAX_BYTES) { error = "size limit reached"; stop(); }
        } catch (IOException e) {
            error = "write failed: " + e.getMessage();
            stop();
        }
    }

    public void stop() {
        if (!active) return;
        active = false;
        try { out.close(); } catch (IOException ignored) { }
        out = null;
    }

    private static String quote(String s) {
        return s.indexOf(',') >= 0 || s.indexOf('"') >= 0 ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
