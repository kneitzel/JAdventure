package org.jadv.client.render.quality;

import java.util.Arrays;

/** Bounded one-second percentile bins, separate from the adaptation decision. */
public final class GraphicsSamples {
    /** The gameplay renderer is capped at 60. Oversized windows are disregarded. */
    private static final int CAPACITY = 256;
    /** A complete elapsed window in monotonic nanoseconds. */
    private static final long SECOND = 1_000_000_000;
    /** Require enough samples for a usable percentile at low FPS. */
    private static final int MINIMUM = 5;
    /** Frame intervals for the open second. */
    private final long[] frames = new long[CAPACITY];
    /** Render-thread work for the same frames. */
    private final long[] cpu = new long[CAPACITY];
    /** Portion spent sampling poses in those frames. */
    private final long[] poses = new long[CAPACITY];
    /** Completed asynchronous GPU measurements within the open second. */
    private final long[] gpu = new long[CAPACITY];
    /** Number of frame completions. */
    private int length;
    /** Number of valid GPU measurements. */
    private int gpuLength;
    /** Start of the open second and most recent render timestamp. */
    private long start;
    /** Last frame callback timestamp. */
    private long previous;
    /** Whether a previous render timestamp is usable. */
    private boolean seeded;

    /** Reset samples after visibility, loading or visit changes. */
    public void reset() {
        seeded = false;
        length = gpuLength = 0;
    }

    /** Collect an asynchronous GPU query only for the open measurement interval.
     * @param issued monotonic time at which this query was started
     * @param duration measured nanoseconds
     */
    void gpu(long issued, long duration) {
        if (seeded && issued - start >= 0 && duration > 0 && gpuLength < CAPACITY)
            gpu[gpuLength++] = duration;
    }

    /** Add one completed render. Delays outside rendering stay in frame intervals only.
     * @param now monotonic render callback time
     * @param active measured render-thread work
     * @param pose nanoseconds of sampled pose work
     * @return completed interval or null for a partial or unusable window
     */
    public AdaptiveGraphics.Times render(long now, long active, long pose) {
        if (!seeded) {
            start = previous = now;
            seeded = true;
            return null;
        }
        if (length == CAPACITY || now - previous <= 0 || active < 0 || pose < 0) {
            reset();
            return null;
        }
        frames[length] = now - previous;
        cpu[length] = active;
        poses[length++] = pose;
        previous = now;
        if (now - start < SECOND) return null;
        long frameP95 = p95(frames, length);
        var result = length < MINIMUM ? new AdaptiveGraphics.Times(frameP95, -1, -1, -1)
                : new AdaptiveGraphics.Times(frameP95, p95(cpu, length), p95(poses, length),
                gpuLength * 4 < length * 3 ? -1 : p95(gpu, gpuLength));
        start = now;
        length = gpuLength = 0;
        return result;
    }

    /** Return the nearest-rank 95th percentile of the filled prefix.
     * @param values buffer with a positive number of samples
     * @param length filled entries
     * @return percentile in nanoseconds
     */
    private static long p95(long[] values, int length) {
        Arrays.sort(values, 0, length);
        return values[(95 * length + 99) / 100 - 1];
    }
}
