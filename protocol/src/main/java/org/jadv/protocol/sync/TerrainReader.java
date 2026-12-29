package org.jadv.protocol.sync;

import java.util.List;
import org.jadv.protocol.codec.Recall;
import org.jadv.protocol.codec.TerrainDelta;
import org.jadv.protocol.map.DoorPositions;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.map.PersonalMap;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.codec.TerrainDelta.*;

/** One receiving cursor. The sender and the display thread never mutate its personal pages. */
@lombok.NoArgsConstructor
public final class TerrainReader {
    /** Bounded history and last personal observation of the visit. */
    private final PersonalMap map=new PersonalMap();
    /** Confirmed observer or null while awaiting a baseline. */
    private Point eye;
    /** Confirmed sight strength, map dimensions and last display origin. */
    private int strength,width,height,viewport,origin;
    /** Last borrowed symbols, never saved as personal history. */
    private Patch borrowed;
    /** Last personally approved edges, replaced atomically by the next grant. */
    private List<FieldEdge> edges=List.of();
    /** Published to the input worker for a separate, optional history request. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private volatile Recall missing;

    /** Publish the receiver's complete terrain for the current step.
     * @return read-only personal projection */
    PersonalMap.Projection projection() { return map.projection(); }

    /** Test an absolute address against a packed origin.
     * @param start packed origin
     * @param col world column
     * @param row world row
     * @return true within this window */
    private static boolean inside(int start,int col,int row) {
        return col>=x(start) && col<x(start)+Patch.SIDE && row>=y(start) && row<y(start)+Patch.SIDE;
    }

    /** Drop the complete recipient state on travel or withdrawal. */
    void clear() {
        map.clear();
        eye=null;
        borrowed=null;
        edges=List.of();
        missing=null;
    }

    /** Apply one sequence-checked update. A baseline can replace only the same world dimensions.
     * @param delta confirmed terrain changes
     * @param full true on a complete authorised replacement
     * @return the local camera projection
     * @throws IllegalArgumentException on inconsistent coordinates or missing parameters */
    public Patch apply(TerrainDelta delta,boolean full) {
        if (full!=(delta.extent()>=0) || !full && eye==null) throw new IllegalArgumentException("Invalid terrain base");
        if (full) {
            if (delta.eye()==null || delta.strength()<0 || delta.recalled()==null
                    || eye!=null && delta.extent()!=pair(width-1,height-1))
                throw new IllegalArgumentException("Incomplete terrain baseline");
            clear();
            width=x(delta.extent())+1;
            height=y(delta.extent())+1;
        }
        if (delta.eye()!=null) eye=delta.eye();
        if (delta.strength()>=0) strength=delta.strength();
        int left=x(delta.viewport()),top=y(delta.viewport());
        if (left>Patch.last(width) || top>Patch.last(height))
            throw new IllegalArgumentException("Invalid viewport");
        boolean retry=false;
        if (!delta.expired().isEmpty()) {
            if (full) throw new IllegalArgumentException("Invalid baseline withdrawal");
            var positions=delta.expired().asReadOnlyByteBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN);
            while (positions.hasRemaining()) {
                int position=positions.getInt();
                int col=x(position),row=y(position);
                if (col>=width || row>=height || inside(delta.origin(),col,row))
                    throw new IllegalArgumentException("Invalid memory withdrawal");
                map.forget(col,row);
                retry|=inside(delta.viewport(),col,row);
            }
        }
        var memory=delta.history(width,height);
        map.restore(memory);
        boolean retained=delta.retains(origin);
        boolean sharing=!delta.shared().isEmpty() || !delta.departed().isEmpty();
        if (!retained || sharing) borrowed=delta.borrow(borrowed,width,height);
        if (delta.edges()!=null) edges=delta.edges();
        if (!retained) map.advance(delta.step(width,height,eye,strength,edges),borrowed);
        else if (sharing || memory!=null) map.overlay(borrowed);
        var marks=delta.rememberedDoors();
        if (marks!=null) {
            if (marks.stream().anyMatch(edge -> !DoorPositions.inside(edge,left,top,width,height)))
                throw new IllegalArgumentException("Remembered door outside viewport");
            map.rememberDoors(marks);
        }
        origin=delta.origin();
        var display=map.window(left,top);
        if (retry) missing=Recall.missing(display);
        else if (delta.recalled()!=null) missing=null;
        else if (viewport!=delta.viewport()) missing=Recall.missing(display);
        viewport=delta.viewport();
        return display;
    }
}
