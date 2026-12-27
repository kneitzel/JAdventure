package org.jadv.client;

import java.util.ArrayList;
import java.util.Locale;

/** JADV-132. Keep short samples exact and bound retention independently of test duration. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class LoadTimes {
    /** Enough for the combined 99 drivers in a 15 second window. */
    private static final int EXACT=32768;
    /** Leading bits retained after removing the highest set bit. */
    private static final int BITS=9;
    /** Number of buckets between adjacent powers of two. */
    private static final int WIDTH=1<<BITS;
    /** Raw observations until promotion to a histogram. */
    private final ArrayList<Long> raw=new ArrayList<>();
    /** Nonnegative nanoseconds cover shifts zero through 53. */
    private int[] counts;
    /** Exact maximum even after promotion. */
    private long maximum;
    /** Observations across all contributing connections, below 58 million even over eight hours. */
    @lombok.Getter(value=lombok.AccessLevel.PACKAGE)
    @lombok.experimental.Accessors(fluent=true)
    private int size;

    /** Keep the high ten bits including the leading one, exact below 1024 ns.
     * @param nanos elapsed nanoseconds
     * @return one disjoint bucket */
    private static int bucket(long nanos) {
        int shift=Math.max(0,63-Long.numberOfLeadingZeros(nanos)-BITS);
        return (int)(nanos>>>shift)+shift*WIDTH;
    }

    /** Replace exact samples with buckets whose width is at most one part in 512. */
    private void promote() {
        if (counts!=null) return;
        counts=new int[(64-BITS)*WIDTH];
        for (long value:raw) counts[bucket(value)]++;
        raw.clear();
        raw.trimToSize();
    }

    /** Record one duration.
     * @param nanos elapsed nanoseconds
     * @throws IllegalArgumentException on a negative duration */
    void add(long nanos) {
        if (nanos<0) throw new IllegalArgumentException("Negative elapsed time");
        if (size==EXACT) promote();
        if (counts==null) raw.add(nanos);
        else counts[bucket(nanos)]++;
        size++;
        maximum=Math.max(maximum,nanos);
    }

    /** Merge independent connections after their workers have finished.
     * @param other completed duration series */
    void addAll(LoadTimes other) {
        if (other.counts==null) {
            for (long value:other.raw) add(value);
        } else {
            promote();
            size+=other.size;
            maximum=Math.max(maximum,other.maximum);
            for (int i=0;i<counts.length;i++) counts[i]+=other.counts[i];
        }
    }

    /** Nearest rank using a wide intermediate even for all 99 connections over eight hours.
     * @param percent percentile in the range 1 to 100
     * @return upper bound in nanoseconds, capped by the observed maximum */
    private long rank(int percent) {
        int left=(int)(((long)size*percent+99)/100);
        for (int i=0;i<counts.length;i++) {
            left-=counts[i];
            if (left<=0) {
                int shift=Math.max(0,i/WIDTH-1);
                long lower=(long)(i-shift*WIDTH)<<shift;
                return Math.min(maximum,lower+((1L<<shift)-1));
            }
        }
        throw new AssertionError("Missing observations");
    }

    /** Render summaries in the existing device format.
     * @return nearest ranks for short runs, conservative upper bounds for long runs */
    String report() {
        if (counts==null) return PollWindow.distribution(raw);
        return String.format(Locale.ROOT,"ms p50 %.3f p95 %.3f p99 %.3f max %.3f",
                rank(50)/1e6,rank(95)/1e6,rank(99)/1e6,maximum/1e6);
    }
}
