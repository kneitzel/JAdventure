package org.jadv.client;

import org.jadv.protocol.Actor;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Selections are scoped to one play screen and uninterrupted personal observations. */
final class Targets {
    /** Own public label. */
    private final String self;
    /** Freshly released observations, in server order. */
    private final Map<String,Actor> visible=new LinkedHashMap<>();
    /** Selected observation. */
    private Actor target;
    /** Independent pinned observation. */
    private Actor focus;
    /** Nonpersistent inspection. */
    private Actor hover;
    /** Local safety switch. */
    boolean protect=true;

    /** @param self own public label */
    Targets(String self) { this.self=self; }

    /** @param actors full authorised view */
    void update(List<Actor> actors) {
        visible.clear();
        for (var a:actors) if (a.reference()>0 || self.equals(a.name())) visible.put(a.name(),a);
        target=refresh(target);
        focus=refresh(focus);
        hover=refresh(hover);
    }

    /** @param old previous observation
     * @return matching observation or null on loss or replacement */
    Actor refresh(Actor old) {
        if (old==null) return null;
        var current=visible.get(old.name());
        return current!=null && current.reference()==old.reference()?current:null;
    }

    /** @param name displayed name
     * @return current observation or null */
    Actor actor(String name) { return visible.get(name); }

    /** @param name selected row */
    void select(String name) { target=actor(name); }

    /** @param name actor under pointer */
    void inspect(String name) { hover=actor(name); }

    /** @return current primary label */
    String selected() { return target==null?"":target.name(); }

    /** Remember or clear an independent focus. */
    void pin() { focus=target; }

    /** Jump to the surviving focus. */
    void recall() { target=focus; }

    /** @param previous reverse cycle */
    void cycle(boolean previous) {
        var enemies=visible.values().stream().filter(a->a.attitude()<0).toList();
        if (enemies.isEmpty()) return;
        int i=enemies.indexOf(target);
        target=enemies.get(i<0?(previous?enemies.size()-1:0):Math.floorMod(i+(previous?-1:1),enemies.size()));
    }

    /** @return current permitted attack reference or zero */
    long attack() {
        return target==null || target.attitude()==0 || protect && target.attitude()>0?0:target.reference();
    }

    /** @param a authorised observation
     * @return released text */
    private String describe(Actor a) {
        return a==null?"–":a.name()+(a.attitude()>0?" · freundlich":a.attitude()<0?" · feindlich":"");
    }

    /** @return status with separately released focus and inspection */
    String status() {
        return "Ziel · "+describe(target)+"\nFokus · "+describe(focus)+"\nZeiger · "+describe(hover);
    }
}
