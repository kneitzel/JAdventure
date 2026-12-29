package org.jadv.server.simulation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.jadv.server.ProbeTasks;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Controlled activation clock with bounded waits for tests using real threads. */
@Tag("JADV-135")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class LevelLoopTest {
    /** Nanoseconds on a manually controlled monotonic clock. */
    private final AtomicLong now=new AtomicLong();
    /** Turns that share one simulated platform thread. */
    private final ArrayDeque<Runnable> pool=new ArrayDeque<>();
    /** First independent level. */
    private final LevelLoop a=new LevelLoop(now::get);
    /** Second independent level. */
    private final LevelLoop b=new LevelLoop(now::get);
    /** Logical trace for comparison. */
    private final List<String> trace=new ArrayList<>();


    /**
     * Submit one wake to the controlled queue.
     * @param loop scheduler to wake
     * @param name marker for one completed simulation
     */
    private void post(LevelLoop loop,String name) {
        loop.wake(pool::addLast,input->{ input.run(); trace.add(name); });
    }

    /** Revoke deferred work on disconnect or timeout without affecting a new command. */
    @Test void withdraw() {
        var connection=UUID.randomUUID();
        var lost=a.accept(connection,()->fail());
        now.set(LevelLoop.PERIOD);
        a.wake(pool::addLast,turn->a.defer(),batch->fail());
        pool.removeFirst().run();
        a.revoke(connection);
        assertTrue(lost.result().isCompletedExceptionally());
        var late=a.accept(connection,()->fail());
        assertThrows(IllegalStateException.class,()->a.await(late,0));
        assertTrue(late.result().isCompletedExceptionally());
        var resumed=a.accept(connection,()->trace.add("resumed"));
        now.addAndGet(LevelLoop.PERIOD);
        post(a,"A");
        pool.removeFirst().run();
        a.await(resumed,0);
        assertEquals(List.of("resumed","A"),trace);
    }

    /** A storage fence defers the complete admission without recording a step. */
    @Test void deferred() {
        var request=a.accept(UUID.randomUUID(),()->trace.add("ready"));
        now.set(LevelLoop.PERIOD);
        a.wake(pool::addLast,turn->a.defer(),batch->fail());
        pool.removeFirst().run();
        assertTrue(a.report().contains("Takt 0 Ausgesetzt 1"));
        assertFalse(request.result().isDone());
        now.addAndGet(LevelLoop.PERIOD);
        post(a,"A");
        pool.removeFirst().run();
        assertEquals(List.of("ready","A"),trace);
        assertTrue(request.result().isDone());
    }

    /**
     * Admit a full reader wave before the deadline. The writer must overtake the outer queue.
     * @throws Exception on interrupted coordination or missing progress
     */
    @Test @Tag("JADV-153") void burst() throws Exception {
        var inside=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var queued=new ArrayList<Thread>();
        var replies=new ArrayList<java.util.concurrent.FutureTask<Integer>>();
        try (var tasks=new ProbeTasks()) {
            var first=tasks.submit(()->a.view(()->{
                inside.countDown();
                try { assertTrue(release.await(10,TimeUnit.SECONDS)); }
                catch (InterruptedException stopped) { throw new AssertionError(stopped); }
                trace.add("first");
                return true;
            }));
            try {
                assertTrue(inside.await(2,TimeUnit.SECONDS));
                for (int i=0;i<20;i++) {
                    int id=i;
                    var reply=new java.util.concurrent.FutureTask<>(()->a.view(()->{
                        trace.add("view"+id);
                        return id;
                    }));
                    replies.add(reply);
                    var reader=Thread.ofVirtual().start(reply);
                    queued.add(reader);
                    ProbeTasks.until(()->reader.getState()==Thread.State.WAITING);
                }
                now.set(LevelLoop.PERIOD);
                post(a,"step");
                var worker=Thread.ofVirtual().start(pool.removeFirst());
                queued.add(worker);
                ProbeTasks.until(()->worker.getState()==Thread.State.WAITING);
                release.countDown();
                assertTrue(tasks.read(first));
                for (int i=0;i<replies.size();i++) assertEquals(i,tasks.read(replies.get(i)));
                assertTrue(worker.join(java.time.Duration.ofSeconds(2)));
                assertEquals(2,trace.indexOf("step"));
                assertEquals(22,trace.size());
            } finally {
                release.countDown();
                a.close();
                queued.forEach(Thread::interrupt);
            }
        }
    }

    /**
     * Even with one new deadline per dispatch, the oldest view gets a turn.
     * @throws Exception on prolonged starvation or an unexpected read failure
     */
    @Test void fairness() throws Exception {
        now.set(LevelLoop.PERIOD);
        a.wake(pool::addLast,input->{
            input.run();
            trace.add("turn");
            now.addAndGet(LevelLoop.PERIOD);
        });
        var result=new java.util.concurrent.FutureTask<>(()->a.view(()->List.copyOf(trace)));
        var reader=Thread.ofVirtual().start(result);
        try {
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while (reader.getState()!=Thread.State.WAITING && until-System.nanoTime()>0) Thread.sleep(1);
            assertEquals(Thread.State.WAITING,reader.getState());
            pool.removeFirst().run();
            assertEquals(1,pool.size());
            assertEquals(List.of("turn"),result.get(2,TimeUnit.SECONDS));
        } finally {
            a.close();
            reader.join(2000);
        }
    }

    /**
     * A two-connection pool must retain one free slot and release cancelled work.
     * @throws Exception on unexpected completion or unbounded waiting
     */
    @Test void revocation() throws Exception {
        var held=new CountDownLatch(1);
        var stopped=new CountDownLatch(1);
        try (var tasks=new ProbeTasks();var service=new SimulationWorkers(1,2)) {
            var cancelled=tasks.submit(()->assertThrows(IllegalStateException.class,()->service.prepare("old",()->{
                held.countDown();
                try { assertTrue(stopped.await(5,TimeUnit.SECONDS)); }
                catch (InterruptedException expected) { stopped.countDown(); }
                return ()->fail("Cancelled");
            })));
            assertTrue(held.await(2,TimeUnit.SECONDS));
            assertThrows(IllegalStateException.class,()->service.lookup("excess",()->0));
            service.cancel("old");
            assertNotNull(tasks.read(cancelled));
            assertTrue(stopped.await(2,TimeUnit.SECONDS));
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
            while (true) {
                try { assertTrue(service.lookup("new",()->true)); break; }
                catch (IllegalStateException pending) {
                    if (until-System.nanoTime()<=0) throw pending;
                    Thread.sleep(1);
                }
            }
        }
    }

    /** Time spent preparing the initial roster is not simulation debt. */
    @Test void preloaded() {
        now.set(20*LevelLoop.PERIOD);
        a.start();
        var input=a.accept(UUID.randomUUID(),()->trace.add("ready"));
        assertEquals(1,input.target());
        assertThrows(IllegalStateException.class,a::start);
        now.addAndGet(LevelLoop.PERIOD);
        post(a,"A");
        pool.removeFirst().run();
        assertEquals(List.of("ready","A"),trace);
    }

    /** At most two steps each per interval and no insertion into elapsed time. */
    @Test void delayed() {
        post(a,"A");
        assertTrue(pool.isEmpty());
        now.set(4*LevelLoop.PERIOD);
        var late=a.accept(UUID.randomUUID(),()->trace.add("late"));
        assertEquals(5,late.target());
        for (int i=0;i<20;i++) { post(a,"A"); post(b,"B"); }
        assertEquals(2,pool.size());
        while (!pool.isEmpty()) pool.removeFirst().run();
        assertEquals(List.of("A","B","A","B"),trace);
        assertFalse(late.result().isDone());
        now.addAndGet(LevelLoop.PERIOD);
        post(a,"A");
        while (!pool.isEmpty()) pool.removeFirst().run();
        assertFalse(late.result().isDone());
        now.addAndGet(LevelLoop.PERIOD);
        post(a,"A");
        pool.removeFirst().run();
        assertTrue(late.result().isDone());
        assertEquals("late",trace.get(6));
    }

    /**
     * Four waiting receipt reads leave a turn available and shutdown wakes their callers.
     * @throws Exception on unbounded wait or unexpected success
     */
    @Test void receipts() throws Exception {
        var held=new CountDownLatch(4);
        var release=new CountDownLatch(1);
        try (var tasks=new ProbeTasks()) {
            var service=new SimulationWorkers(1,6);
            var results=new ArrayList<java.util.concurrent.Future<IllegalStateException>>();
            try {
                for (int i=0;i<4;i++) results.add(tasks.submit(()->assertThrows(IllegalStateException.class,
                        ()->service.lookup(UUID.randomUUID().toString(),()->{
                            held.countDown();
                            try { return release.await(5,TimeUnit.SECONDS); }
                            catch (InterruptedException stopped) { throw new IllegalStateException(stopped); }
                        }))));
                assertTrue(held.await(3,TimeUnit.SECONDS));
                assertThrows(IllegalStateException.class,()->service.lookup("excess",()->0));
                var advanced=new CountDownLatch(1);
                now.set(LevelLoop.PERIOD);
                a.wake(service.getTurns(),input->{ input.run(); advanced.countDown(); });
                assertTrue(advanced.await(2,TimeUnit.SECONDS));
            } finally { service.close(); release.countDown(); }
            for (var result:results) assertNotNull(tasks.read(result));
            assertThrows(IllegalStateException.class,()->service.lookup("excess",()->0));
        }
    }

    /** A terminal settlement may clear scheduler pressure but cannot reopen a closed loop. */
    @Test @org.junit.jupiter.api.Tag("JADV-156") void terminalPause() {
        now.set(10*LevelLoop.PERIOD);
        post(a,"A");
        assertTrue(a.paused());
        a.settlePause();
        assertFalse(a.paused());
        a.close();
        a.settlePause();
        assertThrows(IllegalStateException.class,()->a.checkEntry(Worlds.Entry.RESERVED));
    }

    /** Retain the accepted order over suspension and defer input arriving inside a turn. */
    @Test void cutoff() {
        var first=a.accept(UUID.randomUUID(),()->{
            trace.add("first");
            a.accept(UUID.randomUUID(),()->trace.add("next"));
        });
        var second=a.accept(UUID.randomUUID(),()->trace.add("second"));
        assertTrue(first.sequence()<second.sequence());
        now.set(10*LevelLoop.PERIOD);
        post(a,"A");
        assertTrue(a.paused());
        assertThrows(IllegalStateException.class,()->a.accept(UUID.randomUUID(),()->fail()));
        assertFalse(first.result().isDone());
        now.addAndGet(LevelLoop.PERIOD);
        post(a,"A");
        assertFalse(a.paused());
        assertTrue(pool.isEmpty());
        for (int i=0;i<2;i++) {
            now.addAndGet(LevelLoop.PERIOD);
            post(a,"A");
            pool.removeFirst().run();
        }
        assertEquals(List.of("first","second","A","next","A"),trace);
        assertTrue(second.result().isDone());
    }

    /** Reject excess before admission. Retirement must not strand waiters or run an obsolete wake. */
    @Test void capacity() {
        var connection=UUID.randomUUID();
        var ticket=a.accept(connection,()->fail());
        assertThrows(IllegalStateException.class,()->a.accept(connection,()->fail()));
        for (int i=1;i<LevelLoop.CAPACITY;i++) a.accept(UUID.randomUUID(),()->fail());
        assertThrows(IllegalStateException.class,()->a.accept(UUID.randomUUID(),()->fail()));
        now.set(LevelLoop.PERIOD);
        post(a,"obsolete");
        a.close();
        assertTrue(ticket.result().isCompletedExceptionally());
        pool.removeFirst().run();
        assertTrue(trace.isEmpty());
        assertThrows(IllegalStateException.class,()->a.view(()->0));
    }

    /**
     * A held level must neither run twice nor delay a second worker. A due turn precedes its next view.
     * @throws Exception on a lost wake or worker timeout
     */
    @Test void independent() throws Exception {
        var held=new CountDownLatch(1);
        var resume=new CountDownLatch(1);
        var progressed=new CountDownLatch(1);
        now.set(LevelLoop.PERIOD);
        try (var service=new SimulationWorkers(2,6);var tasks=new ProbeTasks()) {
            try {
                a.wake(service.getTurns(),input->{
                    held.countDown();
                    try { assertTrue(resume.await(5,TimeUnit.SECONDS)); }
                    catch (InterruptedException stopped) { throw new AssertionError(stopped); }
                    input.run();
                    trace.add("A");
                });
                assertTrue(held.await(5,TimeUnit.SECONDS));
                var view=tasks.submit(()->a.view(()->List.copyOf(trace)));
                post(a,"duplicate");
                assertTrue(pool.isEmpty());
                b.wake(service.getTurns(),input->{ input.run(); progressed.countDown(); });
                assertTrue(progressed.await(5,TimeUnit.SECONDS));
                assertFalse(view.isDone());
                resume.countDown();
                assertEquals(List.of("A"),tasks.read(view));
            } finally { resume.countDown(); }
        }
    }
}
