package org.jadv.server.content;

import java.util.List;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.MapData;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Reference layout and its separation from local meadow input. */
@Tag("JADV-52")
final class FrontierTest {
    /** Created by JUnit. */
    FrontierTest() {}

    /** Reuse one plan across a page boundary. Evict it and verify an identical reload. */
    @Test @Tag("JADV-54")
    void landmarks() {
        var world=Frontier.create();
        assertEquals(4096,world.width());
        assertEquals(4096,world.height());
        assertEquals(0,world.resident());
        assertEquals('w',world.cell(17.5,15));
        assertEquals(1,world.resident());
        assertEquals('h',world.cell(14,19));
        assertEquals('t',world.cell(28,10));
        assertEquals('t',world.cell(25.9,8));
        assertFalse(world.solid(24,8));
        assertTrue(world.opaque(24,9));
        var sight=new de.jadventure.world.perception.model.Sight(100);
        assertFalse(sight.sees(world,new org.jadv.protocol.terrain.Point(17.5,15),25,8));
        assertTrue(sight.sees(world,new org.jadv.protocol.terrain.Point(23.5,8.5),25,8));
        assertEquals('#',world.cell(31.99,18));
        assertEquals(1,world.loads());
        assertEquals('h',world.cell(32,18));
        assertEquals(2,world.loads());
        for (int i=0;i<5;i++) for (int j=0;j<4;j++) {
            assertEquals(world.cell(12+i,19+j),world.cell(30+i,18+j));
        }
        assertEquals('f',world.cell(40,5));
        assertEquals('p',world.cell(47,23));
        assertEquals('~',world.cell(63,12));
        assertEquals('=',world.cell(63,15));
        assertEquals('=',world.cell(64,15));
        assertEquals('c',world.cell(81,19));
        assertEquals('r',world.cell(96,14));
        assertEquals('d',world.cell(120,12));
        assertEquals('g',world.cell(4095.999,4095.9));
        assertThrows(IndexOutOfBoundsException.class,() -> world.cell(4096,0));
        assertThrows(IndexOutOfBoundsException.class,() -> world.cell(-.001,0));
        assertThrows(IndexOutOfBoundsException.class,() -> world.cell(0,Double.NaN));
        for (int row=1;row<=2;row++) for (int col=0;col<128;col++) world.cell(col*32,row*32);
        assertEquals(128,world.resident());
        long before=world.loads();
        assertEquals('h',world.cell(32,18));
        assertEquals(before+1,world.loads());
        assertEquals(128,world.resident());
        world.invalidate();
        assertEquals(0,world.resident());
        assertEquals('h',world.cell(32,18));
        assertThrows(IllegalArgumentException.class,() -> new MapData(4096,4096,List.of(),List.of()));
        assertEquals('g',Game.meadow().cell(17,15));
    }
}
