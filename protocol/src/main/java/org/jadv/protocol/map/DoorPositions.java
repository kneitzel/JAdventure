package org.jadv.protocol.map;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import org.jadv.protocol.terrain.FieldEdge;

/** State-neutral coordinates of once personally observed doors on authored maps. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class DoorPositions {
    /** Authored maps use at most 64 by 64 cells. */
    private static final int SIDE = 64;
    /** Number of distinct unit edges on the largest authored map. */
    public static final int LIMIT = 2*SIDE*(SIDE+1);
    /** Wire bytes per edge, with no identity, appearance or passability data. */
    public static final int WIRE_LIMIT = 3*LIMIT;
    /** Stable order independent of the order in which the observer walked. */
    private static final Comparator<FieldEdge.Segment> ORDER = Comparator.comparingInt(FieldEdge.Segment::y)
            .thenComparingInt(FieldEdge.Segment::x).thenComparing(FieldEdge.Segment::vertical);

    /**
     * @param positions state-neutral remembered grid edges
     * @return bounded immutable list in canonical order
     */
    public static List<FieldEdge.Segment> checked(Collection<FieldEdge.Segment> positions) {
        if (positions.isEmpty()) return List.of();
        if (positions.size()>LIMIT) throw new IllegalArgumentException("Invalid remembered door count");
        var unique = new HashSet<FieldEdge.Segment>();
        for (var edge : positions) {
            if (edge.x()<0 || edge.y()<0 || edge.x()>SIDE || edge.y()>SIDE
                    || edge.right()>SIDE || edge.top()>SIDE || !unique.add(edge))
                throw new IllegalArgumentException("Invalid remembered door position");
        }
        return positions.stream().sorted(ORDER).toList();
    }

    /**
     * @param edge remembered door coordinates
     * @param left first window column
     * @param bottom first window row
     * @param width complete level width
     * @param height complete level height
     * @return whether at least one adjacent cell is inside the displayed window
     */
    public static boolean inside(FieldEdge.Segment edge,int left,int bottom,int width,int height) {
        return edge.beside((x,y) -> x>=left && y>=bottom && x<left+Patch.SIDE && y<bottom+Patch.SIDE
                && x<width && y<height);
    }

    /**
     * @param marks current window's remembered positions
     * @return packed coordinates, empty for an explicit withdrawal
     */
    public static ByteString encode(List<FieldEdge.Segment> marks) {
        var bytes = new byte[3*marks.size()];
        int at = 0;
        for (var edge : marks) {
            bytes[at++] = (byte)edge.x();
            bytes[at++] = (byte)edge.y();
            bytes[at++] = (byte)(edge.vertical() ? 1 : 0);
        }
        return ByteString.copyFrom(bytes);
    }

    /**
     * @param bytes bounded wire field
     * @return checked state-neutral memory
     * @throws IOException malformed or excessive coordinates
     */
    public static List<FieldEdge.Segment> decode(ByteString bytes) throws IOException {
        if (bytes.size()>WIRE_LIMIT || bytes.size()%3!=0) throw new IOException("Invalid remembered doors");
        var marks = new ArrayList<FieldEdge.Segment>();
        for (int i=0;i<bytes.size();i+=3) {
            int vertical = bytes.byteAt(i+2);
            if (vertical!=0 && vertical!=1) throw new IOException("Invalid remembered door orientation");
            marks.add(new FieldEdge.Segment(bytes.byteAt(i)&255,bytes.byteAt(i+1)&255,vertical==1));
        }
        try { return checked(marks); }
        catch (IllegalArgumentException ex) { throw new IOException(ex); }
    }
}
