package org.jadv.client;

/** Deterministic pacing without scheduler jitter. */
final class LoadCheckTest {
    /** Isolated clock scenario. */
    LoadCheckTest() {}

    /** Late requests retain the original cadence, even across a nanoTime wrap. */
    @org.junit.jupiter.api.Test void cadence() {
        long start=Long.MAX_VALUE-10;
        for (long late:new long[]{0,49_999_999,50_000_000,129_000_000}) {
            long next=LoadCheck.nextSlot(start,start+late);
            org.junit.jupiter.api.Assertions.assertEquals((late/50_000_000+1)*50_000_000,next-start);
        }
    }
}
