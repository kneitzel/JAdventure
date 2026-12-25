package de.jadventure.world;

import java.util.Map;
import org.jadv.protocol.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Personal exploration independent of any camera. */
@Tag("JADV-57")
final class KnowledgeTest {
    /** Created by JUnit. */
    KnowledgeTest() {}

    /** A distant change cannot rewrite the remembered bridge even on another device. */
    @Test void bridge() {
        var bridge=new char[]{'='};
        var terrain=new ChunkMap(256,16,(x,y)->x==64?(y==15?bridge[0]:'~'):'g');
        var sight=new Sight(100);
        var knowledge=new Knowledge(Map.of());
        var bank=new Point(62.5,15.5);
        var village=new Point(15.5,15.5);
        int index=15*96+64;
        knowledge.observe(terrain,village,sight);
        assertEquals('?',knowledge.window(0,0).cells().charAt(index));
        knowledge.observe(terrain,bank,sight);
        assertEquals('=',knowledge.window(0,0).cells().charAt(index));
        assertFalse(knowledge.window(0,0).remembered(index));
        knowledge.observe(terrain,village,sight);
        var pages=knowledge.changes();
        knowledge.saved();
        assertTrue(knowledge.changes().isEmpty());
        bridge[0]='~';
        terrain.invalidate();
        knowledge.observe(terrain,village,sight);
        assertTrue(knowledge.changes().isEmpty());
        var fresh=new Knowledge(pages);
        fresh.observe(terrain,village,sight);
        var view=fresh.window(0,0);
        assertEquals('=',view.cells().charAt(index));
        assertTrue(view.remembered(index));
        assertSame(view,fresh.window(0,0));
        assertEquals("?".repeat(9216),fresh.window(160,160).cells());
        assertTrue(fresh.changes().isEmpty());
        var sibling=new Knowledge(Map.of());
        sibling.observe(terrain,village,sight);
        assertEquals('?',sibling.known(64,15));
        fresh.observe(terrain,bank,sight);
        assertEquals('~',fresh.known(64,15));
        assertTrue(fresh.current(64,15));
        assertFalse(fresh.current(64,Integer.MAX_VALUE));
        assertFalse(fresh.window(0,0).remembered(index));
        assertEquals('=',knowledge.known(64,15));
    }

    /** The wall may be learned, the cell behind it cannot. */
    @Test void cover() {
        var terrain=new ChunkMap(128,4,(x,y)->x==31?'#':x==32?'d':'g');
        assertEquals(128,terrain.height());
        assertTrue(terrain.opaque(31,30));
        assertFalse(terrain.opaque(32,30));
        var map=new Knowledge(Map.of());
        map.observe(terrain,new Point(30.5,30.5),new Sight(100));
        assertEquals('#',map.known(31,30));
        assertEquals('?',map.known(32,30));
        assertFalse(map.window(0,0).cells().contains("d"));
        assertThrows(IllegalArgumentException.class,()->new Knowledge(Map.of(0,"#")));
    }

    /** Removing observed barriers invalidates routing and negative positions never alias pages. */
    @Test void opening() {
        var wall=new char[]{'#'};
        var map=new ChunkMap(64,64,(x,y)->x==17 && y==16?wall[0]:'g');
        var memory=new Knowledge(Map.of());
        var eye=new Point(16,16);
        memory.observe(map,eye,new Sight(100));
        assertEquals('?',memory.known(-1,0));
        assertEquals('?',memory.known(-1,1));
        long old=memory.barriers();
        wall[0]='g';
        map.invalidate();
        memory.observe(map,eye,new Sight(100));
        assertTrue(memory.barriers()>old);
    }

    /** A remote revision cannot replace known circles with extra blocked squares. */
    @Test void circles() {
        var terrain=new Editions(org.jadv.protocol.Game.meadow());
        var fixture=terrain.obstacles().getFirst();
        var knowledge=new Knowledge(Map.of());
        knowledge.observe(terrain,new Point(fixture.x(),fixture.y()),new Sight(100));
        var first=knowledge.routeMap(terrain);
        assertTrue(first.obstacles().contains(fixture));
        terrain.publish(terrain.prepare(GroundDraft.Target.INSTANCE,0,
                java.util.List.of(new GroundDraft.Cell(0,0,'w')),0,java.util.UUID.randomUUID(),1,"Weg"));
        var next=knowledge.routeMap(terrain);
        assertEquals(first.obstacles(),next.obstacles());
        assertEquals('g',next.cell(fixture.x(),fixture.y()));
        int x=(int)fixture.x(),y=(int)fixture.y();
        terrain.publish(terrain.prepare(GroundDraft.Target.INSTANCE,1,
                java.util.List.of(new GroundDraft.Cell(x,y,'~')),0,java.util.UUID.randomUUID(),2,"Sperre"));
        assertEquals('g',knowledge.routeMap(terrain).cell(x,y));
        knowledge.observe(terrain,new Point(x+.5,y+.5),new Sight(100));
        assertEquals('~',knowledge.routeMap(terrain).cell(x,y));
        assertEquals('~',new Knowledge(knowledge.changes()).routeMap(terrain).cell(x,y));
    }

    /** The front of a large rock is discovered without revealing the cell behind it. */
    @Test void nearFace() {
        var terrain=new org.jadv.protocol.MapData(8,8,java.util.List.of(
                new org.jadv.protocol.Obstacle("rock",3.5,2.5,1.3)),java.util.List.of());
        var map=new Knowledge(Map.of());
        map.observe(terrain,new Point(.5,2.5),new Sight(100));
        assertEquals('?',map.known(3,2));
        assertEquals('#',map.window(0,0).cells().charAt(2*org.jadv.protocol.Patch.SIDE+2));
        assertEquals(terrain.obstacles(),map.routeMap(terrain).obstacles());
        assertEquals(terrain.obstacles(),new Knowledge(map.changes()).routeMap(terrain).obstacles());
    }

    /** First sight of a rock on grass changes the route revision once. */
    @Test void grassFixture() {
        var terrain=new org.jadv.protocol.Terrain() {
            @Override public int width() { return 64; }
            @Override public int height() { return 64; }
            @Override public char cell(double x,double y) { return 'g'; }
            @Override public java.util.List<org.jadv.protocol.Obstacle> obstacles() {
                return java.util.List.of(new org.jadv.protocol.Obstacle("rock",14.5,12.5,.4));
            }
        };
        var map=new Knowledge(Map.of());
        assertTrue(map.routeMap(terrain).obstacles().isEmpty());
        map.observe(terrain,new Point(14.5,13.5),new Sight(100));
        assertEquals(1,map.barriers());
        assertEquals(1,map.routeMap(terrain).obstacles().size());
        map.observe(terrain,new Point(15.5,13.5),new Sight(100));
        assertEquals(1,map.barriers());
    }
}
