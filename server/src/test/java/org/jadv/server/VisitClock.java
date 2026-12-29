package org.jadv.server;

import java.time.Clock;
import java.time.ZoneId;

/** Shared test time for visit and idle deadlines, independent of the worker retry clock. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class VisitClock extends Clock {
    /** UTC wall time shared by all zone views. */
    private final java.util.concurrent.atomic.AtomicLong now;
    /** Local display zone. */
    private final ZoneId zone;

    /** Begin a test visit in UTC.
     * @param millis initial epoch milliseconds */
    public VisitClock(long millis) {
        this(new java.util.concurrent.atomic.AtomicLong(millis),java.time.ZoneOffset.UTC);
    }

    /** Move to the next lifecycle boundary.
     * @param millis elapsed milliseconds */
    public void advance(long millis) { now.addAndGet(millis); }

    @Override public ZoneId getZone() { return zone; }
    @Override public Clock withZone(ZoneId zone) { return new VisitClock(now,java.util.Objects.requireNonNull(zone)); }
    @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now.get()); }
}
