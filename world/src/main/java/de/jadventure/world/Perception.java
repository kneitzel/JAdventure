package de.jadventure.world;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import org.jadv.protocol.Game;
import java.util.Set;
import org.jadv.protocol.Actor;
import org.jadv.protocol.Point;
import org.jadv.protocol.ItemGrade;
import org.jadv.protocol.Terrain;
import static de.jadventure.world.Sight.Detail.*;

/** Per-character observations, never shared across sessions or used as a capability. */
final class Perception {
    /** Server optics for the patrol. */
    static final Sight.Target DRAGON=new Sight.Target(12000,125);
    /** Reference light source, with no inventory representation. */
    static final Sight.Target BEACON=new Sight.Target(2000,570);
    /** Conservative fallback for materials and small accessories. */
    private static final Sight.Target MATERIAL=new Sight.Target(200,40);
    /** Optical dimensions of supported loose equipment. */
    private static final Map<String,Sight.Target> ITEMS=Map.of(
            "sword",new Sight.Target(1000,55),"greatsword",new Sight.Target(1600,100),
            "chest",new Sight.Target(780,100),"legs",new Sight.Target(980,95),
            "shield",new Sight.Target(1100,100));

    /** Last visible observation.
     * @param alias temporary ordinal local to this observer
     * @param detail maximum allowed disclosure
     * @param from observer position
     * @param to target position
     * @param generation terrain revision
     * @param weight effective optical signature
     * @param period simulation time in tenths of a second
     */
    private record Seen(long alias,Sight.Detail detail,Point from,Point to,long generation,long weight,long period) {}

    /** Dependencies include potential targets hidden behind a remote barrier. */
    final Regions.Watch lines=new Regions.Watch(false);
    /** Loose items retain their own corridors while the actor set changes. */
    final Regions.Watch groundLines=new Regions.Watch(false);
    /** Eye of the current candidate set. */
    private Point origin;
    /** Retire an eligibility proof if another subsystem has changed a local alias. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE) @lombok.experimental.Accessors(fluent=true)
    private long aliases;
    /** Separate revision for loose objects whose identity has changed without moving. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE) @lombok.experimental.Accessors(fluent=true)
    private long groundAliases;

    /** Drop every reverse link on departure or a change of map.
     * A new search can never inherit a stamp from the old position. */
    void release() {
        lines.release();
        groundLines.release();
        origin=null;
    }

    /** Begin a new set of candidates, dropping obsolete corridors.
     * @param layout current instance
     * @param eye current position
     * @param ground whether to renew ground instead of actor dependencies */
    void begin(Terrain layout,Point eye,boolean ground) {
        if (layout!=scene) {
            seen.clear();
            borrowed.clear();
            scene=layout;
            release();
        }
        if (!eye.equals(origin)) release();
        origin=eye;
        if (layout instanceof Editions edition) (ground?groundLines:lines).scan(edition.regions);
    }

    /** Record a new, changed or revoked alias.
     * @param key personal identity, loose piece or light */
    private void changed(Object key) {
        aliases++;
        if (!(key instanceof Body)) groundAliases++;
    }

    /** Observation proofs and aliases cannot cross between two maps with the same revision. */
    private Terrain scene;

    /** Observer vision. */
    Sight sight;
    /** Identity keys never leave the server for anonymous observations. */
    private final Map<Object,Seen> seen=new HashMap<>();
    /** Provisional display aliases, never accepted by the selection resolver. */
    private final Map<Npc,Long> borrowed=new HashMap<>();
    /** Monotonic ordinal avoids reassigning a name to another actor on a delta. */
    private long next;

    /** @param vision individual eyesight */
    Perception(int vision) {
        revise(vision);
    }

    /** @param vision effective sight, zero for full blindness */
    void revise(int vision) {
        seen.clear();
        borrowed.clear();
        release();
        sight=vision==0 ? Sight.BLIND : new Sight(vision);
        range=Math.nextUp(1.04*Math.sqrt(ITEMS.values().stream().mapToDouble(sight::limit).max().orElseThrow()));
    }

    /** Largest ground range including exit hysteresis. */
    private double range;

    /** @return conservative search radius */
    double itemRange() { return range; }

    /**
     * @param terrain authoritative map
     * @param eye observing player
     * @param key internal identity
     * @param point actual location
     * @param size optical parameters
     * @param tick authoritative time
     * @return maximum public detail
     */
    private Seen observe(Terrain terrain,Point eye,Object key,Point point,Sight.Target size,long tick) {
        boolean ground=!(key instanceof Body);
        var watch=ground?groundLines:lines;
        if (terrain instanceof Editions layout) {
            if (layout!=scene || !eye.equals(origin) || watch.stamp(layout)<0) begin(layout,eye,ground);
            if (sight!=Sight.BLIND && Sight.distance(eye,point)<=sight.exit(size)) watch.cover(eye,point,0);
        } else if (terrain!=scene) {
            seen.clear();
            borrowed.clear();
            release();
            scene=terrain;
        }
        long current=watch.stamp(terrain);
        var old=seen.get(key);
        if (old!=null && old.generation==current && old.weight==size.weight && old.period==tick/2 && old.from.equals(eye) && old.to.equals(point)) return old;
        var detail=sight.detail(terrain,eye,point,size,old!=null);
        if (detail==HIDDEN) {
            if (seen.remove(key)!=null) changed(key);
            return null;
        }
        if (old==null || old.detail!=detail) changed(key);
        var result=new Seen(old==null || old.detail!=detail?++next:old.alias,detail,eye,point,current,size.weight,tick/2);
        seen.put(key,result);
        return result;
    }

    /**
     * @param candidates actors in the current search area
     * @param loose ground pieces in the current search area
     */
    void retain(java.util.Collection<? extends Body> candidates,Set<String> loose) {
        int prior=seen.size();
        if (seen.keySet().removeIf(key -> key instanceof String && !loose.contains(key))) groundAliases++;
        seen.keySet().removeIf(key -> key instanceof Body && !(key instanceof Patrol) && !candidates.contains(key));
        if (seen.size()!=prior) aliases++;
    }

    /** @param key departed or transferred entity */
    void forget(Object key) {
        if (seen.remove(key)!=null) changed(key);
        borrowed.remove(key);
    }

    /** Collect only identified NPCs included in the group sight policy.
     * @param shared approved, identified NPCs across the current group */
    void share(Set<Npc> shared) {
        seen.forEach((key,value)->{
            if (key instanceof Npc npc && value.detail==IDENTITY && (Game.ACCOUNT_DRAGON.equals(npc.name)
                    || npc.name.startsWith("Wache · ") || Game.SMITH.equals(npc.name)
                    || Game.FARMER.equals(npc.name))) shared.add(npc);
        });
    }

    /** Keep personal detail in preference to the same body in a shared overlay.
     * @param own personal actors
     * @param shared current donor releases, consumed here
     * @param tick current server time
     * @return display rows with no borrowed selection rights */
    List<Actor> combine(List<Actor> own,Set<Npc> shared,long tick) {
        if (!shared.isEmpty()) {
            var personal=new java.util.HashSet<Long>();
            for (var actor:own) personal.add(actor.reference());
            shared.removeIf(npc->seen.containsKey(npc) && personal.contains(seen.get(npc).alias));
        }
        if (borrowed.keySet().retainAll(shared)) aliases++;
        if (shared.isEmpty()) return own;
        var actors=new java.util.ArrayList<>(own);
        for (var npc:shared) {
            long alias=borrowed.computeIfAbsent(npc,ignored->{ aliases++; return ++next; });
            var view=npc.view(tick,Set.of());
            actors.add(new Actor(view.name(),view.x(),view.y(),view.heading(),view.action(),view.elapsed(),
                    Set.of(),null,0,0,alias));
        }
        return actors;
    }

    /** Test the most recent local disclosure without creating a new observation.
     * @param subject intervened character
     * @return whether the observer had a representation to invalidate */
    boolean displayed(Body subject) { return seen.containsKey(subject); }

    /** @param map current instance
     * @param eye observing player
     * @param body exact subject
     * @param size optical size
     * @param tick current step
     * @return whether that body can be identified */
    boolean identifies(Terrain map,Point eye,Body body,Sight.Target size,long tick) {
        var current=observe(map,eye,body,body.position,size,tick);
        return current!=null && current.detail==IDENTITY;
    }

    /**
     * @param map authoritative terrain
     * @param eye observing player
     * @param body other actor
     * @param size current optical parameters
     * @param tick simulation step
     * @param worn public equipment identifiers
     * @return sanitised actor or null when hidden
     */
    Actor actor(Terrain map,Point eye,Body body,Sight.Target size,long tick,Set<String> worn) {
        return actor(map, eye, body, size, tick, worn, Map.of(), Map.of());
    }

    /** @param map authoritative terrain
     * @param eye player position
     * @param body other actor
     * @param size current optical parameters
     * @param tick simulation step
     * @param worn equipment handles eligible for identity disclosure
     * @param slots matching slot bindings eligible for identity disclosure
     * @param grades matching base grades eligible for identity disclosure
     * @return sanitised actor or null when hidden */
    Actor actor(Terrain map, Point eye, Body body, Sight.Target size, long tick, Set<String> worn, Map<String,String> slots,
                Map<String,ItemGrade> grades) {
        var observation=observe(map,eye,body,body.position,size,tick);
        if (observation==null) return null;
        var raw=body.view(tick,Set.of());
        boolean named=observation.detail==IDENTITY;
        boolean outline=observation.detail==OUTLINE;
        String species = body instanceof Patrol ? "Drache" : raw.form() == null ? "Mensch" : raw.form().species();
        String label = named ? raw.name() : (outline ? "Gestalt" : species) + " · " + observation.alias;
        return new Actor(label,raw.x(),raw.y(),outline?0:raw.heading(),outline?"idle":raw.action(),
                outline?0:raw.elapsed(),named?Set.copyOf(worn):Set.of(),null,observation.alias,
                !named?0:body instanceof Patrol?-1:body instanceof Npc && org.jadv.protocol.Game.SMITH.equals(label)?1:0,
                observation.alias, named ? raw.form() : null, named ? raw.vocation() : "", named ? slots : Map.of(), named ? grades : Map.of());
    }

    /**
     * @param map authoritative terrain
     * @param eye player position
     * @param item offered item or null for a light
     * @param point world location
     * @param tick simulation step
     * @param ground permitted positions
     * @param types permitted types
     * @param grades released base grades for identified pieces
     * @return whether the item is visible
     */
    boolean ground(Terrain map,Point eye,ItemInstance item,Point point,long tick,
                Map<String,Point> ground,Map<String,String> types,Map<String,ItemGrade> grades) {
        var seenItem=observe(map,eye,item==null?BEACON:item.id(),point,
                item==null?BEACON:ITEMS.getOrDefault(item.typeId(),MATERIAL),tick);
        if (seenItem==null) return false;
        String key=item!=null && seenItem.detail==IDENTITY?item.id():"view-"+seenItem.alias+"-"+seenItem.detail;
        ground.put(key,point);
        types.put(key,seenItem.detail==OUTLINE?"outline":item==null?"light":item.typeId());
        if (item!=null && seenItem.detail==IDENTITY) grades.put(key,item.grade());
        return true;
    }
}
