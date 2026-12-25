package org.jadv.client;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Deterministic pacing without scheduler jitter. */
@Tag("JADV-132")
final class LoadCheckTest {
    /** Isolated clock scenario. */
    LoadCheckTest() {}

    /** Late requests retain the original cadence, even across a nanoTime wrap. */
    @Test void cadence() {
        long start=Long.MAX_VALUE-10;
        for (long late:new long[]{0,49_999_999,50_000_000,129_000_000}) {
            long next=LoadCheck.nextSlot(start,start+late);
            assertEquals((late/50_000_000+1)*50_000_000,next-start);
        }
    }

    /** An error with a payload and a frame response without a payload are both failures. */
    @Test void pollResult() {
        var error=org.jadv.protocol.AccountPacket.command(1,"error","","","","");
        var frame=org.jadv.protocol.AccountPacket.command(2,"frame","","","","");
        var view=new org.jadv.protocol.Frame(1,java.util.List.of(),java.util.Map.of(),java.util.Map.of(),
                java.util.Set.of(),"walk","","");
        var payload=new org.jadv.protocol.Updates().send(view,1,0);
        assertEquals(view,LoadCheck.requireFrame(frame.withPlay(payload)));
        assertThrows(AssertionError.class,()->LoadCheck.requireFrame(error.withPlay(payload)));
        assertThrows(AssertionError.class,()->LoadCheck.requireFrame(frame));
    }

    /** Missing requests and late final replies are separate losses in the delivered rate. */
    @Test void coverage() {
        assertEquals("device=2 planned=300 missed=0 completed=300 late=0 polls/s=20.00 workload=FULL",
                LoadCheck.coverage(2,300,300));
        assertEquals("device=1 planned=300 missed=294 completed=5 late=1 polls/s=0.33 workload=REDUCED",
                LoadCheck.coverage(1,6,5));
        assertTrue(LoadCheck.coverage(1,300,299).endsWith("workload=REDUCED"));
        assertTrue(LoadCheck.coverage(1,299,299).endsWith("workload=REDUCED"));
        assertThrows(AssertionError.class,()->LoadCheck.coverage(1,301,301));
    }

    /** A finished worker can still have missed its deadline.
     * @throws Exception on test setup or collection failure */
    @Test void completedLate() throws Exception {
        try (var group=new LoadTasks(0)) {
            var late=group.submit(()->1);
            assertThrows(java.util.concurrent.ExecutionException.class,()->late.get(2,TimeUnit.SECONDS));
            assertTrue(late.isDone());
            assertThrows(TimeoutException.class,()->group.read(late));
        }
    }

    /** Expired budgets fail at both barriers and interrupt a worker waiting for peers.
     * @throws InterruptedException if the controlling test is interrupted */
    @Test void stalled() throws InterruptedException {
        var gate=new CountDownLatch(1);
        var ready=new CountDownLatch(1);
        var interrupted=new CountDownLatch(1);
        try (var group=new LoadTasks(0)) {
            var pending=group.submit(()->{
                ready.countDown();
                try { return gate.await(10,TimeUnit.SECONDS); }
                catch (InterruptedException stopped) {
                    interrupted.countDown();
                    throw stopped;
                }
            });
            assertTrue(ready.await(3,TimeUnit.SECONDS));
            assertThrows(TimeoutException.class,()->group.await(gate));
            assertThrows(TimeoutException.class,()->group.await(new CountDownLatch(0)));
            assertThrows(TimeoutException.class,()->group.read(pending));
        }
        assertEquals(0,interrupted.getCount());
    }
}
