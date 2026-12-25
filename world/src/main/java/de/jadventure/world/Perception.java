package de.jadventure.world;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.Actor;
import org.jadv.protocol.Point;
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

    /** Observer vision. */
    Sight sight;
    /** Identity keys never leave the server for anonymous observations. */
    private final Map<Object,Seen> seen=new HashMap<>();
    /** Monotonic ordinal avoids reassigning a name to another actor on a delta. */
    private long next;

    /** @param vision individual eyesight */
    Perception(int vision) {
        revise(vision);
    }

    /** @param vision effective sight, zero for full blindness */
    void revise(int vision) {
        seen.clear();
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
        var old=seen.get(key);
        if (old!=null && old.generation==terrain.generation() && old.weight==size.weight && old.period==tick/2 && old.from.equals(eye) && old.to.equals(point)) return old;
        var detail=sight.detail(terrain,eye,point,size,old!=null);
        if (detail==HIDDEN) {
            seen.remove(key);
            return null;
        }
        var result=new Seen(old==null || old.detail!=detail?++next:old.alias,detail,eye,point,terrain.generation(),size.weight,tick/2);
        seen.put(key,result);
        return result;
    }

    /**
     * @param candidates actors in the current search area
     * @param loose ground pieces in the current search area
     */
    void retain(java.util.Collection<? extends Body> candidates,Set<String> loose) {
        seen.keySet().removeIf(key -> key instanceof String && !loose.contains(key));
        seen.keySet().removeIf(key -> key instanceof Body && !(key instanceof Patrol) && !candidates.contains(key));
    }

    /** @param key departed or transferred entity */
    void forget(Object key) { seen.remove(key); }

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
        var observation=observe(map,eye,body,body.position,size,tick);
        if (observation==null) return null;
        var raw=body.view(tick,Set.of());
        boolean named=observation.detail==IDENTITY;
        boolean outline=observation.detail==OUTLINE;
        String label=named?raw.name():(outline?"Gestalt":body instanceof Patrol?"Drache":"Mensch")+" · "+observation.alias;
        return new Actor(label,raw.x(),raw.y(),outline?0:raw.heading(),outline?"idle":raw.action(),
                outline?0:raw.elapsed(),named?Set.copyOf(worn):Set.of(),null,observation.alias,
                !named?0:body instanceof Patrol?-1:body instanceof Npc && org.jadv.protocol.Game.SMITH.equals(label)?1:0);
    }

    /**
     * @param map authoritative terrain
     * @param eye player position
     * @param item offered item or null for a light
     * @param point world location
     * @param tick simulation step
     * @param ground permitted positions
     * @param types permitted types
     * @return whether the item is visible
     */
    boolean ground(Terrain map,Point eye,ItemInstance item,Point point,long tick,
                Map<String,Point> ground,Map<String,String> types) {
        var seenItem=observe(map,eye,item==null?BEACON:item.id(),point,
                item==null?BEACON:ITEMS.getOrDefault(item.typeId(),MATERIAL),tick);
        if (seenItem==null) return false;
        String key=item!=null && seenItem.detail==IDENTITY?item.id():"view-"+seenItem.alias+"-"+seenItem.detail;
        ground.put(key,point);
        types.put(key,item==null?"light":seenItem.detail==OUTLINE?"outline":item.typeId());
        return true;
    }
}
