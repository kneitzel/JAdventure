package de.jadventure.world.terrain;

import de.jadventure.world.movement.Navigation;
import de.jadventure.world.perception.Knowledge;
import de.jadventure.world.perception.model.Sight;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** JADV-145. Version isolation, partial edges and unconfirmed geometry. */
@Tag("JADV-145")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class ChunkMapTest {
    /** Reject transposed axes and page aliasing in the last row of persisted exploration. */
    @Test void edges() {
        var count=new AtomicInteger();
        var map=new ChunkMap(65,33,6,(x,y)->{
            assertTrue(x>=0 && x<65 && y>=0 && y<33);
            count.incrementAndGet();
            return x==64 && y==32?'w':'g';
        });
        assertEquals(3,map.columns());
        assertEquals(2,map.rows());
        map.cell(31.999,0);
        map.cell(32,0);
        assertEquals(2,map.resident());
        for (int y=0;y<33;y++) for (int x=0;x<65;x++) map.cell(x,y);
        assertEquals(6,map.resident());
        assertEquals(65*33,count.get());
        assertEquals('w',map.cell(64.999,32.999));
        assertThrows(IndexOutOfBoundsException.class,()->map.cell(65,0));
        assertThrows(IndexOutOfBoundsException.class,()->map.cell(0,33));
        assertThrows(IllegalArgumentException.class,()->new ChunkMap(1,32769,1,(x,y)->'.'));
        assertThrows(IllegalArgumentException.class,()->new ChunkMap(32769,1,1,(x,y)->'.'));
        assertThrows(IllegalArgumentException.class,()->new ChunkMap.Address(1,0,0));
        var terrain=new Editions(map);
        assertFalse(terrain.opaque(64,32));
        assertThrows(IndexOutOfBoundsException.class,()->terrain.opaque(65,31));
        var memory=new Knowledge(Map.of());
        memory.observe(terrain,new Point(64.5,32.5),new Sight(100));
        var saved=memory.changes();
        assertEquals('w',saved.get(1026).charAt(0));
        assertEquals("?".repeat(1023),saved.get(1026).substring(1));
        var restored=new Knowledge(saved);
        restored.observe(terrain,new Point(1,1),new Sight(100));
        var patch=restored.window(0,0);
        assertTrue(patch.remembered(32*96+64));
        assertEquals('?',patch.cells().charAt(32*96+65));
        assertEquals(65,patch.width());
        assertEquals(33,patch.height());
        var tall=new Editions(new ChunkMap(4096,7,3,(x,y)->'w'));
        assertEquals(4096,tall.scope(GroundDraft.Target.PART).width());
        assertEquals('w',tall.read(GroundDraft.Target.MAP,63,2));
    }

    /** Optional preparation stops under pressure. A failed submission cannot freeze partial knowledge. */
    @Test void retryObservation() {
        var from=new Point(24,12);
        var to=new Point(25,12);
        var ready=new java.util.concurrent.atomic.AtomicBoolean(true);
        var map=new ChunkMap(new ChunkMap.Atlas(96,32,3,(x,y)->'g',task->{
            if (!ready.get()) throw new RejectedExecutionException();
            task.run();
        }),3);
        map.cell(24,12);
        map.ahead(from,to,false);
        assertEquals(1,map.resident());
        ready.set(false);
        var terrain=new Editions(map);
        var memory=new Knowledge(Map.of());
        var sight=new Sight(100);
        memory.observe(terrain,from,sight);
        assertFalse(memory.current(34,12));
        ready.set(true);
        memory.observe(terrain,from,sight);
        assertTrue(memory.current(34,12));
        map.ahead(new Point(44,12),new Point(45,12),true);
        assertEquals(3,map.resident());
    }

    /** At the northern edge the half-metre position would overflow a signed linear grid index. */
    @Test void maximum() {
        var map=new ChunkMap(32768,32768,32,(x,y)->x==32767?'#':'g');
        var near=new Point(32767.5,32767.5);
        var planner=new Navigation(map,.35,List.of());
        var placed=planner.freeSpawn(near);
        assertEquals(new Point(32766.5,32767.5),placed);
        var memory=new Knowledge(Map.of());
        memory.observe(map,placed,new Sight(100));
        assertTrue(memory.changes().containsKey(1024*1024-1));
        assertEquals('#',memory.window(32672,32672).cells().charAt(9215));
    }

    /** Two requests share one load. Movement, landing and sight fail closed until it arrives.
     * @throws Exception on unbounded or failed worker completion */
    @Test void late() throws Exception {
        var jobs=new LinkedBlockingQueue<Runnable>();
        var atlas=new ChunkMap.Atlas(65,33,2,(x,y)->x==33?'#':'g',jobs::add);
        var a=new ChunkMap(atlas,1);
        var b=new ChunkMap(atlas,1);
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var first=pool.submit(()->assertThrows(ChunkMap.Unavailable.class,()->a.cell(31,2)));
            var second=pool.submit(()->assertThrows(ChunkMap.Unavailable.class,()->b.cell(31,2)));
            first.get(2,TimeUnit.SECONDS);
            second.get(2,TimeUnit.SECONDS);
        }
        assertEquals(1,jobs.size());
        jobs.remove().run();
        assertEquals('g',a.cell(31,2));
        assertEquals('g',b.cell(31,2));
        var from=new Point(31,2);
        var to=new Point(32.5,2);
        var move=new Navigation(a,.4,List.of());
        assertFalse(move.canMove(from,to));
        assertThrows(ChunkMap.Unavailable.class,()->move.freeSpawn(to));
        assertFalse(new Sight(100).sees(b,from,32,2));
        assertEquals(1,jobs.size());
        jobs.remove().run();
        assertTrue(move.canMove(from,to));
        assertFalse(move.canMove(from,new Point(35,2)));
        assertTrue(new Sight(100).sees(b,from,32,2));
        assertFalse(new Sight(100).sees(b,from,35,2));
        assertEquals(2,atlas.loads());
        assertEquals(2,atlas.resident());
        assertEquals(1,a.resident());
        assertThrows(ChunkMap.Unavailable.class,()->a.cell(64,32));
        a.invalidate();
        jobs.remove().run();
        assertEquals(0,a.resident());
        assertThrows(ChunkMap.Unavailable.class,()->a.cell(64,32));
        jobs.remove().run();
        assertEquals('g',a.cell(64,32));
    }

    /** A local override survives eviction without altering the shared base or a sibling. */
    @Test void isolation() {
        var atlas=new ChunkMap.Atlas(65,33,1,(x,y)->'g',null);
        var a=new Editions(new ChunkMap(atlas,1));
        var b=new Editions(new ChunkMap(atlas,1));
        assertEquals('g',a.cell(0,0));
        assertEquals('g',b.cell(0,0));
        assertEquals(1,atlas.loads());
        var glass=new Surface((char)Surface.FIRST,"glass",1,"Glas","Scheibe","#ffffff","",false,100,100,20);
        a.register(glass);
        var page=ChunkMap.Address.at(0,0);
        paint(a,0,0,glass.symbol());
        assertEquals(new Regions.Version(1,1,0,1,0),a.getRegions().version(page));
        assertTrue(a.projectile(0,0));
        assertTrue(a.collision(0,0));
        assertFalse(a.optical(0,0));
        assertFalse(a.cover(0,0));
        assertEquals('g',a.cell(64,32));
        assertEquals('g',b.cell(0,0));
        assertEquals(3,atlas.loads());
        assertEquals(glass.symbol(),a.cell(0,0));
        assertEquals('g',a.newInstance().cell(0,0));
        assertFalse(b.projectile(0,0));
        paint(a,0,0,'~');
        assertEquals(new Regions.Version(2,1,0,2,0),a.getRegions().version(page));
        assertFalse(a.projectile(0,0));
        assertTrue(a.collision(0,0));
    }

    /** Commit a checked instance edit.
     * @param map local instance
     * @param x column
     * @param y row
     * @param code existing surface version */
    public static void paint(Editions map,int x,int y,char code) {
        map.publish(map.prepare(GroundDraft.Target.INSTANCE,map.version(),List.of(new GroundDraft.Cell(x,y,code)),
                0,UUID.randomUUID(),1,"Revision"));
    }
}
