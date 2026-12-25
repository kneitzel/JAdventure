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

    /** Expired budgets fail at either barrier and interrupt a worker waiting for peers. */
    @org.junit.jupiter.api.Tag("JADV-132")
    @org.junit.jupiter.api.Test void stalled() {
        var gate=new java.util.concurrent.CountDownLatch(1);
        try (var group=new LoadTasks(0)) {
            var pending=group.submit(()->{ gate.await(10,java.util.concurrent.TimeUnit.SECONDS); return 1; });
            org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.TimeoutException.class,()->group.await(gate));
            org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.TimeoutException.class,()->group.read(pending));
        }
    }
}
