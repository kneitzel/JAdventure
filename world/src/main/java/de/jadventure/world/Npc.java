package de.jadventure.world;

import java.util.Collection;
import org.jadv.protocol.Terrain;
import org.jadv.protocol.Point;

/** Collision policy of an account-world obstacle. Only the simulation thread changes it. */
class Npc extends Body {
    /** Only active opponents can be selected. */
    final Threat threat=new Threat(this);
    /** Personal optical limit. */
    final Sight vision=new Sight(100);
    /** Stop approaching players. */
    private boolean blocksPlayers;
    /** Stop approaching non-player actors. */
    private boolean blocksNpcs;

    /**
     * @param map authoritative terrain
     * @param name public name
     * @param position validated starting point
     * @param radius ground radius
     */
    Npc(Terrain map,String name,Point position,double radius) {
        super(map,name,position,radius);
    }

    /** @return whether this location is blocked at admission */
    boolean blocksPlayers() { return blocksPlayers; }

    /**
     * @param mover approaching body
     * @return whether this obstacle prevents that body from crossing
     */
    boolean blocks(Body mover) {
        return alive() && mover.alive() && mover!=this && (mover instanceof Npc ? blocksNpcs : blocksPlayers);
    }

    /**
     * @param players requested player blocking
     * @param npcs requested NPC blocking
     * @param nearby all potentially intersecting bodies
     * @return false when the entire transition must be retried later
     */
    boolean change(boolean players,boolean npcs,Collection<? extends Body> nearby) {
        for (var body : nearby) {
            if (!body.alive() || body==this || !(body instanceof Npc ? npcs : players)) continue;
            if (Navigation.distance(position,body.position)<radius+body.radius) return false;
        }
        blocksPlayers=players;
        blocksNpcs=npcs;
        return true;
    }
}
