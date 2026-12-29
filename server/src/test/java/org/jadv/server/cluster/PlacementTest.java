package org.jadv.server.cluster;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.jadv.server.cluster.adapter.PlacementWire;
import org.jadv.server.simulation.LevelLoop;
import org.jadv.server.simulation.SimulationWorkers;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Boundary tests without sleeping or changing a system clock. */
@Tag("JADV-138")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class PlacementTest {
    /** One process worker serializes all local turns. Closing a resident leaves the owner usable.
     * @throws Exception on unbounded concurrency or premature shutdown */
    @Test @Tag("JADV-140") void oneWorker() throws Exception {
        try (var primary=new SimulationWorkers(1,2)) {
            var held=new java.util.concurrent.CountDownLatch(1);
            var done=new java.util.concurrent.CountDownLatch(1);
            try (var extra=new SimulationWorkers(primary)) {
                assertSame(primary.getTurns(),extra.getTurns());
                var running=primary.getTurns().submit(()->{
                    held.countDown();
                    return done.await(3,java.util.concurrent.TimeUnit.SECONDS);
                });
                try {
                    assertTrue(held.await(2,java.util.concurrent.TimeUnit.SECONDS));
                    var later=extra.getTurns().submit(()->42);
                    assertThrows(java.util.concurrent.TimeoutException.class,()->later.get(150,java.util.concurrent.TimeUnit.MILLISECONDS));
                    done.countDown();
                    assertTrue(running.get(3,java.util.concurrent.TimeUnit.SECONDS));
                    assertEquals(42,later.get(3,java.util.concurrent.TimeUnit.SECONDS));
                } finally { done.countDown(); }
            }
            assertEquals(1,primary.getTurns().submit(()->1).get(3,java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    /** Both activations compete for the last optional read. Closing the reader drains the slot.
     * @throws Exception if the reader fails to enter or release the shared budget in time */
    @Test @Tag("JADV-140") void oneReceipt() throws Exception {
        try (var primary=new SimulationWorkers(1,2)) {
            var held=new java.util.concurrent.CountDownLatch(1);
            var done=new java.util.concurrent.CompletableFuture<Integer>();
            try (var extra=new SimulationWorkers(primary)) {
                var reading=primary.getTurns().submit(()->extra.lookup("resident",()->{
                    held.countDown();
                    return done.orTimeout(3,java.util.concurrent.TimeUnit.SECONDS).join();
                }));
                try {
                    assertTrue(held.await(2,java.util.concurrent.TimeUnit.SECONDS));
                    assertThrows(IllegalStateException.class,()->primary.lookup("owner",()->0));
                } finally { done.complete(42); }
                assertEquals(42,reading.get(3,java.util.concurrent.TimeUnit.SECONDS));
            }
            assertEquals(1,primary.lookup("owner",()->1));
        }
    }

    /** Reporting, placement eligibility and execution have distinct deadlines. */
    @Test void deadlines() {
        var time=new AtomicLong();
        var clock=new LeaseClock(()->time.get()*1_000_000,time::get);
        var start=clock.sample();
        assertFalse(clock.valid());
        clock.loading(start);
        assertFalse(clock.accepting());
        assertTrue(clock.confirm(start));
        clock.reported(start);
        time.set(4999);
        assertFalse(clock.report());
        time.incrementAndGet();
        assertTrue(clock.report());
        time.set(9999);
        assertFalse(clock.renew());
        time.incrementAndGet();
        assertTrue(clock.renew());
        var request=clock.sample();
        time.set(14_999);
        assertTrue(clock.accepting());
        time.incrementAndGet();
        assertFalse(clock.accepting());
        time.set(24_999);
        assertTrue(clock.valid());
        time.incrementAndGet();
        assertFalse(clock.valid());
        assertFalse(clock.confirm(request));
        clock.reported(request);
        assertFalse(clock.accepting());
    }

    /** Sleep, clock regression, late start and delayed confirmation all consume the margin. */
    @Test void pause() {
        var now=new AtomicLong(100);
        var clock=new LeaseClock(()->0,now::get);
        clock.loading(clock.sample());
        now.addAndGet(55_000);
        assertFalse(clock.confirm(clock.sample()));
        var active=new LeaseClock(()->0,now::get);
        assertTrue(active.confirm(active.sample()));
        now.addAndGet(10_000);
        var request=active.sample();
        now.addAndGet(9000);
        assertTrue(active.confirm(request));
        now.addAndGet(16_000);
        assertFalse(active.valid());
        active.stop();
        now.set(100);
        assertFalse(active.confirm(active.sample()));
        var backwards=new LeaseClock(()->0,now::get);
        assertTrue(backwards.confirm(backwards.sample()));
        now.decrementAndGet();
        assertFalse(backwards.valid());
        now.incrementAndGet();
        assertFalse(backwards.valid());
        var loop=new LevelLoop(()->0);
        loop.start();
        assertThrows(IllegalStateException.class,()->loop.accept(UUID.randomUUID(),()->fail("Expired"),backwards::valid));
        assertEquals(0,loop.inputs());
    }

    /** Verify strict message correlation and once-only capacity including rejected calls.
     * @throws IOException if a valid message cannot be decoded */
    @Test void messages() throws IOException {
        var seats=new Seats();
        var owner=new Registry.Owner(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),123,1);
        var first=new Placement.Request(UUID.randomUUID(),30_000,owner,owner);
        var next=new Placement.Request(UUID.randomUUID(),30_001,owner,owner);
        var bytes=PlacementWire.encode(first,null);
        assertEquals(first,PlacementWire.decode(bytes));
        var answer=PlacementWire.encode(first,true);
        assertThrows(IOException.class,()->PlacementWire.decode(answer));
        assertTrue(PlacementWire.result(first,answer));
        assertThrows(IOException.class,()->PlacementWire.result(next,answer));
        bytes[1]++;
        assertThrows(IOException.class,()->PlacementWire.decode(bytes));
        assertTrue(seats.hold(first,0,1));
        assertTrue(seats.hold(first,1,1));
        assertEquals(1,seats.size(1));
        assertFalse(seats.hold(next,1,1));
        assertThrows(IllegalArgumentException.class,()->seats.hold(
                new Placement.Request(first.operation(),2000,owner,owner),1,1));
        assertFalse(seats.hold(next,30_000,1));
        assertThrows(IllegalArgumentException.class,()->seats.hold(first,30_000,1));
        assertEquals(0,seats.size(30_001));
    }
}
