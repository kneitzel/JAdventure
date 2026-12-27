package org.jadv.client;

import org.jadv.protocol.Actor;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Selections are scoped to one play screen and uninterrupted personal observations. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Targets {
    /** Own public label. */
    private final String self;
    /** Freshly released observations, in server order. */
    private final Map<String,Actor> visible=new LinkedHashMap<>();
    /** Display labels that need a local suffix, including shared figures. */
    private java.util.Set<String> duplicates=java.util.Set.of();
    /** Selected observation. */
    private Actor target;
    /** Independent pinned observation. */
    private Actor focus;
    /** Nonpersistent inspection. */
    private Actor hover;
    /** Local safety switch. */
    boolean protect=true;

    /** @param actors full authorised view */
    void update(List<Actor> actors) {
        visible.clear();
        duplicates=duplicates(actors);
        for (var a:actors) if (a.reference()>0 || a.observation()==0 && self.equals(a.name())) visible.put(a.key(),a);
        target=refresh(target);
        focus=refresh(focus);
        hover=refresh(hover);
    }

    /** Identify ambiguous labels within the current release only.
     * @param actors authorised appearances
     * @return repeated labels */
    static java.util.Set<String> duplicates(List<Actor> actors) {
        var seen=new java.util.HashSet<String>();
        var repeated=new java.util.HashSet<String>();
        for (var actor:actors) if (!seen.add(actor.name())) repeated.add(actor.name());
        return repeated;
    }

    /** Disambiguate namesakes without assigning a persistent label.
     * @param actor current appearance
     * @param repeated labels requiring a local suffix
     * @return public label for the map or surroundings */
    static String label(Actor actor,java.util.Set<String> repeated) {
        return repeated.contains(actor.name())?actor.name()+" "+actor.key():actor.name();
    }

    /** Resolve map and menu captions for the current projection.
     * @param actor displayed observation
     * @return distinguishable caption */
    String label(Actor actor) { return label(actor,duplicates); }

    /** @param old previous observation
     * @return matching observation or null on loss or replacement */
    Actor refresh(Actor old) {
        if (old==null) return null;
        var current=visible.get(old.key());
        return current!=null && current.reference()==old.reference()?current:null;
    }

    /** Resolve a displayed name only when it selects a unique personal observation.
     * @param name observation key or a label supplied by another panel
     * @return matching observation, absent for an ambiguous label */
    Actor actor(String name) {
        var direct=visible.get(name);
        if (direct!=null || name.isEmpty() || name.startsWith("#")) return direct;
        Actor match=null;
        for (var actor:visible.values()) if (actor.name().equals(name)) {
            if (match!=null) return null;
            match=actor;
        }
        return match;
    }

    /** Retain the observation across changes to its pose.
     * @return key of this exact selection or empty */
    String key() { return target==null?"":target.key(); }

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
        return a==null?"–":label(a)+(a.attitude()>0?" · freundlich":a.attitude()<0?" · feindlich":"");
    }

    /** @return status with separately released focus and inspection */
    String status() {
        return "Ziel · "+describe(target)+"\nFokus · "+describe(focus)+"\nZeiger · "+describe(hover);
    }
}
