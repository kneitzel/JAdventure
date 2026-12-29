package org.jadv.protocol.map;

import com.google.protobuf.ByteString;
import java.util.Map;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.map.Visibility.Change.*;
import static org.junit.jupiter.api.Assertions.*;

/** Check released geometry independently of the world and presentation modules. */
@Tag("JADV-146")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class VisibilityTest {
    /** Compare absolute coordinates, including cells outside one of the two rectangles. */
    @Test void movement() {
        var terrain=new Patch(128,96,"g".repeat(9216)).released(Map.of());
        var first=new Visibility(terrain,new Point(132.5,98.5),10,(x,y,v)->assertEquals('g',v));
        var second=new Visibility(terrain,new Point(136.5,98.5),10,(x,y,v)->assertEquals('g',v));
        assertEquals(LEFT,second.change(first,129,98));
        assertEquals(RETAINED,second.change(first,134,98));
        assertEquals(ENTERED,second.change(first,139,98));
        assertEquals(HIDDEN,second.change(first,140,98));
        assertFalse(first.current(132,95));
        var blind=new Visibility(terrain,new Point(132.5,98.5),0,(x,y,v)->fail());
        assertEquals(LEFT,blind.change(first,132,98));
        assertEquals(0,blind.rays());
        assertThrows(IllegalArgumentException.class,()->Visibility.radius(1001));
    }

    /** A gap, stale memory or absent definition blocks the rest of the line. */
    @Test void incomplete() {
        var eye=new Point(16.5,8.5);
        var glass=new Surface((char)Surface.FIRST,"glass",1,"Glas","Glas","#123456","",false,100,100,100);
        for (char symbol:new char[]{'?','g',glass.symbol()}) {
            var memory=symbol=='g'?ByteString.copyFrom(new byte[]{2}):ByteString.EMPTY;
            var patch=new Patch(16,8,"g"+symbol+"g"+"?".repeat(9213),memory);
            var partial=patch.released(Map.of());
            var result=new Visibility(partial,eye,100,(x,y,v)->assertEquals(16,x));
            assertTrue(result.current(16,8));
            assertFalse(result.current(17,8));
            assertFalse(result.current(18,8));
            assertFalse(Visibility.clear(partial,eye,new Point(17.5,8.5),true));
            assertFalse(Visibility.clear(partial,eye,new Point(18.5,8.5),false));
            assertFalse(Visibility.clear(partial,new Point(15.9,8.5),eye,true));
            var supplied=patch.released(Map.of(glass.symbol(),glass));
            assertEquals(symbol==glass.symbol(),Visibility.clear(supplied,eye,new Point(18.5,8.5),true));
        }
    }
}
