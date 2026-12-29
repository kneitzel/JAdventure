package org.jadv.protocol.codec;

import com.google.protobuf.ByteString;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.BitSet;
import java.util.TreeSet;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.map.PersonalMap;

/** Bounded history of replacements of already known fixed cells in one visit.
 * Only the world writer appends and reads. Each issued survey keeps just a cursor. */
@lombok.NoArgsConstructor
public final class MemoryChanges {
    /** Maximum replacements between issued observations before a filtered rebuild. */
    static final int LIMIT=256;
    /** Absolute positions, never the state of unobserved terrain. */
    private final int[] changes=new int[LIMIT];
    /** Next insertion number for the visit. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC) @lombok.experimental.Accessors(fluent=true)
    private long revision;

    /** Record a confirmed replacement, never a world edit by itself.
     * @param x absolute column
     * @param y absolute row */
    public void replaced(int x,int y) { changes[(int)(revision++%LIMIT)]=TerrainDelta.pair(x,y); }

    /** Compare one immutable cursor with the retained history.
     * @param prior previously issued position
     * @return whether the missed replacements are still available */
    public boolean covers(long prior) { return prior<=revision && revision-prior<=LIMIT; }

    /** Keep in-window replacements distinct from invalidations outside current sight.
     * @param prior previously issued position
     * @param window refreshed personal observation
     * @param local destination for in-window indices
     * @return ordered little-endian absolute coordinates outside the window */
    public ByteString collect(long prior,Patch window,BitSet local) {
        if (prior==revision) return ByteString.EMPTY;
        var outside=new TreeSet<Integer>();
        for (long cursor=prior;cursor<revision;cursor++) {
            int pair=changes[(int)(cursor%LIMIT)];
            int at=PersonalMap.index(window,TerrainDelta.x(pair),TerrainDelta.y(pair));
            if (at<0) outside.add(pair);
            else local.set(at);
        }
        var bytes=ByteBuffer.allocate(4*outside.size()).order(ByteOrder.LITTLE_ENDIAN);
        outside.forEach(bytes::putInt);
        return ByteString.copyFrom(bytes.array());
    }
}
