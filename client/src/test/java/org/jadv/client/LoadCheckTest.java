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

    /** Long runs merge without retaining every observation or overflowing the rank product. */
    @Test void duration() {
        var series=new LoadTimes();
        assertEquals("none",series.report());
        assertThrows(IllegalArgumentException.class,()->series.add(-1));
        for (int i=0;i<576000;i++) series.add(i<570240?1_000_000:3_000_000);
        var all=new LoadTimes();
        for (int i=0;i<99;i++) all.addAll(series);
        assertEquals(57024000,all.size());
        assertEquals("ms p50 1.000 p95 1.000 p99 1.000 max 3.000",all.report());
        var extreme=new LoadTimes();
        for (int i=0;i<32769;i++) extreme.add(Long.MAX_VALUE);
        assertFalse(extreme.report().contains("-"));
    }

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
        var error=org.jadv.protocol.codec.AccountPacket.command(1,"error","","","","");
        var frame=org.jadv.protocol.codec.AccountPacket.command(2,"frame","","","","");
        var view=new org.jadv.protocol.message.Frame(1,java.util.List.of(),java.util.Map.of(),java.util.Map.of(),
                java.util.Set.of(),"walk","","");
        var payload=new org.jadv.protocol.sync.Updates().send(view,1,0);
        assertEquals(view,LoadCheck.requireFrame(frame.withPlay(payload)));
        assertThrows(AssertionError.class,()->LoadCheck.requireFrame(error.withPlay(payload)));
        assertThrows(AssertionError.class,()->LoadCheck.requireFrame(frame));
    }

    /** Missing requests and late final replies are separate losses in the delivered rate. */
    @Test void coverage() {
        long first=Long.MAX_VALUE-100;
        long ms=1_000_000;
        var full=new PollWindow(15);
        for (int i=0;i<300;i++) {
            long due=first+i*50*ms;
            full.start(first,due,due);
            full.reply(first,due,due+ms,due+2*ms,first+15000*ms);
        }
        var report=full.report(2,false);
        assertTrue(report.contains("missed=0 completed=300 late=0 polls/s=20.00 workload=FULL"));
        assertTrue(report.contains("dispatch=[ms p50 1.000"));
        assertTrue(report.contains("due=[ms p50 2.000"));
        assertThrows(AssertionError.class,()->full.start(first,first,first));
    }

    /** Either a single missed dispatch or a single late response invalidates full coverage. */
    @Test void reduced() {
        var window=new PollWindow(1);
        for (long due=0; due<950_000_000; due+=PollWindow.PERIOD) {
            window.start(0,due,due);
            window.reply(0,due,due,due+1,1_000_000_000);
        }
        assertTrue(window.report(1,false).contains("missed=1 completed=19 late=0 polls/s=19.00 workload=REDUCED"));
        window.start(0,950_000_000,950_000_000);
        window.reply(0,950_000_000,950_000_000,1_000_000_000,1_000_000_000);
        assertTrue(window.report(1,false).contains("missed=0 completed=19 late=1 polls/s=19.00 workload=REDUCED"));
    }

    /** Partition skipped deadlines without double counting a pause or the final response. */
    @Test void reasons() {
        var window=new PollWindow(1);
        long ms=1_000_000;
        window.start(0,100*ms,101*ms);
        window.disconnected(0,160*ms,410*ms);
        window.extra(0,470*ms);
        window.reply(0,100*ms,470*ms,550*ms,1000*ms);
        window.start(0,600*ms,600*ms);
        window.reply(0,600*ms,600*ms,1000*ms,1000*ms);
        String report=window.report(1,false);
        assertTrue(report.contains("missed=18 completed=1 late=1 polls/s=1.00 workload=REDUCED"),report);
        assertTrue(report.contains("pause=5 special=2 delayed=2 waiting=9 unfinished=0 errors=0"),report);
        var failure=new PollWindow(15);
        failure.start(0,0,0);
        assertTrue(failure.report(1,true).contains("unfinished=300 errors=1 dispatch=[none]"));
    }

    /** A slow foreground callback cannot extend the window by its cost every second. */
    @Test void visibleClock() {
        long second=TimeUnit.SECONDS.toNanos(1);
        long end=300*second;
        long elapsed=0;
        for (int i=0;i<300;i++) {
            elapsed=PollWindow.nextReading(elapsed,end)+second/5;
            assertEquals((i+1)*second+second/5,elapsed);
        }
        assertEquals(4*second,PollWindow.nextReading(3*second+1,end));
        assertEquals(end,PollWindow.nextReading(end-1,end));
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

    /** Reject a coordinate leak and require both sides of the visibility transition.
     * @throws InterruptedException on interrupted observation */
    @Test void positions() throws InterruptedException {
        var probe=new PartyProbe();
        var online=org.jadv.protocol.extension.Wizard.data("name","Guest6","state","Online","x",1,"y",1);
        var offline=org.jadv.protocol.extension.Wizard.data("name","Guest7","state","Getrennt");
        var leak=org.jadv.protocol.extension.Wizard.data("name","Guest7","state","Getrennt","x",1);
        var absent=java.util.List.of(online,offline);
        assertThrows(AssertionError.class,()->probe.check(absent,6));
        probe.observing(6);
        assertFalse(probe.needsCheck(7));
        assertTrue(probe.needsCheck(6));
        assertThrows(AssertionError.class,()->probe.check(java.util.List.of(online,leak),6));
        var stranger=org.jadv.protocol.extension.Wizard.data("name","Guest8","state","Getrennt");
        assertThrows(AssertionError.class,()->probe.check(java.util.List.of(online,stranger),6));
        assertThrows(AssertionError.class,()->probe.check(java.util.List.of(online,online),6));
        probe.check(absent,6);
        probe.awaitOffline();
        var back=org.jadv.protocol.extension.Wizard.data("name","Guest7","state","Online","x",2,"y",2);
        var partner=Thread.startVirtualThread(()->{
            long deadline=System.nanoTime()+1_000_000_000L;
            while (!probe.needsCheck(6) && System.nanoTime()-deadline<0) Thread.yield();
            probe.check(java.util.List.of(online,back),6);
        });
        probe.awaitReturn();
        partner.join(2000);
        probe.report(1);
    }

    /** A later failed participant must not wait on a long-running sibling. */
    @Test void firstFailure() {
        try (var group=new LoadTasks(5)) {
            var gate=new CountDownLatch(1);
            var failure=assertThrows(java.util.concurrent.ExecutionException.class,()->group.run(java.util.List.of(
                    ()->{ gate.await(); return null; },()->{ throw new AssertionError("broken participant"); })));
            assertEquals("broken participant",failure.getCause().getMessage());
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
