package de.jadventure.world.terrain;

import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Spatial filtering checked against an independent scan. */
@Tag("JADV-52")
final class SpatialIndexTest {
    /** Created by JUnit. */
    SpatialIndexTest() {}

    /** Shared positions, exact radii and changes across chunk boundaries. */
    @Test
    void movement() {
        var index=new SpatialIndex<Integer>(4096);
        var edge=new Point(32,32);
        index.put(1,edge);
        index.put(2,edge);
        index.put(3,new Point(29,28));
        assertTrue(index.within(new Point(1e200,1e200),1e200).isEmpty());
        assertEquals(Set.of(1,2),Set.copyOf(index.within(edge,0)));
        assertEquals(3,index.within(edge,5).size());
        index.put(1,new Point(4095.5,4095));
        index.remove(2);
        assertThrows(IllegalArgumentException.class,() -> index.put(3,new Point(0,-1)));
        assertEquals(List.of(3),index.within(edge,5));
        assertEquals(List.of(1),index.within(new Point(4096,4095),.5));
        assertThrows(IllegalArgumentException.class,() -> index.within(edge,Double.NaN));
        var random=new Random(548);
        var all=new HashMap<Integer,Point>();
        index.remove(1);
        index.remove(3);
        for (int i=0;i<10000;i++) {
            var p=new Point(random.nextDouble(4096),random.nextDouble(4096));
            index.put(i,p);
            all.put(i,p);
        }
        for (int i=0;i<100;i++) {
            var origin=all.get(i);
            double distance=random.nextDouble(200);
            var expected=new HashSet<Integer>();
            all.forEach((id,p) -> {
                if (Math.hypot(p.x()-origin.x(),p.y()-origin.y())<=distance) expected.add(id);
            });
            var actual=index.within(origin,distance);
            assertEquals(expected.size(),actual.size());
            assertEquals(expected,Set.copyOf(actual));
        }
    }

    /** Reference opacity survives direct slot collisions, eviction and revision changes. */
    @Tag("JADV-65") @Test
    void masks() {
        var wall=new java.util.concurrent.atomic.AtomicInteger(31);
        var map=new ChunkMap(4096,4,(x,y)->x==wall.get() || y==32?'#':'g');
        var terrain=new Editions(map);
        for (int x:new int[]{0,31,32,31,95,4095}) for (int y:new int[]{31,32,33,4095})
            assertEquals(map.opaque(x,y),terrain.opaque(x,y));
        assertEquals(4096,map.height());
        assertFalse(terrain.opaque(32,31));
        assertTrue(terrain.opaque(32,32));
        assertFalse(terrain.opaque(32,33));
        assertThrows(IndexOutOfBoundsException.class,()->terrain.opaque(32,map.height()));
        assertTrue(terrain.opaque(31,1));
        wall.set(0);
        map.invalidate();
        assertFalse(terrain.opaque(31,1));
        assertTrue(terrain.opaque(0,1));
        assertFalse(terrain.opaque(128,128));
        assertTrue(terrain.opaque(0,1));
    }

    /** Limit total world population independently of each page and legacy frame. */
    @Tag("JADV-65") @Test
    void density() {
        var items=new HashMap<String,ItemInstance>();
        for (int i=0;i<10_000;i++) {
            var piece=ItemInstance.create("legs",new Point((i%100)*40,(i/100)*40),null);
            items.put(piece.id(),piece);
        }
        assertEquals(10_000,new ItemStock(java.util.Map.of(),items,java.util.Map.of()).pieces().size());
        var extra=ItemInstance.create("sword",new Point(7,7),null);
        items.put(extra.id(),extra);
        assertThrows(IllegalArgumentException.class,()->new ItemStock(java.util.Map.of(),items,java.util.Map.of()));
        items.clear();
        for (int i=0;i<128;i++) {
            var piece=ItemInstance.create("legs",new Point(31,31),null);
            items.put(piece.id(),piece);
        }
        var site=new ItemSpawn("sword",new Point(1,1),60L);
        assertThrows(IllegalArgumentException.class,()->new ItemStock(java.util.Map.of("a",site),
                items,java.util.Map.of("a",1L)));
        var adjacent=new ItemSpawn("sword",new Point(32,32),60L);
        assertDoesNotThrow(()->new ItemStock(java.util.Map.of("a",adjacent),items,java.util.Map.of("a",1L)));
    }
}
