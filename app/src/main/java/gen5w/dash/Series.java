package gen5w.dash;

/** Fixed-capacity ring buffer of (time, value) samples for one signal. Thread-safe. */
public final class Series {
    private final long[] times;
    private final float[] values;
    private int head;   // next write index
    private int size;

    public Series(int capacity) {
        times = new long[capacity];
        values = new float[capacity];
    }

    public synchronized void add(long t, double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return;
        if (size > 0) {
            int last = (head - 1 + times.length) % times.length;
            if (t < times[last]) return; // monotonic time only
        }
        times[head] = t;
        values[head] = (float) v;
        head = (head + 1) % times.length;
        if (size < times.length) size++;
    }

    public synchronized int size() { return size; }

    public synchronized long lastTime() {
        return size == 0 ? Long.MIN_VALUE : times[(head - 1 + times.length) % times.length];
    }

    public synchronized double last() {
        return size == 0 ? Double.NaN : values[(head - 1 + times.length) % times.length];
    }

    private int index(int i) { return (head - size + i + times.length * 2) % times.length; }

    /** Min/max/mean/last over [from, to]. Returns false if the window has no samples. */
    public synchronized boolean stats(long from, long to, double[] out) {
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, sum = 0, last = Double.NaN;
        int n = 0;
        for (int i = 0; i < size; i++) {
            int k = index(i);
            long t = times[k];
            if (t < from) continue;
            if (t > to) break;
            double v = values[k];
            if (v < min) min = v;
            if (v > max) max = v;
            sum += v;
            last = v;
            n++;
        }
        if (n == 0) return false;
        out[0] = min; out[1] = max; out[2] = sum / n; out[3] = last;
        return true;
    }

    /**
     * Copies the window [from, to] into {@code t}/{@code v}, reducing to at most {@code t.length}
     * points by keeping each bucket's min and max (in time order) so spikes survive.
     * Returns the number of points written.
     */
    public synchronized int decimate(long from, long to, long[] t, float[] v) {
        int cap = t.length;
        int first = -1, count = 0;
        for (int i = 0; i < size; i++) {
            long ti = times[index(i)];
            if (ti < from) continue;
            if (ti > to) break;
            if (first < 0) first = i;
            count++;
        }
        if (count == 0) return 0;
        if (count <= cap) {
            for (int i = 0; i < count; i++) {
                int k = index(first + i);
                t[i] = times[k];
                v[i] = values[k];
            }
            return count;
        }
        int buckets = cap / 2;
        int out = 0;
        long span = Math.max(1, to - from);
        int i = first;
        int end = first + count;
        for (int b = 0; b < buckets && i < end; b++) {
            long bucketEnd = from + span * (b + 1) / buckets;
            int minK = -1, maxK = -1;
            while (i < end) {
                int k = index(i);
                if (times[k] > bucketEnd && b < buckets - 1) break;
                if (minK < 0 || values[k] < values[minK]) minK = k;
                if (maxK < 0 || values[k] > values[maxK]) maxK = k;
                i++;
            }
            if (minK < 0) continue;
            int a = minK, c = maxK;
            if (times[a] > times[c]) { int x = a; a = c; c = x; }
            t[out] = times[a]; v[out++] = values[a];
            if (c != a) { t[out] = times[c]; v[out++] = values[c]; }
        }
        return out;
    }

    /** Value at (or just before) time {@code at}; NaN if there is none. */
    public synchronized double valueAt(long at) { return valueAt(at, Long.MAX_VALUE); }

    /** As {@link #valueAt(long)}, but NaN if that sample is more than {@code maxAge} ms older than {@code at}. */
    public synchronized double valueAt(long at, long maxAge) {
        double result = Double.NaN;
        for (int i = size - 1; i >= 0; i--) {
            int k = index(i);
            if (times[k] <= at) { if (at - times[k] <= maxAge) result = values[k]; break; }
        }
        return result;
    }
}
