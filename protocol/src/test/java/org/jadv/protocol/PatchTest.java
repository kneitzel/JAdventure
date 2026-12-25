package org.jadv.protocol;

import java.io.IOException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Reject invalid viewports before the UI sees them. */
@Tag("JADV-53")
final class PatchTest {
    /** Created by JUnit. */
    PatchTest() {}

    /** @throws IOException if a valid fixture cannot be read */
    @Test
    void boundaries() throws IOException {
        var source="g".repeat(9216);
        var window=new Patch(4000,4000,source);
        assertEquals(window,Patch.decode(window.encode()));
        var bit=com.google.protobuf.ByteString.copyFrom(new byte[]{0,1});
        var old=new Patch(0,0,source,bit);
        assertTrue(Patch.decode(old.encode()).remembered(8));
        assertFalse(old.remembered(7));
        assertThrows(IllegalArgumentException.class,
                ()->new Patch(0,0,source,com.google.protobuf.ByteString.copyFrom(new byte[1153])));
        assertThrows(IllegalArgumentException.class,() -> new Patch(4001,0,source));
        assertThrows(IllegalArgumentException.class,() -> new Patch(0,0,source+"w"));
        assertThrows(IOException.class,() -> Patch.decode(new byte[]{26,1,1}));
        var request=Play.request(null,1).looking(new Point(120,12));
        assertEquals(request,Play.decode(request.encode(),false));
        assertThrows(IOException.class,() -> Play.decode(request.encode(),true));
        var truncated=java.util.Arrays.copyOf(request.encode(),10);
        assertThrows(IOException.class,() -> Play.decode(truncated,false));
        var invalid=Play.request(null,0).looking(new Point(Double.NaN,12));
        assertThrows(IOException.class,() -> Play.decode(invalid.encode(),false));
    }
}
