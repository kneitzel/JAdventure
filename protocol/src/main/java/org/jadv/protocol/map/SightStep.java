package org.jadv.protocol.map;

import com.google.protobuf.ByteString;
import java.util.BitSet;
import java.util.Map;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;

import static org.jadv.protocol.map.Patch.SIDE;

/** A single confirmed observation. A question mark carries no new information.
 * @param changes explicitly personal fixed symbols and optional remembered replacements
 * @param eye confirmed observer, independent of the camera
 * @param strength eyesight percentage
 * @param definitions authorised versions available to the observer
 * @param show positive corrections in the new window
 * @param hide negative corrections in the new window */
public record SightStep(Patch changes,Point eye,int strength,Map<Character,Surface> definitions,
                 ByteString show,ByteString hide) {
    /** Re-evaluate only still-current or freshly supplied observations. Neither a correction
     * nor a clear ray can promote an old memory into a new observation.
     * @param previous last personal observation of this visit or null
     * @return current personal symbols and explicitly supplied memories
     * @throws IllegalArgumentException for invalid eyesight, position, overlapping or oversized masks */
    public Patch resolve(Patch previous) {
        if (show.size()>SIDE*SIDE/8 || hide.size()>SIDE*SIDE/8)
            throw new IllegalArgumentException("Oversized sight correction");
        var visible=BitSet.valueOf(show.toByteArray());
        var hidden=BitSet.valueOf(hide.toByteArray());
        var cells=changes.cells().toCharArray();
        if (hidden.intersects(visible)
                || !(eye.x()>=0 && eye.x()<changes.width() && eye.y()>=0 && eye.y()<changes.height()))
            throw new IllegalArgumentException("Invalid observation");
        for (int i=0;i<cells.length;i++) {
            if (changes.remembered(i)) continue;
            if (hidden.get(i)) cells[i]='?';
            else if (previous!=null && cells[i]=='?') {
                int old=PersonalMap.index(previous,changes.left()+i%SIDE,changes.top()+i/SIDE);
                if (old>=0 && !previous.remembered(old)) cells[i]=previous.cells().charAt(old);
            }
        }
        var terrain=patch(cells).released(definitions);
        new Visibility(terrain,eye,strength,(x,y,symbol)->visible.set(PersonalMap.index(changes,x,y)),changes);
        for (int i=0;i<cells.length;i++) if (!visible.get(i) && !changes.remembered(i)) cells[i]='?';
        return patch(cells);
    }

    /** Preserve the coordinate system and explicit memories throughout this step.
     * @param cells permitted values
     * @return bounded window */
    private Patch patch(char[] cells) {
        return new Patch(changes.left(),changes.top(),new String(cells),changes.memory(),changes.width(),changes.height(),changes.edges());
    }
}
