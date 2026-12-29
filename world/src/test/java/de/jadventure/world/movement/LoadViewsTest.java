package de.jadventure.world.movement;

import com.google.protobuf.ByteString;
import de.jadventure.world.LoadViews;
import org.jadv.protocol.map.Patch;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Independent cell expectations despite full terrain retransmission. */
@Tag("JADV-132")
final class LoadViewsTest {
    /** Created by JUnit. */
    LoadViewsTest() {}

    /** Check units and keep the lifetime peak when its sample leaves the ring. */
    @Test @Tag("JADV-135") void duration() {
        var samples=new java.util.LongSummaryStatistics();
        assertEquals(" waitCount=0 waitNs=0 waitMaxNs=0",LoadViews.duration("wait",samples));
        samples.accept(9);
        samples.accept(5);
        assertEquals(" waitCount=2 waitNs=14 waitMaxNs=9",LoadViews.duration("wait",samples));
        var window=new Timings();
        window.record(52_000_000);
        for (int i=0;i<6000;i++) window.record(1_000_000);
        var lines=window.report("Test").lines().toList();
        assertEquals("Test 6001 >50ms 1 ms p50 1.000 p95 1.000 p99 1.000 max 52.000",lines.getFirst());
        assertEquals("Test15s 6000 >50ms 0 ms p50 1.000 p95 1.000 p99 1.000 max 1.000",lines.getLast());
    }

    /** A pan introduces a strip, while a changed memory bit affects one cell. */
    @Test void overlap() {
        String cells=".".repeat(Patch.SIDE*Patch.SIDE);
        var base=new Patch(1,1,cells);
        assertEquals(0,LoadViews.changes(base,base));
        assertEquals(cells.length(),LoadViews.changes(null,base));
        assertEquals(Patch.SIDE,LoadViews.changes(base,new Patch(0,1,cells)));
        assertEquals(Patch.SIDE,LoadViews.changes(base,new Patch(1,2,cells)));
        assertEquals(1,LoadViews.changes(base,new Patch(1,1,cells,ByteString.copyFrom(new byte[]{1}))));
        assertEquals(1,LoadViews.changes(base,new Patch(1,1,"#"+cells.substring(1))));
    }
}
