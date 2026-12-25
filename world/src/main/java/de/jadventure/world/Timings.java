package de.jadventure.world;

import java.util.Arrays;
import java.util.Locale;

/** Bounded, process-local timing window. Only reporting sorts a snapshot. */
public final class Timings {
    /** Nanoseconds in arrival order, circular. */
    private final long[] samples=new long[6000];
    /** Completion times for the independent short window. */
    private final long[] ends=new long[samples.length];
    /** Total observations and budget violations since startup. */
    private long count,late;

    /** Starts with an empty window. */
    public Timings() {}

    /** @param nanos elapsed nanoseconds */
    public synchronized void record(long nanos) {
        int slot=(int)(count++%samples.length);
        ends[slot]=System.nanoTime();
        samples[slot]=nanos;
        if (nanos>50_000_000) late++;
    }

    /**
     * @param name series label
     * @return cumulative counters and recent nearest-rank percentiles in milliseconds
     */
    public synchronized String report(String name) {
        var sorted=Arrays.copyOf(samples,(int)Math.min(samples.length,count));
        long cutoff=System.nanoTime()-15_000_000_000L;
        int n=0,over=0;
        var recent=new long[sorted.length];
        for (int i=0;i<sorted.length;i++) if (ends[i]>=cutoff) {
            recent[n++]=sorted[i];
            if (sorted[i]>50_000_000) over++;
        }
        recent=Arrays.copyOf(recent,n);
        Arrays.sort(recent);
        Arrays.sort(sorted);
        return String.format(Locale.ROOT,"%s %d >50ms %d ms p50 %.3f p95 %.3f p99 %.3f%n",
                name,count,late,rank(sorted,50),rank(sorted,95),rank(sorted,99))
                +String.format(Locale.ROOT,"%s15s %d >50ms %d ms p50 %.3f p95 %.3f p99 %.3f%n",
                name,n,over,rank(recent,50),rank(recent,95),rank(recent,99));
    }

    /**
     * @param sorted ascending samples
     * @param percent requested percentile
     * @return milliseconds or zero without observations
     */
    private static double rank(long[] sorted,int percent) {
        return sorted.length==0 ? 0 : sorted[(sorted.length*percent-1)/100]/1e6;
    }
}
