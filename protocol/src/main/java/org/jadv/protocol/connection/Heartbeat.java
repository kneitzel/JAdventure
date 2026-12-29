package org.jadv.protocol.connection;

/** Challenge a silent peer once after five seconds, fail after fifteen without evidence of life. */
public final class Heartbeat {
    /** Last verified inbound traffic on a monotonic clock. */
    private long heard;
    /** An unanswered challenge or zero. */
    private long waiting;
    /** Unique within the transport. */
    private long challenge;

    /** Start the peer silence clock.
     * @param now monotonic connection start in nanoseconds */
    public Heartbeat(long now) { heard=now; }

    /** Determine whether the peer needs a probe or has timed out.
     * @param now monotonic time in nanoseconds
     * @return new challenge, zero while idle, negative on loss */
    public synchronized long check(long now) {
        long silent=now-heard;
        if (silent>=15_000_000_000L) return -1;
        if (silent<5_000_000_000L || waiting!=0) return 0;
        waiting=++challenge;
        return waiting;
    }

    /** Refresh the receive deadline only for valid traffic.
     * @param now monotonic time in nanoseconds
     * @param pong echo, or zero for other inbound traffic */
    public synchronized void heard(long now,long pong) {
        if (pong!=0 && waiting!=pong) return;
        heard=now;
        waiting=0;
    }
}
