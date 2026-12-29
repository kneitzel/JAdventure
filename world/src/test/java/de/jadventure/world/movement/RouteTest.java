package de.jadventure.world.movement;

import de.jadventure.world.perception.Knowledge;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.ChunkMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The same personally confirmed ground must yield the same private route. */
@Tag("JADV-152")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class RouteTest {
    /** Observer before the crossing enters sight. */
    private static final Point START=new Point(8.5,15.5);
    /** Middle of the initially concealed bridge. */
    private static final Point BRIDGE=new Point(64.5,15.5);

    /** Plan without consulting current remote terrain.
     * @param memory personal fixed symbols
     * @param map level geometry
     * @return first permitted section of the trip */
    private RouteSearch.Result preview(Knowledge memory,Terrain map) {
        var navigation=new Navigation(memory.routeMap(map),.43,List.of());
        var result=new RouteSearch(navigation).plan(START,BRIDGE,0);
        Point previous=START;
        for (var point:result.points()) {
            assertTrue(navigation.canMove(previous,point));
            assertTrue(Navigation.distance(previous,point)<=RouteSearch.SECTION+1e-8);
            previous=point;
        }
        return result;
    }

    /** Compare every planned waypoint before and after the crossing is discovered. */
    @Test void bridges() {
        var paths=new ArrayList<List<Point>>();
        for (boolean open:List.of(true,false)) {
            var map=new ChunkMap(128,8,(x,y)->x!=64?'g':open?'=':'~');
            var memory=new Knowledge(Map.of());
            memory.observe(map,START,new Sight(100));
            assertEquals('?',memory.known(64,15));
            var first=preview(memory,map);
            assertEquals(RouteSearch.Outcome.SECTION,first.outcome());
            assertTrue(first.points().getLast().x()<39);
            paths.add(List.copyOf(first.points()));
            var donor=new Knowledge(Map.of());
            donor.observe(map,new Point(60.5,15.5),new Sight(100));
            var own=memory.window(0,0);
            var shared=memory.share(donor,own,false);
            int index=15*96+64;
            assertEquals(open?'=':'~',shared.cells().charAt(index));
            assertEquals('?',memory.window(0,0).cells().charAt(index));
            assertEquals('?',new Knowledge(memory.changes()).known(64,15));
            assertEquals(paths.getLast(),List.copyOf(preview(memory,map).points()));
            memory.observe(map,new Point(60.5,15.5),new Sight(100));
            assertEquals(open?RouteSearch.Outcome.SECTION:RouteSearch.Outcome.BLOCKED,preview(memory,map).outcome());
        }
        assertEquals(paths.getFirst(),paths.getLast());
    }

    /** A known detour wins over a straight line through an unobserved cell. */
    @Test void around() {
        var map=new ChunkMap(128,8,(x,y)->'g');
        var cells="g".repeat(1024).toCharArray();
        cells[15*32+11]='?';
        var memory=new Knowledge(Map.of(0,new String(cells)));
        var navigation=new Navigation(memory.routeMap(map),.43,List.of());
        var goal=new Point(15.5,15.5);
        var route=new RouteSearch(navigation).plan(START,goal,0);
        assertEquals(RouteSearch.Outcome.GOAL,route.outcome());
        assertEquals(goal,route.points().getLast());
        assertTrue(route.points().size()>1);
        assertFalse(navigation.canMove(START,goal));
        assertEquals('?',memory.known(11,15));
    }

    /** The same narrow opening admits a small body, but the larger body needs a detour. */
    @Test void width() {
        var map=new ChunkMap(128,8,(x,y)->x==14 && y!=15 && y<19?'~':'g');
        var goal=new Point(19.5,15.5);
        for (double radius:new double[]{.3,.65}) {
            var nav=new Navigation(map,radius,List.of());
            var route=new RouteSearch(nav).plan(START,goal,0);
            assertEquals(RouteSearch.Outcome.GOAL,route.outcome());
            assertEquals(radius<.5,route.points().size()==1);
            Point here=START;
            for (var next:route.points()) {
                assertTrue(nav.canMove(here,next));
                here=next;
            }
            assertEquals(goal,here);
            if (radius>.5) assertTrue(route.points().stream().anyMatch(p->p.y()>19.5));
        }
    }

    /** Ignore a newly revealed lateral obstacle but invalidate a touched square. */
    @Test void lateral() {
        var obstruction=new int[]{-1};
        var terrain=new ChunkMap(128,8,(x,y)->x==14 && y==obstruction[0]?'~':'g');
        var memory=new Knowledge(Map.of());
        var sight=new Sight(100);
        memory.observe(terrain,START,sight);
        memory.watch(START,new Point(20.5,15.5),.65);
        long version=memory.barriers();
        obstruction[0]=23;
        terrain.invalidate();
        memory.observe(terrain,START,sight);
        assertEquals('~',memory.known(14,23));
        assertEquals(version,memory.barriers());
        obstruction[0]=16;
        terrain.invalidate();
        memory.observe(terrain,START,sight);
        assertEquals(version+1,memory.barriers());
    }

    /** Resource exhaustion is distinct from an invalid endpoint. */
    @Test void limits() {
        var map=new ChunkMap(128,8,(x,y)->x==14?'~':'g');
        var nav=new Navigation(map,.43,List.of());
        var goal=new Point(18,15);
        var exhausted=new RouteSearch(nav).local(START,goal,2);
        assertEquals(RouteSearch.Outcome.BUDGET,exhausted.outcome());
        assertEquals(2,exhausted.nodes());
        assertTrue(exhausted.points().isEmpty());
        var blocked=new RouteSearch(nav).plan(START,new Point(14.5,15),0);
        assertEquals(RouteSearch.Outcome.BLOCKED,blocked.outcome());
        var full=new RouteSearch(nav).plan(START,goal,0);
        assertTrue(full.nodes()<=Navigation.SEARCH_LIMIT);
        assertTrue(full.probes()<=RouteSearch.PROBES);
        assertTrue(full.points().isEmpty());
    }
}
