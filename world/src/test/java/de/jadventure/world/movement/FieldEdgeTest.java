package de.jadventure.world.movement;

import de.jadventure.world.perception.Knowledge;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.Editions;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.map.Visibility;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.MapData;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Grid-edge movement and sight, including observation next to the 32 m page boundary. */
@Tag("JADV-164")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class FieldEdgeTest {
    /** Left side of the one-metre corridor. */
    private static final FieldEdge LEFT = new FieldEdge("left",31,20,1,"straight-wall",true,true);
    /** Right side of the corridor exactly on the page boundary. */
    private static final FieldEdge RIGHT = new FieldEdge("right",32,20,1,"straight-wall",true,true);
    /** Open exit through the continuation of that same boundary. */
    private static final FieldEdge OPEN = new FieldEdge("open",32,21,1,"passage",false,false);
    /** North end of the corridor turning onto the next grid edge. */
    private static final FieldEdge CORNER = new FieldEdge("corner",32,22,0,"wall-corner",true,true);
    /** Piece behind the north wall for the personal projection. */
    private static final FieldEdge HIDDEN = new FieldEdge("hidden",31,23,0,"banner",false,false);

    /**
     * @param edges authored placements
     * @return test geometry with walkable tiles under the edge models
     */
    private static MapData layout(List<FieldEdge> edges) {
        return new MapData(64,40,List.of(),Collections.nCopies(40,"g".repeat(64)),edges);
    }

    /** Test two-sided swept movement, open passage, along-wall travel and exact corner cover. */
    @Test void corridor() {
        var terrain = new Editions(layout(List.of(LEFT,RIGHT,OPEN,CORNER)));
        var nav = new Navigation(terrain,Game.PLAYER_RADIUS,List.of());
        var hall = new Point(31.5,20.5);
        var outside = new Point(32.5,20.5);
        assertTrue(nav.canMove(hall,hall));
        assertTrue(nav.canMove(outside,outside));
        assertFalse(nav.canMove(hall,new Point(30.5,20.5)));
        assertFalse(nav.canMove(hall,outside));
        assertFalse(nav.canMove(outside,hall));
        assertFalse(nav.reached(hall,outside,2));
        var exit = new Point(31.5,21.5);
        assertTrue(nav.canMove(hall,exit));
        assertTrue(nav.canMove(exit,new Point(32.5,21.5)));
        assertTrue(nav.canMove(new Point(32.5,21.5),new Point(32.5,22.5)));
        assertFalse(nav.canMove(exit,new Point(32.5,22.5)));
        assertFalse(Visibility.clear(terrain,hall,outside,false));
        assertTrue(Visibility.clear(terrain,exit,new Point(32.5,21.5),false));
        assertFalse(Visibility.clear(terrain,exit,new Point(32.5,22.5),false));
        assertFalse(new Navigation(terrain.newInstance(),Game.PLAYER_RADIUS,List.of()).canMove(hall,outside));

        var old = new Editions(layout(List.of()));
        assertTrue(new Navigation(old,Game.PLAYER_RADIUS,List.of()).canMove(hall,outside));
        assertTrue(Visibility.clear(old,hall,outside,false));
    }

    /** Only personally observed edges reach the wire projection, including after a withdrawal. */
    @Test void personalEdges() {
        var map = new Editions(layout(List.of(LEFT,RIGHT,OPEN,CORNER,HIDDEN)));
        var visitor = new Knowledge(Map.of());
        visitor.observe(map,new Point(31.5,20.5),new Sight(20));
        var live = visitor.window(0,0);
        assertTrue(live.edges().contains(RIGHT));
        assertFalse(live.edges().contains(HIDDEN));
        assertTrue(live.live(31,20));
        assertFalse(live.live(32,20));

        var observer = new Knowledge(Map.of());
        observer.observe(map,new Point(31.5,23.5),new Sight(20));
        assertTrue(observer.window(0,0).edges().contains(HIDDEN));
        assertFalse(visitor.share(observer,live,true).edges().contains(HIDDEN));

        visitor.observe(map,new Point(31.5,20.5),Sight.BLIND);
        assertTrue(visitor.window(0,0).edges().isEmpty());
        assertTrue(visitor.window(0,0).remembered(20*96+31));
    }

    /** A correction cannot skip the closed door even where an ordinary detour exists. */
    @Test @Tag("JADV-188") void correctionKeepsClosedDoorAndZone() {
        var door=new FieldEdge("room",32,20,1,"door",true,true);
        var closed=new Navigation(layout(List.of(door)),.4,List.of());
        var open=new Navigation(layout(List.of()),.4,List.of());
        var start=new Point(31,20.5);
        var goal=new Point(33.5,20.5);
        java.util.function.Predicate<Point> doorway=p->p.x()>32.4 && p.y()==20.5;
        assertFalse(closed.route(start,goal,0).isEmpty());
        assertNull(closed.correction(start,goal,closed,SettlementProtection.NONE,doorway));
        assertEquals(goal,open.correction(start,goal,open,SettlementProtection.NONE,doorway));
        var boundary=new SettlementProtection() {
            @Override public boolean contains(Point point) { return point.x()>=32; }
            @Override public boolean crosses(Point from,Point to,double radius) {
                return Math.max(from.x(),to.x())+radius>=32;
            }
        };
        assertNull(open.correction(start,goal,open,boundary,doorway));
        assertNull(open.correction(start,new Point(64,20.5),open,SettlementProtection.NONE,p->p.x()>=64));
    }

    /** Remember position across loss of sight and discard it after observing the replacement. */
    @Test void previousDoor() {
        var door = new FieldEdge("room",32,20,1,"door",true,true);
        Point eye = new Point(31.5,20.5);
        var map = layout(List.of(door));
        var visitor = new Knowledge(Map.of());
        visitor.observe(map,eye,new Sight(10));
        assertEquals(List.of(door),visitor.window(0,0).edges());
        assertTrue(visitor.window(0,0).rememberedDoors().isEmpty());
        visitor.observe(map,eye,Sight.BLIND);
        var captured = visitor.doorChanges();
        assertEquals(door.segments(),captured);
        assertEquals(captured,visitor.window(0,0).rememberedDoors());
        assertTrue(visitor.window(0,0).edges().isEmpty());
        var reopened = new Knowledge(Map.of());
        reopened.restoreDoors(captured);
        reopened.observe(map,eye,Sight.BLIND);
        assertNull(reopened.doorChanges());
        assertEquals(captured,reopened.window(0,0).rememberedDoors());
        reopened.observe(layout(List.of()),eye,new Sight(10));
        assertTrue(reopened.window(0,0).rememberedDoors().isEmpty());
        assertEquals(List.of(),reopened.doorChanges());
    }

    /** A structural edge may have a visual attachment, while duplicate IDs or walls are rejected. */
    @Test void validation() {
        assertDoesNotThrow(() -> layout(List.of(RIGHT,
                new FieldEdge("trim",32,20,1,"torch-holder",false,false))));
        assertThrows(IllegalArgumentException.class, () -> layout(List.of(LEFT,LEFT)));
        assertThrows(IllegalArgumentException.class, () -> layout(List.of(RIGHT,
                new FieldEdge("overlap",32,21,3,"passage",false,false))));
        assertThrows(IllegalArgumentException.class, () -> layout(List.of(
                new FieldEdge("outside",0,0,0,"wall-corner",true,true))));
        assertThrows(IllegalArgumentException.class, () ->
                new FieldEdge("blocked-open",32,21,1,"passage",true,false));
    }
}
