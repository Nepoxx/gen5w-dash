package cherrise.dash;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;

/** Append-only CSV of raw callback events: t_ms,source,code,length,hex. Thread-safe (callbacks arrive on binder threads). */
public final class EventLog {
    public static final long MAX_BYTES = 100L * 1024 * 1024;
    private BufferedWriter out;
    private long bytes;
    private long events;

    public synchronized void start(File file) throws IOException {
        out = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), "UTF-8"));
        String h = "t_ms,wall_ms,source,code,length,hex\n";
        out.write(h);
        bytes = h.length();
        events = 0;
    }

    public synchronized void add(long tMs, long wallMs, String source, int code, byte[] data) {
        if (out == null || bytes > MAX_BYTES) return;
        StringBuilder sb = new StringBuilder(64 + data.length * 2);
        sb.append(tMs).append(',').append(wallMs).append(',').append(source).append(',').append(code).append(',').append(data.length).append(',');
        for (byte b : data) { sb.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16)); }
        sb.append('\n');
        try {
            out.write(sb.toString());
            out.flush();
            bytes += sb.length();
            events++;
        } catch (IOException e) {
            stop();
        }
    }

    public synchronized long events() { return events; }
    public synchronized boolean isOpen() { return out != null; }

    public synchronized void stop() {
        if (out == null) return;
        try { out.close(); } catch (IOException ignored) { }
        out = null;
    }
}
