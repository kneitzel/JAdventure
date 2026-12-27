package org.jadv.client;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** JADV-132. One simulated connection, including the portion before and after a resume. */
final class PollWindow {
    /** Nanoseconds per scheduled request. */
    static final long PERIOD=50_000_000;
    /** Requested disconnect duration in milliseconds. */
    static final int PAUSE_MILLIS=250;

    /** Read the measurement period selected by the controller.
     * @return duration shared with the foreground client, in seconds */
    static int duration() {
        return Integer.parseInt(System.getenv().getOrDefault("JADV_TEST_SECONDS","15"));
    }

    /** Time budget including every missed slot. */
    private final int seconds;
    /** Scheduled requests before any deliberate pause. */
    final int planned;
    /** Validated response times from dispatch in nanoseconds. */
    final LoadTimes replies=new LoadTimes();
    /** The same successes measured from the original due instant. */
    private final LoadTimes scheduled=new LoadTimes();
    /** Valid replies strictly before the common deadline. */
    int completed;
    /** Slots occupied by the deliberate disconnect. */
    private int pause;
    /** Slots occupied by extra calls, including the handshake. */
    private int special;
    /** Slots lost before starting or between requests. */
    int delayed;
    /** Slots occupied by a pending ordinary request. */
    private int waiting;
    /** Index of the first unclassified slot. */
    private int cursor;

    /** Create the full target grid.
     * @param seconds measured duration */
    PollWindow(int seconds) {
        this.seconds=seconds;
        planned=Math.toIntExact(TimeUnit.SECONDS.toNanos(seconds)/PERIOD);
    }

    /** Move the accounting cursor without revisiting an assigned slot.
     * @param first first scheduled slot, including any phase offset
     * @param until inclusive upper timestamp
     * @return remaining occupied deadlines through this timestamp */
    private int advance(long first,long until) {
        long elapsed=until-first;
        if (elapsed<0) return 0;
        int previous=cursor;
        cursor=Math.max(cursor,(int)Math.min(planned,elapsed/PERIOD+1));
        return cursor-previous;
    }

    /** Anchor foreground readings to the original start, even after a slow display callback.
     * @param elapsed nanoseconds since the initial frame count
     * @param duration total measurement length in nanoseconds
     * @return next whole second or the end of the measurement, whichever comes first */
    static long nextReading(long elapsed,long duration) {
        return Math.min(duration,TimeUnit.SECONDS.toNanos(TimeUnit.NANOSECONDS.toSeconds(elapsed)+1));
    }

    /** Reserve the ordinary request before attributing later slots to competing work.
     * @param first first scheduled slot
     * @param due original request deadline
     * @param awake actual start of processing
     * @throws AssertionError on a duplicated or invalid slot */
    void start(long first,long due,long awake) {
        delayed+=advance(first,due-1);
        if (advance(first,due)!=1) throw new AssertionError("Reused poll slot");
        delayed+=advance(first,awake);
    }

    /** Separate requested sleep from reconnect work and any oversleep.
     * @param first first scheduled slot
     * @param before start of deliberate sleep
     * @param after return from sleep */
    void disconnected(long first,long before,long after) {
        special+=advance(first,before);
        pause+=advance(first,before+Math.min(after-before,TimeUnit.MILLISECONDS.toNanos(PAUSE_MILLIS)));
        delayed+=advance(first,after);
    }

    /** Assign elapsed deadlines to an additional action.
     * @param first first scheduled slot
     * @param end end of the extra operation */
    void extra(long first,long end) { special+=advance(first,end); }

    /** Record a validated reply and the slots occupied by its round trip.
     * @param first first scheduled slot
     * @param due scheduled dispatch
     * @param sent time just before dispatch
     * @param end validated response time
     * @param deadline common exclusive end */
    void reply(long first,long due,long sent,long end,long deadline) {
        delayed+=advance(first,sent);
        waiting+=advance(first,end);
        replies.add(end-sent);
        scheduled.add(end-due);
        if (end-deadline<0) completed++;
    }

    /** Summarize response times without changing sample order.
     * @param nanos measured response times
     * @return nearest-rank percentiles and maximum in milliseconds */
    static String distribution(List<Long> nanos) {
        if (nanos.isEmpty()) return "none";
        var sorted=nanos.stream().sorted().toList();
        int n=sorted.size();
        return String.format(Locale.ROOT,"ms p50 %.3f p95 %.3f p99 %.3f max %.3f",
                sorted.get((n*50-1)/100)/1e6,sorted.get((n*95-1)/100)/1e6,
                sorted.get((n*99-1)/100)/1e6,sorted.getLast()/1e6);
    }

    /** Summarize one participant, retaining the original target.
     * @param index simulated connection
     * @param failed true for a failed sequence, including transport failure
     * @return coverage, attribution and paired distributions
     * @throws AssertionError if the slot attribution exceeds the missing count */
    String report(int index,boolean failed) {
        int missing=planned-replies.size();
        int remainder=missing-pause-special-delayed-waiting;
        if (remainder<0) throw new AssertionError("Slot attribution");
        return String.format(Locale.ROOT,
                "device=%d planned=%d missed=%d completed=%d late=%d polls/s=%.2f workload=%s "
                +"pause=%d special=%d delayed=%d waiting=%d unfinished=%d errors=%d dispatch=[%s] due=[%s]",
                index,planned,missing,completed,replies.size()-completed,completed/(double)seconds,
                !failed && completed==planned?"FULL":"REDUCED",pause,special,delayed+(failed?0:remainder),
                waiting,failed?remainder:0,failed?1:0,replies.report(),scheduled.report());
    }
}
