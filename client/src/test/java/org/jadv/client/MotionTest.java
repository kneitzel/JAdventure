package org.jadv.client;

import org.jadv.protocol.Actor;
import org.jadv.protocol.Frame;
import org.jadv.protocol.Play;
import org.jadv.protocol.Point;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Irregular delivery must never extrapolate a hidden route. */
@Tag("JADV-137") @Tag("JADV-51")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class MotionTest {
    /** One or two simulation steps, then no further movement without a released endpoint. */
    @Test void bounded() {
        assertEquals(.05,Motion.interval(1));
        assertEquals(.1,Motion.interval(2));
        assertEquals(.1,Motion.interval(8));
        assertEquals(.5,Motion.fraction(.025,Motion.interval(1)));
        assertEquals(.25,Motion.fraction(.025,Motion.interval(2)));
        assertEquals(1,Motion.fraction(.6,Motion.interval(2)));
        var start=new Actor("Max",1,2,0,"walk",0,Set.of(),null);
        assertTrue(Motion.jump(start,new Actor("Max",1,5,0,"idle",0,Set.of(),null)));
        assertFalse(Motion.jump(start,start));
    }

    /** A new walk between polls can have the same name but a fresh phase. */
    @Test @Tag("JADV-149") void interruption() {
        var first=new Actor("Max",1,2,0,"walk",1,Set.of(),null);
        var next=new Actor("Max",1,2,0,"walk",1.1,Set.of(),null);
        var restart=new Actor("Max",1,2,0,"walk",.05,Set.of(),null);
        assertEquals(1.05,Motion.phase(first,next,.5));
        assertEquals(1.1,Motion.phase(first,next,5));
        assertEquals(.05,Motion.phase(next,restart,0));
    }

    /**
     * Make a reconstructed view with an independent animation clock.
     * @param sequence approved view number
     * @param base preceding view number or zero on replacement
     * @param tick confirmed simulation step
     * @param actors observations in the new display order
     * @return personal release without terrain or possessions
     */
    private static Play release(long sequence, long base, long tick, Actor... actors) {
        var frame = new Frame(sequence, List.of(actors), Map.of(), Map.of(), Set.of(), "walk", "", "");
        return new Play(null, frame, sequence, base, List.of(), true, true, tick, null, null,
                null, null, null, null, null, List.of());
    }

    /** Preserve each namesake's identity through a reorder, a turn and a new observation. */
    @Test @Tag("JADV-149") void orderedObservations() {
        var movement = new Movement();
        var first = new Actor("Guard", 3, 5, 350, "walk", .5, Set.of("shield"), null, 3, 1);
        var second = new Actor("Guard", 4, 6, 90, "walk", .3, Set.of(), null, 0, 0, 7);
        movement.sample(release(1, 0, 10, first, second), 0);
        var turned = new Actor("Guard", 3.2, 4.8, 10, "walk", .6, Set.of(), null, 3, -1);
        var stopped = new Actor("Guard", 4, 6, 90, "idle", 0, Set.of(), null, 0, 0, 7);
        var next = release(2, 1, 12, stopped, turned);
        var start = movement.sample(next, 100_000_000);
        assertEquals(stopped, start.getFirst());
        assertEquals(3, start.getLast().x());
        assertEquals(Set.of(), start.getLast().equipped());
        assertEquals(-1, start.getLast().attitude());
        var mid = movement.sample(next, 150_000_000);
        assertEquals(stopped, mid.getFirst());
        assertEquals(3.1, mid.getLast().x(), 1e-10);
        assertEquals(4.9, mid.getLast().y(), 1e-10);
        assertEquals(360, mid.getLast().heading());
        assertEquals(.55, mid.getLast().elapsed(), 1e-10);
        assertEquals(List.of(stopped, turned), movement.sample(next, 200_000_000));
        assertEquals(List.of(stopped, turned), movement.sample(next, 5_000_000_000L));
        var replacement = new Actor("Guard", 3.1, 4.7, 0, "walk", 0, Set.of(), null, 5, 1);
        var changed = release(3, 2, 13, replacement);
        assertEquals(List.of(replacement), movement.sample(changed, 5_100_000_000L));
    }

    /** An interrupt replaces the segment immediately and never draws toward the remote goal. */
    @Test @Tag("JADV-152") void redirectAndStop() {
        var movement = new Movement();
        var first = new Actor("Ria", 3, 5, 90, "walk", .5, Set.of(), new Point(4000, 5));
        var second = new Actor("Ria", 3.2, 5, 90, "walk", .55, Set.of(), first.target());
        var next = release(2, 1, 5, second);
        movement.sample(release(1, 0, 4, first), 0);
        movement.sample(next, 10_000_000);
        assertEquals(3.1, movement.sample(next, 35_000_000).getFirst().x(), 1e-10);
        var turn = new Actor("Ria", 3.2, 5.2, 180, "run", 0, Set.of(), new Point(3.2, 30));
        var redirected = release(3, 2, 6, turn);
        var resumed = movement.sample(redirected, 36_000_000).getFirst();
        assertEquals(turn.target(), resumed.target());
        assertEquals("run", resumed.action());
        assertEquals(0, resumed.elapsed());
        var half = movement.sample(redirected, 61_000_000).getFirst();
        assertEquals(3.2, half.x());
        assertEquals(5.1, half.y(), 1e-10);
        var idle = new Actor("Ria", 3.2, 5.2, 180, "idle", 0, Set.of(), null);
        var stop = release(4, 3, 7, idle);
        assertEquals(List.of(idle), movement.sample(stop, 62_000_000));
        assertEquals(List.of(idle), movement.sample(stop, 1_000_000_000));
        assertEquals(List.of(second), next.frame().actors());
    }

    /** A short teleport can be inside the normal distance limit but must never drift. */
    @Test @Tag("JADV-152") void shortTeleport() {
        var movement = new Movement();
        var first = new Actor("Ria", 1, 1, 0, "walk", .1, Set.of(), null);
        var moved = new Actor("Ria", 1, 1.1, 0, "idle", 0, Set.of(), null);
        movement.sample(release(1, 0, 1, first), 0);
        var frame = new Frame(2, List.of(moved), Map.of(), Map.of(), Set.of(), "walk", "Versetzt", "");
        var next = new Play(null, frame, 2, 1, List.of(), true, true, 2, null, null,
                null, null, null, null, null, List.of());
        assertEquals(List.of(moved), movement.sample(next, 50_000_000));
    }

    /** Skip interpolation on a fresh baseline, missing sample, jump or clock correction. */
    @Test @Tag("JADV-149") void discontinuities() {
        var movement = new Movement();
        var first = new Actor("Ria", 1, 1, 0, "walk", .1, Set.of(), null);
        var next = new Actor("Ria", 1, 1.1, 0, "walk", .15, Set.of(), null);
        var far = new Actor("Ria", 1, 6, 0, "walk", .2, Set.of(), null);
        for (var play : List.of(release(1, 0, 1, first), release(2, 0, 2, next),
                release(3, 2, 3, far), release(4, 3, 4, next), release(5, 4, 4, first),
                release(6, 5, 7, next), release(8, 7, 8, first))) {
            long now = play.sequence() * 50_000_000;
            assertEquals(play.frame().actors(), movement.sample(play, now));
            assertEquals(play.frame().actors(), movement.sample(play, now + 20_000_000));
        }
    }
}
