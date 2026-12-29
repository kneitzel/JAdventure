package org.jadv.server.simulation;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.server.simulation.InstanceDirectory.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises admission independently of the owner thread and the database. */
@Tag("JADV-134")
final class InstanceDirectoryTest {
    /** One shared route to the current edition. */
    private static final Destination PUBLIC=new Destination(new LevelId("drachenwiese",1),"public");
    /** Independent control per test. */
    private final InstanceDirectory directory=new InstanceDirectory(60);

    /** Creates the fixture for JUnit. */
    InstanceDirectoryTest() {}

    /**
     * Bounds the pause inside an initializer or cleanup operation.
     * @param signal test barrier
     * @throws AssertionError on timeout or interruption
     */
    private static void await(CountDownLatch signal) {
        try {
            assertTrue(signal.await(10,TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    /**
     * Holds the first caller inside initialization until a second caller has joined it.
     * @throws Exception on lost wakeup or duplicate initialization
     */
    @Test void simultaneous() throws Exception {
        var loading=new CountDownLatch(1);
        var resume=new CountDownLatch(1);
        var calls=new AtomicInteger();
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var owner=pool.submit(()->directory.acquire(PUBLIC,address->{
                calls.incrementAndGet();
                loading.countDown();
                await(resume);
            }));
            await(loading);
            var other=pool.submit(()->directory.acquire(PUBLIC,address->calls.incrementAndGet()));
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while (!directory.work().equals("Aufbau 1 Wartende 1") && System.nanoTime()<deadline)
                    Thread.sleep(1);
                assertEquals("Aufbau 1 Wartende 1",directory.work());
                assertFalse(other.isDone());
                assertEquals(Phase.INITIALIZING,directory.phase(PUBLIC));
                var privateRun=new Destination(PUBLIC.level(),"private");
                assertEquals(privateRun,directory.acquire(privateRun,address->{}).destination());
            } finally {
                resume.countDown();
            }
            assertEquals(owner.get(),other.get());
            assertEquals(1,calls.get());
            assertEquals(Phase.ACTIVE,directory.phase(PUBLIC));
        }
    }

    /** A discarded build permits retry, an unresolved teardown prevents a second writer. */
    @Test void failures() {
        var discarded=new java.util.ArrayList<Activation>();
        assertThrows(IllegalArgumentException.class,()->directory.acquire(PUBLIC,address->{
            discarded.add(address);
            throw new IllegalArgumentException("Unvollständige Vorlage");
        }));
        assertEquals(Phase.UNLOADED,directory.phase(PUBLIC));
        assertEquals(0,directory.size());
        var next=directory.acquire(PUBLIC,address->{});
        assertNotEquals(discarded.getFirst().instance(),next.instance());
        assertTrue(discarded.getFirst().generation()<next.generation());
        directory.observe(next,true,0);
        assertThrows(IllegalStateException.class,()->directory.retire(next,60000,()->true,()->{
            assertEquals(Phase.UNLOADING,directory.phase(PUBLIC));
            throw new IllegalStateException("Übergabe unbestätigt");
        }));
        assertEquals(Phase.FAILED,directory.phase(PUBLIC));
        assertThrows(IllegalStateException.class,()->directory.acquire(PUBLIC,address->fail()));
    }

    /** Re-entry cancels expiration, the last check wins and stale callbacks cannot retire a successor. */
    @Test void retirement() {
        var old=directory.acquire(PUBLIC,address->{});
        directory.observe(old,true,0);
        assertFalse(directory.retire(old,59999,()->true,()->fail()));
        directory.observe(old,false,59999);
        assertFalse(directory.retire(old,60000,()->true,()->fail()));
        directory.observe(old,true,60001);
        assertFalse(directory.retire(old,120001,()->false,()->fail()));
        assertEquals(Phase.ACTIVE,directory.phase(PUBLIC));
        directory.observe(old,true,120002);
        assertTrue(directory.retire(old,180002,()->true,()->{}));
        assertEquals(0,directory.size());
        var fresh=directory.acquire(PUBLIC,address->{});
        directory.observe(old,true,180003);
        assertFalse(directory.retire(old,250000,()->true,()->fail()));
        assertNotEquals(old.instance(),fresh.instance());
        assertEquals(Phase.ACTIVE,directory.phase(PUBLIC));
    }
}
