package org.jadv.protocol.map;

import com.google.protobuf.ByteString;
import java.util.BitSet;
import java.util.Map;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Synthetic personal observations without any network or world lookup. */
@Tag("JADV-147")
final class PersonalMapTest {
    /** Created by JUnit. */
    PersonalMapTest() {}

    /** Observer on the first row. */
    private static final Point HOME=new Point(.5,.5);
    /** Nothing released. */
    private static final String DARK="?".repeat(9216);

    /** Encode a correction or memory mask.
     * @param bits row-major cell indices
     * @return bounded little-endian fixture */
    private static ByteString mask(int... bits) {
        var set=new BitSet();
        for (int bit:bits) set.set(bit);
        return ByteString.copyFrom(set.toByteArray());
    }

    /** Build a sparse observation.
     * @param left first absolute column
     * @param row prefix of the first row
     * @param grey remembered indices
     * @return padded release */
    private static Patch patch(int left,String row,int... grey) {
        return new Patch(left,0,row+DARK.substring(row.length()),mask(grey));
    }

    /** Use the same empty catalogue for all built-in symbols.
     * @param changes explicitly personal updates
     * @param eye confirmed position
     * @param strength eyesight percentage
     * @return uncorrected observation */
    private static SightStep step(Patch changes,Point eye,int strength) {
        return new SightStep(changes,eye,strength,Map.of(),mask(),mask());
    }

    /** No unmarked server symbol survives a new release. Prior private memory is independent. */
    @Test void mixedRelease() {
        var map=new PersonalMap();
        var other=new PersonalMap();
        map.replace(patch(0,"w",0));
        map.replace(patch(0,"#g"));
        assertEquals('#',map.window(HOME).cells().charAt(0));
        map.replace(patch(192,"g"));
        var home=map.window(HOME);
        assertSame(home,map.window(HOME));
        assertEquals(patch(0,"w",0),home);
        other.replace(patch(192,"g"));
        assertEquals(DARK,other.window(HOME).cells());
        map.replace(patch(0,""));
        map.replace(patch(192,"g"));
        assertEquals(DARK,map.window(HOME).cells());
        map.replace(null);
        assertNull(map.window(HOME));
        assertEquals(0,map.resident());
    }

    /** The old edge goes grey without any negative correction, including across origins. */
    @Test void movement() {
        var map=new PersonalMap();
        map.advance(step(patch(0,"w".repeat(35)),new Point(31.5,.5),10),null);
        assertEquals('?',map.window(null).cells().charAt(27));
        assertFalse(map.window(null).remembered(28));
        map.advance(step(patch(16,""),new Point(32.5,.5),10),null);
        assertTrue(map.window(null).remembered(28-16));
        assertFalse(map.window(null).remembered(29-16));
        assertEquals('w',map.window(null).cells().charAt(29-16));
        map.advance(step(patch(16,""),new Point(32.5,.5),0),null);
        assertTrue(map.window(HOME).remembered(32));
        map.advance(step(patch(16,""),new Point(32.5,.5),100),null);
        assertTrue(map.window(HOME).remembered(32));
    }

    /** A remembered open passage is no proof. A correction cannot disclose an unknown cell. */
    @Test void corrections() {
        var map=new PersonalMap();
        map.advance(step(patch(0,"www",1),HOME,100),null);
        assertEquals(patch(0,"ww",1),map.window(HOME));
        map.advance(new SightStep(patch(0,"??g"),HOME,100,Map.of(),mask(1,2,3),mask()),null);
        assertEquals(patch(0,"wwg",1),map.window(HOME));
        map.advance(new SightStep(patch(0,"?w"),HOME,100,Map.of(),mask(),mask(2)),null);
        assertEquals(patch(0,"wwg",2),map.window(HOME));
        map.advance(new SightStep(patch(0,"??g"),HOME,100,Map.of(),mask(),mask(1)),null);
        assertEquals(patch(0,"wwg",1,2),map.window(HOME));
    }

    /** Group grants do not establish visibility or overwrite a private version. */
    @Test void stationaryWithdrawal() {
        var map=new PersonalMap();
        map.advance(step(patch(0,"w#",1),HOME,100),patch(0,"?ww"));
        assertEquals(patch(0,"www"),map.window(HOME));
        map.advance(step(patch(0,"??w"),HOME,100),null);
        assertEquals(patch(0,"w#",1),map.window(HOME));
        map.advance(step(patch(0,"?g",1),HOME,100),patch(0,"?w"));
        map.advance(step(patch(0,""),HOME,100),null);
        assertEquals(patch(0,"wg",1),map.window(HOME));
    }

    /** A bad correction or incompatible replacement withdraws even the last projection. */
    @Test void mismatch() {
        assertThrows(IllegalArgumentException.class,()->patch(0,"?",0));
        var oversized=ByteString.copyFrom(new byte[1153]);
        assertThrows(IllegalArgumentException.class,()->new SightStep(patch(0,""),HOME,100,Map.of(),
                oversized,mask()).resolve(null));
        assertThrows(IllegalArgumentException.class,()->new SightStep(patch(0,""),HOME,100,Map.of(),
                mask(),oversized).resolve(null));
        var map=new PersonalMap();
        map.replace(patch(0,"w",0));
        assertThrows(IllegalArgumentException.class,()->map.advance(
                new SightStep(patch(0,""),HOME,100,Map.of(),mask(0),mask(0)),null));
        assertNull(map.window(HOME));
        map.replace(patch(0,"g",0));
        assertThrows(IllegalArgumentException.class,()->map.replace(new Patch(0,0,DARK,mask(),42,17)));
        assertNull(map.window(HOME));
        assertEquals(0,map.resident());
    }

    /** The receiver can correct, expire or evict private cells while the game draws an older frame.
     * A temporary observation never becomes private memory in the next publication. */
    @Test void publications() {
        var map=new PersonalMap();
        map.advance(step(patch(0,"w#",1),HOME,100),patch(0,"?gg"));
        var shared=map.projection();
        map.advance(step(patch(0,""),HOME,100),null);
        var withdrawn=map.projection();
        assertEquals(patch(0,"wgg"),shared.window(HOME));
        assertEquals(patch(0,"w#",1),withdrawn.window(HOME));
        map.replace(patch(192,""));
        var away=map.projection();
        map.restore(patch(0,"g",0));
        var corrected=map.projection();
        map.forget(1,0);
        var expired=map.projection();
        for (int i=1;i<=64;i++) map.restore(patch(i*32,"w",0));
        assertEquals("?".repeat(32),map.projection().window(HOME).cells().substring(0,32));
        assertEquals(patch(0,"w#",0,1),away.window(HOME));
        assertEquals(patch(0,"g#",0,1),corrected.window(HOME));
        assertEquals(patch(0,"g",0),expired.window(HOME));
        assertSame(expired.window(HOME),expired.window(HOME));
        map.clear();
        assertNull(map.projection().window(HOME));
    }

    /** Eviction reveals neither a stale cell nor an adjacent page. */
    @Test void eviction() {
        var map=new PersonalMap();
        for (int i=0;i<80;i++) {
            map.replace(patch(i*32,"w",0));
            assertTrue(map.resident()<=64);
        }
        assertEquals(64,map.resident());
        assertEquals(DARK,map.window(HOME).cells());
        map.replace(patch(0,"#",0));
        assertEquals(patch(0,"#",0),map.window(HOME));
        map.clear();
        map.replace(new Patch(0,0,DARK,mask(),32768,17));
        var edge=map.window(new Point(32767,16));
        assertEquals(32672,edge.left());
        assertEquals(DARK,edge.cells());
    }
}
