package org.jadv.protocol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One socket's last complete projection. Never reuse this across recipients. */
public final class Updates {
    /** Last reconstructed or sent frame. */
    private Frame last;
    /** Number in this view stream. */
    private long sequence;
    /** Simulation step of the reference frame. */
    private long tick;
    /** Last sent terrain window, private to this stream. */
    private Patch terrain;

    /** Report the last terrain window accepted by this stream.
     * @return current sent or received terrain, absent after removal or leaving */
    public Patch terrain() { return terrain; }

    /** Creates a stream without a baseline. */
    public Updates() {}

    /** @return most recent confirmed view number, zero requests a full snapshot */
    public long sequence() { return sequence; }

    /** Forget private data when the player leaves or changes. */
    public void clear() {
        last=null;
        terrain=null;
        sequence=0;
        tick=0;
    }

    /**
     * @param actor last animation state
     * @param steps elapsed simulation steps
     * @return the same pose advanced by whole server ticks
     */
    private static Actor advance(Actor actor,long steps) {
        return new Actor(actor.name(),actor.x(),actor.y(),actor.heading(),actor.action(),
                (Math.round(actor.elapsed()*20)+steps)/20.0,actor.equipped(),actor.target(),actor.reference(),actor.attitude());
    }

    /**
     * @param steps elapsed ticks since the last frame
     * @return actor reference by unique public name
     */
    private Map<String,Actor> actors(long steps) {
        var actors=new LinkedHashMap<String,Actor>();
        for (var actor : last.actors()) actors.put(actor.name(),advance(actor,steps));
        return actors;
    }

    /**
     * @param view current server projection for this recipient
     * @param step current simulation tick
     * @param confirmed client acknowledgement or zero
     * @return complete snapshot on mismatch, otherwise changes only
     */
    public Play send(Frame view,long step,long confirmed) {
        return send(view,step,confirmed,null);
    }

    /**
     * @param view current projection
     * @param step current simulation tick
     * @param confirmed confirmed previous sequence
     * @param window current permitted terrain
     * @return changes or a full baseline including terrain
     */
    public Play send(Frame view,long step,long confirmed,Patch window) {
        long base=last!=null && confirmed==sequence && (terrain==null || window!=null) ? sequence : 0;
        var prior=base==0 ? new LinkedHashMap<String,Actor>() : actors(step-tick);
        var changed=new ArrayList<Actor>();
        for (var actor : view.actors()) {
            if (!actor.equals(prior.remove(actor.name()))) changed.add(actor);
        }
        boolean items=base==0 || !last.types().equals(view.types()) || !last.ground().equals(view.ground());
        boolean bag=base==0 || !last.inventory().equals(view.inventory());
        var data=new Frame(view.revision(),changed,items?view.ground():Map.of(),items?view.types():Map.of(),
                bag?view.inventory():Set.of(),view.gait(),view.notice(),view.replyId());
        tick=step;
        last=view;
        Patch patch=base==0 || !java.util.Objects.equals(terrain,window) ? window : null;
        terrain=window;
        return new Play(null,data,++sequence,base,List.copyOf(prior.keySet()),items,bag,tick,null,patch,null,null,null);
    }

    /**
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
                || last!=null && data.revision()<last.revision()
                || !full && (last==null || change.base()!=sequence || change.sequence()!=sequence+1)) return null;
        var next=full ? new LinkedHashMap<String,Actor>() : actors(change.tick()-tick);
        for (String key : change.removed()) if (next.remove(key)==null) return null;
        var changed=new java.util.HashSet<>(change.removed());
        for (var actor : data.actors()) {
            if (!changed.add(actor.name())) return null;
            next.put(actor.name(),actor);
        }
        last=new Frame(data.revision(),List.copyOf(next.values()),change.items()?data.ground():last.ground(),
                change.items()?data.types():last.types(),change.bag()?data.inventory():last.inventory(),
                data.gait(),data.notice(),data.replyId());
        if (full || change.patch()!=null) terrain=change.patch();
        tick=change.tick();
        sequence=change.sequence();
        return last;
    }
}
