package org.jadv.server.simulation;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.jadv.server.booking.LedgerTurns;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.server.simulation.TurnBudget.Grade.*;
import static org.junit.jupiter.api.Assertions.*;

/** A one-second nearest-rank window with a controlled owner clock. */
@Tag("JADV-153")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class TurnBudgetTest {
    /** Each step has its own cost independent of elapsed windows. */
    private final TurnBudget budget=new TurnBudget();
    /** Next scheduled sample. */
    private long next;

    /** Generate a series of full seconds.
     * @param seconds number of windows
     * @param millis ordinary work per step in milliseconds, one outlier per twenty samples */
    private void sample(int seconds,int millis) {
        for (int i=0;i<seconds*20;i++) {
            budget.record(next,(i%20==1?49:millis)*1_000_000L,0);
            next+=LevelLoop.PERIOD;
        }
    }

    /** Even brief claims on consecutive turns must leave a window for a pending combat cost. */
    @Test void priority() {
        var gate=new LedgerTurns();
        var shot=new Ledger.Demand();
        long step=LevelLoop.PERIOD;
        for (int i=0;i<20;i++) {
            gate.admit(i*step,false);
            assertFalse(gate.due(shot,i*step,true));
            gate.finish(shot);
        }
        assertThrows(IllegalStateException.class,()->gate.admit(20*step,true));
        assertThrows(IllegalStateException.class,()->gate.admit(24*step,false));
        assertTrue(gate.due(shot,24*step,false));
        gate.reserve();
        gate.reserve();
        gate.release();
        assertThrows(IllegalStateException.class,()->gate.admit(26*step,false));
        gate.release();
        gate.admit(26*step,false);
    }

    /** Neither an earlier free refill nor a cancelled shot may harm another level. */
    @Test void competingWriters() {
        var gate=new LedgerTurns();
        var shot=new Ledger.Demand();
        var refill=new Ledger.Demand();
        long step=LevelLoop.PERIOD;
        for (int i=0;i<20;i++) {
            assertTrue(gate.due(refill,i*step,false));
            gate.finish(refill);
            gate.admit(i*step,false);
            assertFalse(gate.due(shot,i*step,true));
            gate.finish(shot);
        }
        assertTrue(gate.due(refill,20*step,false));
        gate.finish(refill);
        assertThrows(IllegalStateException.class,()->gate.admit(20*step,false));
        assertTrue(gate.due(shot,21*step,false));
        gate.finish(shot);
        gate.admit(22*step,false);
        assertFalse(gate.due(shot,23*step,true));
        gate.finish(shot);
        gate.finish(shot); // cancelled on the following turn
        gate.admit(1200*step,false);
        assertFalse(gate.due(refill,1201*step,true));
        gate.finish(refill);
        gate.retire(refill);
        gate.admit(2400*step,false);
    }

    /** The single slowest sample of twenty cannot change p95. */
    @Test void thresholds() {
        sample(4,35);
        assertEquals(NORMAL,budget.getGrade());
        assertTrue(budget.preload(5));
        assertFalse(budget.preload(4));
        sample(3,36);
        sample(1,36);
        assertEquals(REDUCED,budget.getGrade());
        assertFalse(budget.preload(5));
        assertTrue(budget.preload(10));
        sample(3,36);
        assertEquals(ESSENTIAL,budget.getGrade());
        assertFalse(budget.preload(10));
        sample(11,25);
        sample(10,24);
        assertEquals(ESSENTIAL,budget.getGrade());
        sample(1,24);
        assertEquals(REDUCED,budget.getGrade());
        sample(10,24);
        assertEquals(NORMAL,budget.getGrade());
    }

    /** Empty seconds break consecutive evidence. Rising backlog also triggers protection. */
    @Test void deficit() {
        sample(2,40);
        next+=1_000_000_000L;
        sample(2,40);
        sample(1,10);
        assertEquals(NORMAL,budget.getGrade());
        for (int gap=1;gap<=4;gap++) {
            budget.record(next,1,gap);
            next+=1_000_000_000L;
        }
        assertEquals(REDUCED,budget.getGrade());
    }

    /** The pressured activation continues admitted commands while shedding only optional work. */
    @Test void activation() {
        var clock=new AtomicLong();
        var busy=new LevelLoop(clock::get);
        var idle=new LevelLoop(clock::get);
        for (int i=1;i<=121;i++) {
            var ticket=busy.accept(new UUID(0,i),()->clock.addAndGet(36_000_000L));
            clock.set(i*LevelLoop.PERIOD);
            idle.wake(Runnable::run,Runnable::run);
            busy.wake(Runnable::run,Runnable::run);
            assertTrue(ticket.result().isDone());
            assertFalse(ticket.result().isCompletedExceptionally());
        }
        assertTrue(busy.report().contains("Laststufe ESSENTIAL"));
        assertTrue(busy.report().contains("Maximum bei Schritt ns 50000000"));
        assertTrue(idle.report().contains("Laststufe NORMAL"));
        assertFalse(busy.preload(130));
        assertFalse(busy.crowded());
        clock.set(125*LevelLoop.PERIOD);
        assertTrue(busy.crowded());
        assertThrows(IllegalArgumentException.class,()->busy.checkEntry(Worlds.Entry.NEW));
        assertDoesNotThrow(()->busy.checkEntry(Worlds.Entry.RESERVED));
        assertFalse(idle.crowded());
        assertFalse(busy.blocked());
        busy.wake(Runnable::run,Runnable::run);
        assertFalse(busy.crowded());
        busy.close();
        assertThrows(IllegalStateException.class,()->busy.checkEntry(Worlds.Entry.RESERVED));
    }
}
