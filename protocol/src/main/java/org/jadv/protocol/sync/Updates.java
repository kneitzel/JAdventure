package org.jadv.protocol.sync;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.codec.MemoryChanges;
import org.jadv.protocol.codec.Pieces;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Recall;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.map.PersonalMap;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.terrain.Point;

/** One recipient and visit. Only the receiver reconstructs a complete frame. */
public final class Updates {
    /** Identity shared by the issuing cursor and the current world dependency check.
     * It deliberately has no reference to a player, level or connection. */
    @lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    public static final class Mark {
        /** Row identity independent of the last checked endpoint. */
        private final Object rows;
        /** Last covered endpoint, immutable across speculative comparisons. */
        private final long through;
        /** Number of retained endpoints in the owning history. */
        private final int depth;

        /** Start an independent permission for a fresh set of rows.
         * @param through last checked endpoint
         * @param depth number of retained endpoints */
        public Mark(long through,int depth) { this(new Object(),through,depth); }

        /** Advance an unchanged observation without modifying its published base.
         * @param serial endpoint after validation
         * @return the same row identity at the new endpoint */
        public Mark advance(long serial) {
            return serial==through?this:new Mark(rows,serial,depth);
        }

        /** Check continuity from this exact publication, even after discarded forks.
         * @param serial current endpoint
         * @return whether the interval fits the retained history */
        public boolean covers(long serial) { return through<=serial && serial-through<=depth; }
    }

    /** A validated object projection from the simulation writer.
     * @param data new rows or just the current private feedback on reuse
     * @param mark world dependency identity, absent for untracked releases
     * @param steady no changed objects, including stops
     * @param expired spatial history lost for this observer */
    public record Observation(Frame data,Mark mark,boolean steady,boolean expired) {}

    /** Last frame on a receiving cursor only. */
    private Frame last;
    /** Issued immutable piece columns, shared until changed. */
    private Pieces pieces;
    /** Released positions and appearance references used for exact movement correction. */
    private Tracks tracks;
    /** Issued permission identity, never exposing the owning simulation. */
    private Mark mark;
    /** Last private feedback for suppression, independent of object reuse. */
    private String notice,gait,reply;
    /** Per-step offsets inferred solely from pairs of released positions. */
    private Map<String,Point> strides=Map.of();
    /** Number in this view stream. */
    private long sequence;
    /** Simulation step of the reference frame. */
    private long tick;
    /** Last accepted revision even after a broken terrain base. */
    private long revision;
    /** Private revision floor survives a broken sequence within the visit. */
    private Long inventoryRevision;
    /** Local movement discontinuity, never sent as a writer credential. */
    private long motion;
    /** Last sent terrain window, private to this stream. */
    private Patch terrain;

    /** Latest replacement affecting private pages outside the display, even if FX skips a frame. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private volatile long mapReset;
    /** Last issued position in the personal replacement history. */
    private long remembered;
    /** Immutable filtered source for the staged sender only. */
    private TerrainSurvey survey;
    /** Ordered local reconstruction on the receiving side only. */
    private final TerrainReader reader=new TerrainReader();

    /** Publish the receiver's complete terrain for the current step.
     * @return read-only personal projection */
    public PersonalMap.Projection projection() { return reader.projection(); }

    /** Check whether the display has missing personal history.
     * @return selection or null */
    public Recall missing() { return reader.missing(); }

    /** Report the last terrain window accepted by this stream.
     * @return current sent or received terrain, absent after removal or leaving */
    public Patch terrain() { return terrain; }

    /** Keep the stationary observation across a pan while it can cover every requested
     * current field. The caller must refresh the returned coordinates from the world.
     * @param eye confirmed sight point
     * @param view current approved display
     * @return previous bounds only, or null when a new observation region is necessary */
    public Patch anchor(Point eye,Patch view) {
        if (survey==null || !survey.eye().equals(eye)) return null;
        var bounds=survey.personal();
        if (bounds.left()==view.left() && bounds.top()==view.top()) return bounds;
        for (int i=0;i<view.cells().length();i++) {
            if (view.cells().charAt(i)!='?' && !view.remembered(i)
                    && PersonalMap.index(bounds,view.left()+i%Patch.SIDE,view.top()+i/Patch.SIDE)<0) return null;
        }
        return bounds;
    }

    /** Creates a stream without a baseline. */
    public Updates() {}

    /**
     * Stage a comparison without moving the base until the sender admits it.
     * @return private cursor sharing immutable reference values only
     */
    public Updates fork() {
        var copy=new Updates();
        copy.sequence=sequence;
        copy.tick=tick;
        copy.revision=revision;
        copy.inventoryRevision=inventoryRevision;
        copy.motion=motion;
        copy.terrain=terrain;
        copy.survey=survey;
        copy.remembered=remembered;
        copy.last=last;
        copy.pieces=pieces;
        copy.tracks=tracks;
        copy.mark=mark;
        copy.notice=notice;
        copy.gait=gait;
        copy.reply=reply;
        copy.strides=strides;
        return copy;
    }

    /** Prevent interpolation across an authoritative teleport.
     * @param current movement generation after a confirmed teleport */
    public void movement(long current) {
        if (motion!=current) invalidate();
        motion=current;
    }

    /** Discard grants and prohibit deltas across a rebuild, preserving the sequence. */
    public void invalidate() {
        terrain=null;
        survey=null;
        reader.clear();
        last=null;
        pieces=null;
        tracks=null;
        mark=null;
        notice=gait=reply=null;
        strides=Map.of();
    }

    /** Check whether the released view needs another tick without a changed row.
     * @return true for displacement or an active gesture, even at a fixed location */
    private boolean animating() {
        return !strides.isEmpty() || tracks.active();
    }

    /** Detect a change worth sending to a passive observer.
     * @param delta candidate relative to this cursor
     * @return true for a visible change or a new clock sample during motion or an active gesture */
    public boolean changed(Play delta) {
        var data=delta.frame();
        return pieces==null || delta.base()==0 || delta.items() || delta.bag() || delta.patch()!=null || delta.terrain()!=null
                || delta.tick()>tick && animating()
                || !data.actors().isEmpty() || !delta.removed().isEmpty()
                || !notice.equals(data.notice()) || !gait.equals(data.gait()) || !reply.equals(data.replyId());
    }

    /** A passive comparison can renew the same world proof without spending a
     * sequence number. Never adopt the candidate's time, camera or movement.
     * @param candidate direct fork with one completed comparison
     * @param delta candidate's unsent, empty update */
    public void retain(Updates candidate,Play delta) {
        if (sequence!=delta.base() || candidate.sequence!=sequence+1 || candidate.sequence!=delta.sequence()
                || changed(delta) || !candidate.strides.isEmpty() || !strides.isEmpty()) return;
        mark=candidate.mark;
    }

    /** Identify changes requiring withdrawal under backpressure.
     * @param delta skipped candidate during a full window
     * @return true for disappearance, reduced detail, terrain loss or an interrupted movement */
    public boolean critical(Play delta) {
        var previous=last==null?pieces:Pieces.of(last);
        if (previous==null || !delta.removed().isEmpty() || delta.base()==0) return true;
        if (!delta.retired().isEmpty()) return true;
        for (var id:delta.frame().types().keySet())
            if (previous.ground().containsKey(id) && !delta.frame().ground().containsKey(id)) return true;
        if (delta.terrain()!=null && (!delta.terrain().departed().isEmpty() || !delta.terrain().hide().isEmpty()
                || delta.terrain().edges()!=null && survey!=null && !delta.terrain().edges().containsAll(survey.personal().edges())))
            return true;
        if (delta.patch()!=null && terrain!=null) {
            var next=delta.patch();
            if (next.left()!=terrain.left() || next.top()!=terrain.top()
                    || next.width()!=terrain.width() || next.height()!=terrain.height()
                    || !next.edges().containsAll(terrain.edges())) return true;
            for (int i=0;i<terrain.cells().length();i++)
                if (terrain.cells().charAt(i)!='?' && !terrain.remembered(i)
                        && (next.cells().charAt(i)=='?' || next.remembered(i))) return true;
        }
        var motionRows=last==null?tracks:new Tracks(last.actors(),tick);
        return motionRows.critical(delta.frame().actors(),strides);
    }

    /** Read this projection cursor.
     * @return most recent issued or applied view number, zero requests a full snapshot */
    public long sequence() { return sequence; }

    /** Forget private data when the player leaves or changes. */
    public void clear() {
        invalidate();
        sequence=mapReset=0;
        tick=motion=revision=0;
        inventoryRevision=null;
    }

    /** Continue only through the tick of the next accepted frame. A changed observation
     * overrides this candidate in full, even on a sub-step correction.
     * @param actor released observation
     * @param steps elapsed simulation steps
     * @return candidate at the confirmed tick */
    private Actor advance(Actor actor,long steps) {
        if (steps==0) return actor;
        var stride=strides.get(actor.key());
        double x=actor.x(),y=actor.y();
        if (stride!=null) {
            x+=stride.x()*steps;
            y+=stride.y()*steps;
        }
        double elapsed=phase(actor.name(),actor.elapsed(),steps);
        return new Actor(actor.name(),x,y,actor.heading(),actor.action(),elapsed,actor.equipped(),
                actor.target(),actor.reference(),actor.attitude(),actor.observation(),actor.form(),actor.vocation(),actor.slots(),
                actor.gearGrades(),actor.animal(),actor.inspection(),actor.correctionEpoch(),actor.recovery(),
                actor.serviceRole(),actor.questHint(),actor.questSupplier());
    }

    /** Advance a confirmed animation, preserving same-tick corrections exactly.
     * @param name permitted label
     * @param elapsed original phase
     * @param steps simulation steps since evaluation
     * @return receiver phase */
    static double phase(String name,double elapsed,long steps) {
        return steps==0?elapsed:name.startsWith("Gestalt · ")?0:(Math.round(elapsed*20)+steps)/20.0;
    }

    /** Derive the permitted linear displacement on both peers.
     * @param old previous displacement or null
     * @param dx horizontal movement
     * @param dy vertical movement
     * @param steps confirmed tick difference
     * @return valid stride or null for a stop or discontinuity */
    static Point stride(Point old,double dx,double dy,long steps) {
        if (steps==0) return dx==0 && dy==0?old:null;
        return (dx!=0 || dy!=0) && Math.hypot(dx,dy)<=steps?new Point(dx/steps,dy/steps):null;
    }

    /** Index the previous release at a particular simulation step.
     * @param steps elapsed server ticks
     * @return observations indexed by visit-local key */
    private Map<String,Actor> actors(long steps) {
        var actors=new LinkedHashMap<String,Actor>();
        for (var actor:last.actors()) actors.put(actor.key(),advance(actor,steps));
        return actors;
    }

    /** No future waypoint is required. Derive the same displacement on both peers.
     * @param frame new confirmed observations
     * @param step new tick
     * @param full true to discard all previous motion */
    private void accept(Frame frame,long step,boolean full) {
        if (full) strides=Map.of();
        else {
            var before=actors(0);
            var next=new HashMap<String,Point>();
            long steps=step-tick;
            for (var actor:frame.actors()) {
                var old=before.get(actor.key());
                if (old==null || !old.action().equals(actor.action()) || actor.elapsed()<old.elapsed()) continue;
                double dx=actor.x()-old.x(),dy=actor.y()-old.y();
                var stride=stride(strides.get(actor.key()),dx,dy,steps);
                if (stride!=null) next.put(actor.key(),stride);
            }
            strides=next;
        }
        tick=step;
    }

    /**
     * Publish a view without terrain.
     * @param view current server projection for this recipient
     * @param step current simulation tick
     * @param confirmed issued base, client acknowledgement in pull mode or zero
     * @return complete snapshot on mismatch, otherwise changes only
     */
    public Play send(Frame view,long step,long confirmed) {
        return send(view,step,confirmed,null);
    }

    /**
     * Publish a view with an optional filtered window.
     * @param view current projection
     * @param step current simulation tick
     * @param confirmed previous issued sequence, confirmed in pull mode
     * @param window current permitted terrain
     * @return changes or a full baseline including terrain
     */
    public Play send(Frame view,long step,long confirmed,Patch window) {
        return project(new Observation(view,null,false,false),step,confirmed,window,null,null,null);
    }

    /** Build the first filtered view or the changes to the previously issued observation.
     * @param view current projection
     * @param step current simulation tick
     * @param confirmed confirmed or issued base
     * @param next filtered survey
     * @param recall optional request for personal history
     * @return ordered change */
    public Play project(Frame view,long step,long confirmed,TerrainSurvey next,Recall recall) {
        return project(view,step,confirmed,next,recall,null);
    }

    /** Include replacements observed while an earlier region was outside the issued observation.
     * @param view current projection
     * @param step current simulation tick
     * @param confirmed confirmed or issued base
     * @param next filtered survey
     * @param recall optional request for personal history
     * @param replacements visit-local history under the world writer, absent in local examples
     * @return ordered change or a filtered replacement if the history expired */
    public Play project(Frame view,long step,long confirmed,TerrainSurvey next,Recall recall,MemoryChanges replacements) {
        return publish(new Observation(view,null,false,false),step,confirmed,next,recall,replacements);
    }

    /** Offer the world an identity only if a time-only update would be safe.
     * A pending stride requires one explicit check for a stop.
     * @param confirmed acknowledged or issued base
     * @param replacements current history after all terrain grants
     * @return reusable identity or null for a full object evaluation */
    public Mark reusable(long confirmed,MemoryChanges replacements) {
        return confirmed==sequence && survey!=null && strides.isEmpty()
                && (replacements==null || replacements.covers(remembered))?mark:null;
    }

    /** Publish one verified projection. A rejected candidate never advances another cursor.
     * @param observation object rows or current metadata under an unchanged mark
     * @param step current simulation time
     * @param confirmed previous issued sequence
     * @param next filtered survey
     * @param recall explicitly requested history
     * @param replacements personal replacement history
     * @return an ordered delta or personal baseline
     * @throws IllegalStateException if unchanged rows lack a matching published base */
    public Play publish(Observation observation,long step,long confirmed,TerrainSurvey next,
                        Recall recall,MemoryChanges replacements) {
        return project(observation,step,confirmed,next.view(),next,recall,replacements);
    }

    /** Share frame comparison with the local complete-window reference.
     * @param observation current projection
     * @param step current simulation tick
     * @param confirmed confirmed or issued base
     * @param window complete display for local checks
     * @param next authorised source for sparse transmission
     * @param recall optional personal history request
     * @param replacements current personal change history
     * @return next view
     * @throws IllegalStateException if unchanged rows lack a matching published base */
    private Play project(Observation observation,long step,long confirmed,Patch window,TerrainSurvey next,
                         Recall recall,MemoryChanges replacements) {
        var view=observation.data();
        long base=pieces!=null && !observation.expired() && confirmed==sequence && (terrain==null || window!=null) ? sequence : 0;
        if (mark!=null && observation.mark()!=null && !mark.covers(observation.mark().through)) base=0;
        if ((survey==null)!=(next==null)) base=0;
        if (replacements!=null && !replacements.covers(remembered)) base=0;
        if (observation.steady() && (base==0 || mark==null || observation.mark()==null
                || observation.mark().rows!=mark.rows || !strides.isEmpty()))
            throw new IllegalStateException("Fehlende Objektbasis.");
        var delta=next==null?null:next.changes(base==0?null:survey,recall,replacements,remembered);
        remembered=replacements==null?0:replacements.revision();
        Patch patch=base==0 || !java.util.Objects.equals(terrain,window) ? window : null;
        terrain=window;
        survey=next;
        mark=observation.mark();
        notice=view.notice();
        gait=view.gait();
        reply=view.replyId();
        if (observation.steady()) {
            tick=step;
            return new Play(null,view,++sequence,base,List.of(),false,false,tick,null,patch,null,null,null,delta,null,List.of());
        }
        var movement=base==0?new Tracks.Transition(view.actors(),List.of(),Map.of())
                :tracks.compare(view.actors(),strides,tick,step);
        var previous=base==0?null:pieces;
        var rows=Pieces.changes(previous,view);
        var retired=new ArrayList<String>();
        if (previous!=null) for (var id:previous.types().keySet())
            if (!view.types().containsKey(id)) retired.add(id);
        boolean items=rows.changed(previous,retired);
        boolean bag=rows.bag(previous,retired);
        var data=new Frame(view.revision(),movement.changed(),rows.ground(),rows.types(),rows.inventory(),
                gait,notice,reply,rows.amounts(),rows.groundGrades());
        tracks=new Tracks(view.actors(),step);
        strides=movement.strides();
        tick=step;
        if (items) pieces=Pieces.of(view);
        return new Play(null,data,++sequence,base,movement.removed(),items,bag,tick,null,patch,null,null,null,delta,null,retired);
    }

    /**
     * Apply the next authorised frame or reject a broken chain.
     * @param change decoded wire changes
     * @return complete view or null when the caller must request a fresh projection
     */
    public Frame apply(Play change) {
        var data=change.frame();
        boolean full=change.base()==0;
        if (data==null || change.sequence()<=sequence || change.tick()<tick
                || !change.items() && (!data.ground().isEmpty() || !data.types().isEmpty())
                || !change.bag() && !data.inventory().isEmpty()
                || full && (!change.items() || !change.bag() || !change.removed().isEmpty())
                || data.revision()<revision
                || inventoryRevision!=null && (change.inventoryRevision()==null || change.inventoryRevision()<inventoryRevision)
                || terrain!=null && change.patch()!=null
                    && (terrain.width()!=change.patch().width() || terrain.height()!=change.patch().height())
                || !full && (last==null || change.base()!=sequence || change.sequence()!=sequence+1)) return null;
        var next=full ? new LinkedHashMap<String,Actor>() : actors(change.tick()-tick);
        for (String key : change.removed()) if (next.remove(key)==null) return null;
        var changed=new java.util.HashSet<>(change.removed());
        for (var actor : data.actors()) {
            if (!changed.add(actor.key())) return null;
            next.put(actor.key(),actor);
        }
        var frame=Pieces.apply(full?null:last,change,List.copyOf(next.values()));
        if (frame==null) return null;
        if (change.terrain()!=null) {
            try {
                terrain=reader.apply(change.terrain(),full);
            } catch (IllegalArgumentException invalid) {
                invalidate();
                return null;
            }
        } else if (full || change.patch()!=null) {
            if (full) reader.clear();
            terrain=change.patch();
        }
        accept(frame,change.tick(),full);
        last=frame;
        revision=data.revision();
        inventoryRevision=change.inventoryRevision();
        sequence=change.sequence();
        if (full || change.terrain()!=null && !change.terrain().expired().isEmpty()) mapReset=sequence;
        return last;
    }
}
