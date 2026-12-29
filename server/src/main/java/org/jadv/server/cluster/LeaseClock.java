package org.jadv.server.cluster;

import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Local permission uses elapsed time from before the request, never from the eventual reply. */
@lombok.RequiredArgsConstructor
public final class LeaseClock {
    /** Both clocks must stay within the safety budget, including across suspend. */
    private final LongSupplier nanos;
    /** Wall time also covers a platform with a stopped monotonic clock during sleep. */
    private final LongSupplier millis;
    /** Last confirmed renewal request. */
    private volatile Sample confirmed;
    /** Initial reservation is only for loading. */
    private volatile Sample loading;
    /** Last confirmed availability report. */
    private volatile Sample reported;
    /** Once stopped, a late reply cannot revive this process. */
    private volatile boolean stopped;

    /** Read both clocks before a remote call.
     * @return conservative start of the operation */
    public Sample sample() { return new Sample(nanos.getAsLong(),millis.getAsLong()); }

    /** Clock pair for a single scheduling decision.
     * @param nano monotonic reading
     * @param wall wall clock reading */
    record Sample(long nano,long wall) {}

    /** Elapsed time, failing closed on clock regression.
     * @param from request start
     * @return elapsed milliseconds */
    private long age(Sample from) {
        if (from==null) return Long.MAX_VALUE;
        long elapsed=nanos.getAsLong()-from.nano,wall=millis.getAsLong()-from.wall;
        return elapsed<0 || wall<0?Long.MAX_VALUE:Math.max(TimeUnit.NANOSECONDS.toMillis(elapsed),wall);
    }

    /** Allow storage-backed initialization during the sixty-second startup reservation.
     * @param started instant before reserving
     * @throws IllegalStateException on late or repeated initialization */
    synchronized void loading(Sample started) {
        if (stopped || loading!=null || confirmed!=null || age(started)>=55_000)
            throw new IllegalStateException("Startreservierung abgelaufen.");
        loading=started;
    }

    /** Bound the target reservation by the original loading window.
     * @return remaining reservation in milliseconds or zero when no longer eligible */
    synchronized long remaining() {
        return loading!=null && confirmed==null && valid()?Math.max(0,60_000-age(loading)):0;
    }

    /** Confirm a new lease only after all required databases have committed.
     * @param started instant before contacting the first database
     * @return whether the safety margin still holds */
    public synchronized boolean confirm(Sample started) {
        if (stopped || age(started)>=25_000 || (loading!=null || confirmed!=null) && !valid()
                || confirmed!=null && started.nano-confirmed.nano<0) return false;
        confirmed=started;
        return true;
    }

    /** Mark a completed report.
     * @param started instant before reporting */
    public void reported(Sample started) { reported=started; }

    /** Check execution authority, allowing five seconds for an orderly stop.
     * @return whether work may continue */
    public synchronized boolean valid() {
        if (stopped || confirmed==null && loading==null) return false;
        if (confirmed==null?age(loading)>=55_000:age(confirmed)>=25_000) stopped=true;
        return !stopped;
    }

    /** Close admission until the registry confirms a new load report. */
    public void exclude() { reported=null; }

    /** Reject a load measurement already stale by the time the session monitor became free.
     * @param start collection start
     * @return whether the measurement is still useful */
    boolean recent(Sample start) { return age(start)<15_000; }

    /** Require fresh availability before assigning more work.
     * @return whether placement is possible */
    public boolean accepting() { return valid() && recent(reported); }

    /** Check the ten-second renewal interval.
     * @return whether a renewal is due */
    boolean renew() { return age(confirmed)>=10_000; }

    /** Check the five-second load report interval.
     * @return whether a report is due */
    boolean report() { return age(reported)>=5000; }

    /** Stop permanently, including while a request is still in flight. */
    public synchronized void stop() { stopped=true; }
}
