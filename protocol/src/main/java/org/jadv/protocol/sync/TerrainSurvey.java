package org.jadv.protocol.sync;

import com.google.protobuf.ByteString;
import java.io.ByteArrayOutputStream;
import java.util.BitSet;
import org.jadv.protocol.codec.MemoryChanges;
import org.jadv.protocol.codec.Recall;
import org.jadv.protocol.codec.TerrainDelta;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.map.PersonalMap;
import org.jadv.protocol.map.SightStep;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.codec.TerrainDelta.*;
import static org.jadv.protocol.map.Patch.SIDE;

/** Server-authorised terrain for one recipient. Never encode the source windows directly.
 * @param eye confirmed observation point
 * @param strength eyesight percentage
 * @param personal private observation including previous exploration
 * @param mixed same region with temporary grants
 * @param view display window used for resource checks and recall */
public record TerrainSurvey(Point eye,int strength,Patch personal,Patch mixed,Patch view) {
    /** Collect ordered protobuf fixed32 values with a 16-bit index followed by a symbol. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Cells extends ByteArrayOutputStream {
        /** Add one granted symbol.
         * @param i row-major index
         * @param value released version */
        private void add(int i,char value) {
            write(i);
            write(i>>>8);
            write(value);
            write(value>>>8);
        }

        /** Freeze this layer.
         * @return immutable packed fields */
        private ByteString packed() { return ByteString.copyFrom(buf,0,count); }
    }

    /** Identify the observation origin independent of camera movement.
     * @return packed coordinates */
    private int origin() { return pair(personal.left(),personal.top()); }

    /** Locate the requested display.
     * @return packed coordinates */
    private int viewport() { return pair(view.left(),view.top()); }

    /** Select a current symbol without promoting private memory.
     * @param window approved layer
     * @param index row-major index or minus one outside the previous window
     * @return current symbol or unknown */
    private static char current(Patch window,int index) {
        return index<0 || window.remembered(index)?'?':window.cells().charAt(index);
    }

    /** Compare absolute coordinates, never adjacent unreleased cells.
     * @param previous last issued observation or null on entry
     * @param request separately requested missing memories
     * @param replacements personal replacements made between observations
     * @param cursor position in that history at the last delivery
     * @return sparse updates or null when nothing changed */
    TerrainDelta changes(TerrainSurvey previous,Recall request,MemoryChanges replacements,long cursor) {
        boolean first=previous==null;
        boolean moved=first || !eye.equals(previous.eye);
        boolean adjusted=first || strength!=previous.strength;
        boolean observation=moved || adjusted || !personal.equals(previous.personal);
        boolean sharing=first || !mixed.equals(previous.mixed);
        boolean recall=first || request!=null && request.left()==view.left() && request.top()==view.top();
        var revised=new BitSet();
        var expired=first || replacements==null?ByteString.EMPTY:replacements.collect(cursor,personal,revised);
        var discovered=first?ByteString.EMPTY:discoveries(previous,recall?request:null);
        var marks=view.rememberedDoors();
        var remembered=first ? (marks.isEmpty()?null:marks)
                : (!marks.equals(previous.view.rememberedDoors()) ? marks : null);
        if (!observation && !sharing && !recall && viewport()==previous.viewport()
                && expired.isEmpty() && discovered.isEmpty() && remembered==null) return null;

        var own=new Cells();
        var shared=new Cells();
        var mapped=new Cells();
        var lost=new BitSet();
        if (observation || sharing) {
            for (int i=0;i<SIDE*SIDE;i++) {
                int old=first?-1:PersonalMap.index(previous.personal,personal.left()+i%SIDE,personal.top()+i/SIDE);
                char before=old<0?'?':current(previous.personal,old);
                char now=current(personal,i);
                if (now!='?' && now!=before) own.add(i,now);
                char borrowed=now=='?'?current(mixed,i):'?';
                char prior=old<0 || before!='?'?'?':current(previous.mixed,old);
                if (borrowed!='?' && borrowed!=prior) shared.add(i,borrowed);
                if (borrowed=='?' && prior!='?') lost.set(i);
                // A short observation may have begun and ended between issued frames.
                if (personal.remembered(i) && !(recall && viewport()==origin() && (first || request.needs(i)))
                        && (old<0?borrowed!='?' || revised.get(i):previous.personal.cells().charAt(old)!=personal.cells().charAt(i)))
                    mapped.add(i,personal.cells().charAt(i));
            }
        }
        var edges=personal.edges();
        var replacement=first ? (edges.isEmpty()?null:edges) : (edges.equals(previous.personal.edges()) ? null : edges);
        var delta=new TerrainDelta(origin(),viewport(),first?pair(view.width()-1,view.height()-1):-1,
                moved?eye:null,adjusted?strength:-1,own.packed(),shared.packed(),mapped.packed(),
                recall?history(first?null:request):null,ByteString.EMPTY,ByteString.EMPTY,bytes(lost),expired,discovered,replacement,remembered);
        return observation?correct(delta,first?null:previous.personal):delta;
    }

    /** A distant, stationary display can acquire private history between two polls
     * even if the observer has already returned to the original location.
     * @param previous previously issued display
     * @param request simultaneous explicit recall for this viewport or null
     * @return new private values outside the observation and the requested selection */
    private ByteString discoveries(TerrainSurvey previous,Recall request) {
        if (viewport()==origin() || view.equals(previous.view)) return ByteString.EMPTY;
        var result=new Cells();
        for (int i=0;i<SIDE*SIDE;i++) {
            if (!view.remembered(i) || request!=null && request.needs(i)) continue;
            int x=view.left()+i%SIDE,y=view.top()+i/SIDE;
            if (PersonalMap.index(personal,x,y)>=0) continue;
            int old=PersonalMap.index(previous.view,x,y);
            if (old>=0 && previous.view.cells().charAt(old)!=view.cells().charAt(i))
                result.add(i,view.cells().charAt(i));
        }
        return result.packed();
    }

    /** Read exclusively from personal memory. A borrowed view cannot supply this answer.
     * @param request null for the initial window
     * @return sparse private values */
    private ByteString history(Recall request) {
        var result=new Cells();
        var memory=viewport()==origin()?personal:view;
        for (int i=0;i<SIDE*SIDE;i++) {
            if (memory.remembered(i) && (request==null || request.needs(i)))
                result.add(i,memory.cells().charAt(i));
        }
        return result.packed();
    }

    /** Replay the exact released geometry, correcting only disagreements. Concealment
     * may remove evidence on another ray, so apply negative corrections first.
     * @param delta candidate with no corrections
     * @param previous previously issued personal observation
     * @return corrected candidate */
    private TerrainDelta correct(TerrainDelta delta,Patch previous) {
        var step=delta.step(personal.width(),personal.height(),eye,strength,personal.edges());
        var predicted=previous!=null && delta.retains(pair(previous.left(),previous.top()))
                ?previous:step.resolve(previous);
        var hide=new BitSet();
        for (int i=0;i<SIDE*SIDE;i++) if (current(predicted,i)!='?' && current(personal,i)=='?') hide.set(i);
        var hidden=bytes(hide);
        if (!hide.isEmpty()) predicted=new SightStep(step.changes(),eye,strength,step.definitions(),
                ByteString.EMPTY,hidden).resolve(previous);
        var show=new BitSet();
        for (int i=0;i<SIDE*SIDE;i++) if (current(predicted,i)=='?' && current(personal,i)!='?') show.set(i);
        if (hide.isEmpty() && show.isEmpty()) return delta;
        return delta.corrected(bytes(show),hidden);
    }
}
