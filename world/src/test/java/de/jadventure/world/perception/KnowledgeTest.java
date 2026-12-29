package de.jadventure.world.perception;

import com.google.protobuf.ByteString;
import de.jadventure.world.content.level.AuthoredArea;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.ChunkMap;
import de.jadventure.world.terrain.ChunkMapTest;
import de.jadventure.world.terrain.Editions;
import de.jadventure.world.terrain.GroundDraft;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.sync.TerrainSurvey;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.MapData;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Scenery;
import org.jadv.protocol.terrain.Terrain;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Personal exploration independent of any camera. */
@Tag("JADV-57")
final class KnowledgeTest {
    /** Created by JUnit. */
    KnowledgeTest() {}

    /** Coverage at an edge of a long search area suffices without sharing another character's pages. */
    @Test @Tag("JADV-205") void questGroundUsesAnyPersonalCellAcrossEviction() {
        var edge=new Point(62.5,18.5);
        var area=new AuthoredArea.Polygon(List.of(new Point(5,18),new Point(63,18),new Point(63,19),new Point(5,19)));
        var outside="g"+"?".repeat(1023);
        var discovered="?".repeat(18*32+30)+"g"+"?".repeat(1023-18*32-30);
        var sight=new java.util.BitSet();
        sight.set(18*32+30);
        var stored=Map.of(0,new Knowledge.Page(outside,ByteString.EMPTY),
                1,new Knowledge.Page(discovered,ByteString.copyFrom(sight.toByteArray())));
        var scout=Knowledge.authored(1,stored::get);
        scout.restore(1,stored.get(1));
        scout.restore(0,stored.get(0));
        assertEquals(1,scout.resident());
        assertEquals(edge,scout.knownIn(area));
        assertEquals(edge,scout.knownIn(new AuthoredArea.Circle(new Point(62.1,18.1),.05)));
        assertNull(new Knowledge(Map.of(0,outside)).knownIn(area));
    }

    /** An in-flight terrain-only snapshot cannot acknowledge later direct sight of the same symbol. */
    @Test @Tag("JADV-205") void directSightChangesTheCheckpointEvenWhenItsTerrainWasKnown() {
        var old=new Knowledge.Page("g".repeat(32*32),ByteString.EMPTY);
        var memory=Knowledge.authored(1,index->old);
        memory.restore(0,old);
        var point=new Point(16.5,16.5);
        var area=new AuthoredArea.Circle(point,2);
        assertNull(memory.knownIn(area));
        memory.observe(new ChunkMap(32,32,(x,y)->'g'),point,new Sight(100));
        assertNotNull(memory.knownIn(area));
        assertTrue(memory.personalChanges().containsKey(0));
        var capture=memory.changes();
        memory.saved(capture,Map.of());
        assertEquals(capture,memory.changes());
        memory.saved(capture,memory.personalChanges());
        assertTrue(memory.changes().isEmpty());
    }

    /** Eviction reads the same saved page and never discards unconfirmed observations. */
    @Test @Tag("JADV-134") void eviction() {
        var disk=new java.util.HashMap<Integer,String>();
        var reads=new java.util.ArrayList<Integer>();
        var memory=new Knowledge(1,key->{ reads.add(key); return disk.get(key); });
        disk.put(0,"g".repeat(1024));
        disk.put(1,"t".repeat(1024));
        disk.forEach(memory::restore);
        assertEquals(1,memory.resident());
        assertEquals('g',memory.known(0,0));
        assertEquals('t',memory.known(32,0));
        assertEquals('g',memory.known(0,0));
        assertTrue(reads.size()>=2);
        var terrain=new ChunkMap(256,16,(x,y)->'.');
        memory.observe(terrain,new Point(31,15),new Sight(100));
        assertTrue(memory.changes().size()>=2);
        assertEquals('.',memory.known(32,15));
        disk.putAll(memory.changes());
        memory.saved();
        assertEquals(1,memory.resident());
        assertEquals('.',memory.known(31,15));
        assertEquals('.',memory.known(32,15));
        assertTrue(memory.changes().isEmpty());
    }

    /** A late acknowledgement clears neither a changed page nor a newly discovered one. */
    @Test @Tag("JADV-136") void late() {
        var map=new ChunkMap(256,16,(x,y)->'.');
        var memory=new Knowledge(Map.of());
        var sight=new Sight(20);
        memory.observe(map,new Point(5,15),sight);
        var early=memory.changes();
        assertEquals(1,early.size());
        memory.observe(map,new Point(31,15),sight);
        var latest=memory.changes();
        assertTrue(latest.size()>=2);
        memory.saved(early);
        assertEquals(latest,memory.changes());
        memory.saved(latest);
        assertTrue(memory.changes().isEmpty());
    }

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

    /** A house marker can be observed through its footprint without entering private ground history. */
    @Test @Tag("JADV-183") void sceneryMarkerNeedsAnObservedFootprintAndDoesNotReplaceRememberedGround() {
        var house = new Obstacle("timberhouse", 20.5, 20.5, 1.45, true, true);
        var map = new MapData(64, 64, List.of(house), List.of());
        int centre = 20 * Patch.SIDE + 20;
        int storage = 20 * Terrain.EDGE + 20;
        var history = "?".repeat(storage) + "g" + "?".repeat(Terrain.EDGE * Terrain.EDGE - storage - 1);
        var witness = new Knowledge(Map.of(0, history));
        var spectator = new Knowledge(Map.of(0, history));
        var writer = new Updates();
        var reader = new Updates();
        var frame = new org.jadv.protocol.message.Frame(1,List.of(),Map.of(),Map.of(),java.util.Set.of(),"walk","","");
        var far = new Point(60.5, 60.5);
        var near = new Point(15.5, 20.5);
        spectator.observe(map, far, new Sight(100));
        assertEquals('g', spectator.window(0,0).cells().charAt(centre));

        for (var eye : List.of(far, near, far)) {
            witness.observe(map, eye, new Sight(100));
            assertFalse(witness.current(20,20));
            var view = witness.window(0,0);
            assertEquals(eye.equals(near) ? Scenery.TIMBER_HOUSE.symbol() : 'g', view.cells().charAt(centre));
            assertEquals(!eye.equals(near), view.remembered(centre));
            assertEquals('g', witness.known(20,20));
            assertEquals('g', spectator.window(0,0).cells().charAt(centre));
            var survey = new TerrainSurvey(eye, witness.strength(), view, view, view);
            var update = writer.project(frame, reader.sequence(), reader.sequence(), survey, null);
            assertEquals(frame, reader.apply(update));
            assertEquals(view, reader.terrain());
        }
    }

    /** Compare every visible and remembered cell against the authoritative view along a real route. */
    @Test @Tag("JADV-148") void journey() {
        var gate=new char[]{'#'};
        var terrain=new ChunkMap(256,144,16,(x,y)->x==64 && y%9!=0?gate[0]:(x+y)%5==0?'=':'g');
        var knowledge=new Knowledge(Map.of());
        var writer=new Updates();
        var reader=new Updates();
        var frame=new org.jadv.protocol.message.Frame(1,java.util.List.of(),Map.of(),Map.of(),java.util.Set.of(),"walk","","");
        for (int step=0;step<200;step++) {
            if (step==37) {
                gate[0]='w';
                terrain.invalidate();
            }
            var eye=new Point(16.5+step,65.5+Math.sin(step*.3));
            knowledge.observe(terrain,eye,step==71?Sight.BLIND:new Sight(step<100?70:100));
            var view=knowledge.window(Patch.origin(eye.x(),256),Patch.origin(eye.y(),144));
            var survey=new TerrainSurvey(eye,knowledge.strength(),view,view,view);
            var update=writer.project(frame,step,reader.sequence(),survey,null);
            assertEquals(frame,reader.apply(update));
            assertEquals(view,reader.terrain(),"step "+step);
            var idle=writer.project(frame,step,reader.sequence(),survey,null);
            assertNull(idle.terrain());
            assertEquals(frame,reader.apply(idle));
        }
    }

    /** A world edit does not invalidate history until the owner actually observes the replacement. */
    @Test @Tag("JADV-148") void replacement() {
        var bridge=new char[]{'='};
        var terrain=new ChunkMap(256,16,(x,y)->x==23 && y==15?bridge[0]:'w');
        var knowledge=new Knowledge(Map.of());
        var writer=new Updates();
        var reader=new Updates();
        var frame=new org.jadv.protocol.message.Frame(1,java.util.List.of(),Map.of(),Map.of(),java.util.Set.of(),"walk","","");
        var home=new Point(24.5,15.5);
        var away=new Point(189.5,15.5);
        var sight=new Sight(100);
        knowledge.observe(terrain,home,sight);
        knowledge.observe(terrain,away,sight);
        var known=knowledge.window(0,0);
        assertTrue(known.remembered(15*96+23));
        var start=new TerrainSurvey(away,100,known,known,known);
        reader.apply(writer.project(frame,1,0,start,null,knowledge.replacements()));
        var other=knowledge.window(160,0);
        var far=new TerrainSurvey(away,100,other,other,other);
        reader.apply(writer.project(frame,2,1,far,null,knowledge.replacements()));
        bridge[0]='~';
        terrain.invalidate();
        knowledge.observe(terrain,away,sight);
        var hidden=writer.project(frame,3,2,far,null,knowledge.replacements());
        assertNull(hidden.terrain());
        reader.apply(hidden);
        knowledge.observe(terrain,home,sight);
        knowledge.observe(terrain,away,sight);
        var recent=knowledge.window(0,0);
        var back=new TerrainSurvey(away,100,recent,recent,recent);
        var correction=writer.project(frame,4,3,back,null,knowledge.replacements());
        assertEquals(1,correction.terrain().count());
        assertNotNull(reader.apply(correction));
        assertEquals(recent,reader.terrain());
        assertEquals('~',reader.terrain().cells().charAt(15*96+23));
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
        var terrain=new Editions(org.jadv.protocol.message.Game.meadow());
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
        var terrain=new org.jadv.protocol.terrain.MapData(8,8,java.util.List.of(
                new org.jadv.protocol.terrain.Obstacle("rock",3.5,2.5,1.3)),java.util.List.of());
        var map=new Knowledge(Map.of());
        map.observe(terrain,new Point(.5,2.5),new Sight(100));
        assertEquals('?',map.known(3,2));
        assertEquals('#',map.window(0,0).cells().charAt(2*org.jadv.protocol.map.Patch.SIDE+2));
        assertEquals(terrain.obstacles(),map.routeMap(terrain).obstacles());
        assertEquals(terrain.obstacles(),new Knowledge(map.changes()).routeMap(terrain).obstacles());
    }

    /** First sight of a rock on grass changes the route revision once. */
    @Test void grassFixture() {
        var terrain=new org.jadv.protocol.terrain.Terrain() {
            @Override public int width() { return 64; }
            @Override public int height() { return 64; }
            @Override public char cell(double x,double y) { return 'g'; }
            @Override public java.util.List<org.jadv.protocol.terrain.Obstacle> obstacles() {
                return java.util.List.of(new org.jadv.protocol.terrain.Obstacle("rock",14.5,12.5,.4));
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

    /** Use the same coordinates on two different maps with equal revision numbers. */
    @Test @Tag("JADV-146") void proof() {
        var source=new ChunkMap(96,96,16,(x,y)->'g');
        var map=new Editions(source);
        var eye=new Point(35.5,30.5);
        var vision=new Sight(100);
        var observed=new Knowledge(Map.of());
        observed.observe(map,eye,vision);
        var initial=observed.window(0,0);
        map.getRegions().object(new Point(34,30));
        observed.observe(map,eye,vision);
        assertSame(initial,observed.window(0,0));
        ChunkMapTest.paint(map,88,88,'w');
        observed.observe(map,eye,vision);
        assertSame(initial,observed.window(0,0));
        var door=new org.jadv.protocol.terrain.Surface((char)org.jadv.protocol.terrain.Surface.FIRST,
                "door",1,"Door","Door","#ffffff","",false,100,0,200);
        map.register(door);
        ChunkMapTest.paint(map,39,30,door.symbol());
        observed.observe(map,eye,vision);
        assertTrue(observed.current(39,30));
        assertFalse(observed.current(40,30));
        assertTrue(observed.window(0,0).remembered(30*96+40));
        ChunkMapTest.paint(map,39,30,'g');
        observed.observe(map,eye,vision);
        assertTrue(observed.current(40,30));
        observed.observe(map,eye,Sight.BLIND);
        assertFalse(observed.current(35,30));
        assertEquals('g',observed.known(40,30));
        observed.observe(source,eye,vision);
        assertTrue(observed.current(40,30));
        var other=new ChunkMap(96,16,(x,y)->x==39?'#':'g');
        observed.observe(other,eye,vision);
        assertFalse(observed.current(40,30));
        observed.release();
        assertFalse(observed.current(35,30));
        assertEquals(0,map.getRegions().links());
    }

    /** Compare the resulting patches and persisted page contents over movement, reload and blindness. */
    @Test @Tag("JADV-146") void reference() {
        var wall=new boolean[]{true};
        var original=new ChunkMap(144,144,32,(x,y)->wall[0] && x==63 && y%9!=0?'#':'g');
        var indexed=new Editions(original);
        var actual=new Knowledge(Map.of());
        var reference=new Knowledge(Map.of());
        for (int i=0;i<18;i++) {
            if (i==8) { wall[0]=false; original.invalidate(); }
            var eye=new Point(30.5+5*i,55.5);
            var sight=i==14?Sight.BLIND:new Sight(i%3==0?60:100);
            actual.observe(indexed,eye,sight);
            reference.observe(original,eye,sight);
            var patch=actual.window(16,8);
            assertEquals(reference.window(16,8),patch);
            assertEquals(reference.changes(),actual.changes());
            if (i==8) {
                actual.release();
                actual=new Knowledge(actual.changes());
                reference=new Knowledge(reference.changes());
            }
        }
        var complete=new org.jadv.protocol.map.Patch(16,8,"g".repeat(9216)).released(Map.of());
        var eye=new Point(63.5,55.5);
        var sight=new Sight(100);
        var client=sight.observe(complete,eye,(x,y,v)->{});
        actual.observe(indexed,eye,sight);
        for (int y=0;y<144;y++) for (int x=0;x<144;x++) assertEquals(actual.current(x,y),client.current(x,y));
    }
}
