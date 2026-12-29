package de.jadventure.world.movement;

import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.terrain.ChunkMap;
import java.util.List;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.MapData;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises swept collisions and the independently testable grid planner. */
@Tag("JADV-09")
@Tag("JADV-12")
final class NavigationTest {
    /** Creates one isolated test fixture. */
    NavigationTest() {}

    /** Reject high-speed crossings and narrow diagonal gaps even when the endpoints are clear. */
    @Test void sweepAndBodyWidthMatter() {
        var terrain = new MapData(6, 6, List.of(
                new Obstacle("rock", 2, 4, 1.1), new Obstacle("rock", 4, 2, 1.1)),
                List.of());
        Point from = new Point(1,1);
        Point to = new Point(5,5);
        var wide = new Navigation(terrain, .43, List.of());
        assertTrue(wide.canMove(from, from));
        assertTrue(wide.canMove(to, to));
        assertFalse(wide.canMove(from, to));
        assertTrue(new Navigation(terrain, .2, List.of()).canMove(from, to));
        assertFalse(Navigation.separated(-10, 0, 10, 0, .8));
        assertTrue(Navigation.separated(-10, 1, 10, 1, .8));
        assertFalse(wide.canMove(from, new Point(.42, 2)));
        assertFalse(wide.canMove(from, new Point(Double.NaN, 2)));
    }

    /** The map supports each item from both spawns without crossing obstacles. */
    @Test @Tag("JADV-08") void allFivePickupsHaveSafeApproaches() {
        var path = new Navigation(Game.meadow(), Game.PLAYER_RADIUS, List.of());
        for (String name : List.of("Robin", "Mira")) {
            for (Point item : ItemSpawn.defaults().values().stream().map(ItemSpawn::position).toList()) {
                Point current = LevelDefinition.meadow(ItemSpawn.defaults()).starts().get(name);
                for (Point next : path.route(current, item, Game.REACH)) {
                    assertTrue(path.canMove(current, next));
                    current = next;
                }
                assertTrue(path.reached(current, item, Game.REACH));
            }
        }
        var acrossPond = path.route(new Point(18, 10), new Point(27, 10), 0);
        assertTrue(acrossPond.size() > 1);
        assertEquals(new Point(27, 10), acrossPond.getLast());
    }

    /** An occupied destination can still be collected nearby, but a wall blocks reaching through it. */
    @Test @Tag("JADV-14") void stopOnAccessibleSide() {
        var map = new MapData(10, 10, List.of(new Obstacle("wall", 6, 5, .5)), List.of());
        var planner = new Navigation(map, .43, List.of(new Obstacle("player", 6.6, 5, .43)));
        var item = new Point(6.6, 5);
        var here = new Point(5, 5);
        assertFalse(planner.reached(here, item, Game.REACH));
        assertTrue(planner.route(here, item, 0).isEmpty());
        var detour = planner.route(here, item, Game.REACH);
        assertFalse(detour.isEmpty());
        assertTrue(planner.reached(detour.getLast(), item, Game.REACH));
    }

    /** A chain of contiguous obstacles across the entire map permits no route. */
    @Test void impenetrableBarrier() {
        var barrier = new MapData(10, 4, List.of(new Obstacle("pond", 5, 2, 2)), List.of());
        var map = new Navigation(barrier, Game.PLAYER_RADIUS, List.of());
        assertTrue(map.route(new Point(1, 2), new Point(9, 2), 0).isEmpty());
    }

    /** An open long segment does not need a search near its destination. */
    @Test void distant() {
        var planner=new Navigation(new ChunkMap(4096,32,(x,y)->'g'),.3,List.of());
        var target=new Point(4050,15);
        assertEquals(List.of(target),List.copyOf(planner.route(new Point(1,15),target,0)));
    }
}
