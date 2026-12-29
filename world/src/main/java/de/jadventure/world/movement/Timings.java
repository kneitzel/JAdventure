package de.jadventure.world.movement;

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
    /** Largest observed sample since startup, including values outside the ring. */
    private long maximum;

    /** Suppress numeric placeholders only in operator reports without affecting legacy counters. */
    private static final ScopedValue<Boolean> DISPLAY=ScopedValue.newInstance();

    /** Mark missing measurements at the source, without parsing localized output.
     * @param read synchronous report supplier
     * @return report with empty windows marked unknown */
    public static String display(java.util.function.Supplier<String> read) {
        return ScopedValue.where(DISPLAY,true).call(read::get);
    }

    /** Starts with an empty window. */
    public Timings() {}

    /** @param nanos elapsed nanoseconds */
    public synchronized void record(long nanos) {
        int slot=(int)(count++%samples.length);
        ends[slot]=System.nanoTime();
        samples[slot]=nanos;
        maximum=Math.max(maximum,nanos);
        if (nanos>50_000_000) late++;
    }

    /** Compare recent p95 by rank without sorting or averaging other percentiles.
     * @param millis threshold in milliseconds
     * @return false for an empty window, otherwise whether p95 exceeds the threshold */
    public synchronized boolean exceeds(int millis) {
        long cutoff=System.nanoTime()-15_000_000_000L;
        int n=0,under=0;
        for (int i=0;i<Math.min(count,samples.length);i++) if (ends[i]>=cutoff) {
            n++;
            if (samples[i]<=millis*1_000_000L) under++;
        }
        return under<(n*95+99)/100;
    }

    /**
     * @param name series label
     * @return counters and maxima for each period, with nearest-rank percentiles on retained samples in milliseconds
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
        return (DISPLAY.isBound() && count==0?name+" 0 · unbekannt\n":String.format(Locale.ROOT,"%s %d >50ms %d ms p50 %.3f p95 %.3f p99 %.3f max %.3f%n",
                name,count,late,rank(sorted,50),rank(sorted,95),rank(sorted,99),maximum/1e6))
                +(DISPLAY.isBound() && n==0?name+"15s 0 · unbekannt\n":String.format(Locale.ROOT,"%s15s %d >50ms %d ms p50 %.3f p95 %.3f p99 %.3f max %.3f%n",
                name,n,over,rank(recent,50),rank(recent,95),rank(recent,99),rank(recent,100)));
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
