package org.jadv.client.combat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.message.Actor;

/** Selections are scoped to one play screen and uninterrupted personal observations. */
@lombok.RequiredArgsConstructor
@lombok.experimental.Accessors(fluent=true)
public final class Targets {
    /** Own public label. */
    private final String self;
    /** Freshly released observations, in server order. */
    private final Map<String,Actor> visible=new LinkedHashMap<>();
    /** Display labels that need a local prefix, including shared figures. */
    private java.util.Set<String> duplicates=java.util.Set.of();
    /** Selected observation. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private Actor target;
    /** Independent pinned observation. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private Actor focus;
    /** Nonpersistent inspection. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private Actor hover;
    /** Local safety switch. */
    boolean protect=true;

    /** Reconcile selections and focus with the newest release.
     * @param actors full authorised view */
    public void update(List<Actor> actors) {
        visible.clear();
        duplicates=duplicates(actors);
        for (var a:actors) if (a.reference()>0 || a.lootCorpse() || a.observation()==0 && self.equals(a.name())) visible.put(a.key(),a);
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
     * @param repeated labels requiring a local prefix
     * @return public label for the map or surroundings */
    static String label(Actor actor,java.util.Set<String> repeated) {
        return actor.observation()!=0 && repeated.contains(actor.name())?actor.key()+"  "+actor.name():actor.name();
    }

    /** Resolve map and menu captions for the current projection.
     * @param actor displayed observation
     * @return distinguishable caption */
    String label(Actor actor) { return label(actor,duplicates); }

    /** Retain the latest pose only for an uninterrupted observation.
     * @param old previous observation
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

    /** Select a personal observation, clearing a lost or ambiguous choice.
     * @param name selected row */
    public void select(String name) { target=actor(name); }

    /** Select only the admitted player, even if a namesake remains during withdrawal. */
    void selectSelf() { target=visible.get(self); }

    /** Inspect a personal observation independently of selection.
     * @param name actor under pointer */
    void inspect(String name) { hover=actor(name); }

    /** Read the public label without its temporary key.
     * @return current primary label */
    String selected() { return target==null?"":target.name(); }

    /** Remember or clear an independent focus. */
    void pin() { focus=target; }

    /** Jump to the surviving focus. */
    void recall() { target=focus; }

    /** Cycle hostile observations in server order.
     * @param previous reverse cycle */
    void cycle(boolean previous) {
        var enemies=visible.values().stream().filter(a->a.attitude()<0 && a.reference()>0).toList();
        if (enemies.isEmpty()) return;
        int i=enemies.indexOf(target);
        target=enemies.get(i<0?(previous?enemies.size()-1:0):Math.floorMod(i+(previous?-1:1),enemies.size()));
    }

    /** Apply the local safety switch to the current relationship.
     * @return current permitted attack reference or zero */
    public long attack() {
        return target==null || !target.harmfulTarget() || protect && target.attitude()>0?0:target.reference();
    }

    /** Display the released relationship consistently in lists and labels.
     * @param attitude signed relationship
     * @return localised suffix, empty for neutral actors
     */
    static String relationship(int attitude) {
        return attitude > 0 ? " · freundlich" : attitude < 0 ? " · feindlich" : "";
    }

    /** Format only details from the released appearance.
     * @param a authorised observation
     * @return released text */
    public static String describe(Actor a) {
        if (a==null) return "–";
        String key=a.observation()==0?"Ich":a.key();
        int life=inspectedLife(a);
        String health=life<0?"":" · Leben "+life+" %";
        return key+"  "+a.name()+(a.returning()?" · Heimkehr":"")+health+relationship(a.attitude());
    }

    /** @param actor selected or highlighted observation @return its personally released life percentage, or -1 */
    static int inspectedLife(Actor actor) {
        if (actor==null || actor.observation()==0) return -1;
        if (actor.recovery()!=null) return actor.recovery().lifePercent();
        return actor.inspection()==null?-1:actor.inspection().lifePercent();
    }
}
