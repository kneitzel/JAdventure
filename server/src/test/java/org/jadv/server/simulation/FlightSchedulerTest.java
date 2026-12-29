package org.jadv.server.simulation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Use the production cutoff and movement queues with a deterministic monotonic clock. */
@Tag("JADV-190")
final class FlightSchedulerTest {
    /** The source finishes exactly one turn before the coordinator publishes and books the crossing. */
    @Test void sourceEffectsAndClaimsBeforeCrossing() {
        var clock=new AtomicLong();
        var source=new LevelLoop(clock::get);
        var workers=new ArrayDeque<Runnable>();
        var decisions=new Movements();
        var trace=new ArrayList<String>();
        var traveller=UUID.randomUUID();
        source.accept(traveller,()->trace.add("intentions"));
        var travel=decisions.submitCrossing(source,traveller,()->trace.add("crossing"));
        assertThrows(IllegalStateException.class,()->source.accept(traveller,()->trace.add("late")));

        clock.set(2*LevelLoop.PERIOD);
        decisions.applyCrossings(true);
        assertFalse(travel.isDone());
        source.wake(workers::add,inputs->{
            inputs.run();
            trace.add("effects");
        });
        workers.removeFirst().run();
        assertTrue(workers.isEmpty());
        assertEquals(List.of("intentions","effects"),trace);
        assertFalse(travel.isDone());
        assertThrows(IllegalStateException.class,()->source.accept(traveller,()->trace.add("late")));

        decisions.applyCrossings(false);
        assertFalse(travel.isDone());
        trace.add("claims");
        decisions.applyCrossings(true);
        assertTrue(Movements.await(travel));
        assertEquals(List.of("intentions","effects","claims","crossing"),trace);
        source.wake(workers::add,inputs->{ inputs.run(); trace.add("next"); });
        workers.removeFirst().run();
        assertEquals("next",trace.getLast());
    }

    /** A revoked source or a caller timeout releases the future-turn fence with no booking. */
    @Test void rejectedAndCancelledTravelDoNotHoldTheSource() {
        var clock=new AtomicLong();
        var source=new LevelLoop(clock::get);
        var workers=new ArrayDeque<Runnable>();
        var decisions=new Movements();
        UUID disconnected=UUID.randomUUID();
        var rejected=decisions.submitCrossing(source,disconnected,()->{ throw new AssertionError("booked"); });
        var abandoned=decisions.submitCrossing(source,UUID.randomUUID(),()->{ throw new AssertionError("booked"); });
        assertTrue(abandoned.cancel(false));
        source.revoke(disconnected);
        decisions.applyCrossings(true);
        assertThrows(IllegalStateException.class,()->Movements.await(rejected));
        assertEquals(0,decisions.size());

        var trace=new ArrayList<Integer>();
        clock.set(2*LevelLoop.PERIOD);
        source.wake(workers::add,inputs->{ inputs.run(); trace.add(1); });
        workers.removeFirst().run();
        workers.removeFirst().run();
        assertEquals(List.of(1,1),trace);
    }
}
