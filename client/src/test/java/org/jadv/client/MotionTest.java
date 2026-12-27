package org.jadv.client;

import org.jadv.protocol.Actor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Irregular delivery must never extrapolate a hidden route. */
@Tag("JADV-137") @Tag("JADV-51")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class MotionTest {
    /** One or two simulation steps, then no further movement without a released endpoint. */
    @Test void bounded() {
        assertEquals(.05,Motion.interval(1));
        assertEquals(.1,Motion.interval(2));
        assertEquals(.1,Motion.interval(8));
        assertEquals(.5,Motion.fraction(.025,Motion.interval(1)));
        assertEquals(.25,Motion.fraction(.025,Motion.interval(2)));
        assertEquals(1,Motion.fraction(.6,Motion.interval(2)));
        var start=new Actor("Max",1,2,0,"walk",0,java.util.Set.of(),null);
        assertTrue(Motion.jump(start,new Actor("Max",1,5,0,"idle",0,java.util.Set.of(),null)));
        assertFalse(Motion.jump(start,start));
    }

    /** A new walk between polls can have the same name but a fresh phase. */
    @Test @Tag("JADV-149") void interruption() {
        var first=new Actor("Max",1,2,0,"walk",1,java.util.Set.of(),null);
        var next=new Actor("Max",1,2,0,"walk",1.1,java.util.Set.of(),null);
        var restart=new Actor("Max",1,2,0,"walk",.05,java.util.Set.of(),null);
        assertEquals(1.05,Motion.phase(first,next,.5));
        assertEquals(1.1,Motion.phase(first,next,5));
        assertEquals(.05,Motion.phase(next,restart,0));
    }
}
