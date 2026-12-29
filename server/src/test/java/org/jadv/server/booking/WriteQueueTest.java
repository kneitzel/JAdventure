package org.jadv.server.booking;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Bounded personal writes including completed but undelivered results. */
@Tag("JADV-136")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class WriteQueueTest {

    /** Reconciliation cannot be starved by unrelated work after a lost reply. */
    @Test void receipt() {
        var queue=new WriteQueue(1,1);
        var actor=UUID.randomUUID();
        WriteQueue.Job<Boolean> original=queue.submit(actor,()->{ throw new IllegalStateException("probe"); });
        assertThrows(IllegalStateException.class,original::await);
        queue.received(original);
        assertTrue(queue.report().contains("Rückmeldung 1 >50ms"));
        assertThrows(IllegalStateException.class,()->queue.submit(UUID.randomUUID(),()->false));
        var lookup=queue.follow(original,()->true);
        assertThrows(IllegalStateException.class,()->queue.follow(original,()->false));
        queue.drain();
        assertTrue(lookup.await());
        assertTrue(queue.report().contains("Rückmeldung 1 >50ms"));
        queue.delivered(lookup);
        assertTrue(queue.report().contains("Rückmeldung 2 >50ms"));
        assertEquals(0,queue.occupied());
    }

    /**
     * Hold a buyer and verify that another customer progresses within the reserved budget.
     * @throws Exception on interrupted coordination
     */
    @Test void bounded() throws Exception {
        var queue=new WriteQueue(3,2);
        var actor=UUID.randomUUID();
        var entered=new CountDownLatch(1);
        var gate=new CountDownLatch(1);
        var calls=new AtomicInteger();
        var first=queue.submit(actor,()->{
            assertTrue(Thread.currentThread().isVirtual());
            entered.countDown();
            try { assertTrue(gate.await(4,TimeUnit.SECONDS)); }
            catch (InterruptedException stopped) { throw new AssertionError(stopped); }
            return calls.incrementAndGet();
        });
        try {
            assertTrue(entered.await(2,TimeUnit.SECONDS));
            var later=queue.submit(actor,calls::incrementAndGet);
            var peer=queue.submit(UUID.randomUUID(),()->42);
            assertEquals(42,peer.await());
            assertFalse(later.ready());
            assertThrows(IllegalStateException.class,()->queue.delivered(later));
            assertThrows(IllegalStateException.class,()->queue.submit(actor,()->0));
            assertTrue(queue.report().contains("Schreibaufträge 3 Maximum 3"));
            queue.delivered(peer);
            var failed=queue.submit(UUID.randomUUID(),()->{ throw new IllegalArgumentException("probe"); });
            assertThrows(IllegalArgumentException.class,failed::await);
            queue.delivered(failed);
            gate.countDown();
            queue.drain();
            assertEquals(1,first.await());
            assertEquals(2,later.await());
            queue.delivered(first);
            queue.delivered(later);
            assertTrue(queue.report().contains("Schreibaufträge 0"));
            assertThrows(IllegalStateException.class,()->queue.submit(actor,()->0));
        } finally { gate.countDown(); }
    }
}
