package org.jadv.server.simulation;

import java.util.concurrent.TimeUnit;

/** Per-activation hysteresis for optional work. Simulation deadlines never depend on this grade. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class TurnBudget {
    /** Cadence of optional work in milliseconds. Zero disables speculative work. */
    @lombok.RequiredArgsConstructor
    enum Grade {
        /** Plenty of headroom. */
        NORMAL(250),
        /** Repeated delay or expensive steps. */
        REDUCED(500),
        /** Keep only mandatory work. */
        ESSENTIAL(0);

        /** Minimum time between speculative page passes. */
        final int preload;
    }

    /** Fixed monotonic reporting interval. */
    private static final long SECOND=TimeUnit.SECONDS.toNanos(1);
    /** First start in the first measurement interval, advanced on the same grid. */
    private long anchor;
    /** Count samples on either side of the nearest-rank p95 thresholds without sorting. */
    private int count,expensive,light;
    /** Outstanding steps after discounting the one due now. */
    private int last,peak;
    /** Consecutive bad or quiet seconds. */
    private int bad,quiet;
    /** Published to the lifecycle coordinator at interval boundaries. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private volatile Grade grade=Grade.NORMAL;

    /** Assess completed steps by their start time. An empty second breaks both streaks.
     * @param start monotonic start in nanoseconds
     * @param elapsed serial work in nanoseconds
     * @param backlog overdue steps in addition to the one in progress */
    void record(long start,long elapsed,int backlog) {
        if (count==0) anchor=start;
        long windows=(start-anchor)/SECOND;
        if (windows>0) {
            finish();
            if (windows>1) bad=quiet=last=0;
            anchor+=windows*SECOND;
            peak=count=expensive=light=0;
        }
        count++;
        if (elapsed>35_000_000L) expensive++;
        if (elapsed<25_000_000L) light++;
        peak=Math.max(peak,backlog);
    }

    /** Adjust one level after three poor or ten quiet complete windows. */
    private void finish() {
        int rank=(count*95+99)/100;
        bad=count-expensive<rank || peak>last?bad+1:0;
        quiet=light>=rank && peak==0?quiet+1:0;
        last=peak;
        if (bad>=3) {
            grade=grade==Grade.NORMAL?Grade.REDUCED:Grade.ESSENTIAL;
            bad=0;
        } else if (quiet>=10) {
            grade=grade==Grade.ESSENTIAL?Grade.REDUCED:Grade.NORMAL;
            quiet=0;
        }
    }

    /** Keep mandatory reads independent from this periodic opportunity.
     * @param step one-based logical turn
     * @return true on an optional preload turn */
    boolean preload(long step) {
        int period=grade.preload;
        return period!=0 && step%(period/de.jadventure.world.simulation.facade.Party.STEP_MILLIS)==0;
    }
}
