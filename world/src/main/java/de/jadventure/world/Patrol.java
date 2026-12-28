package de.jadventure.world;

import java.util.ArrayList;
import java.util.Collection;
import org.jadv.protocol.Game;
import org.jadv.protocol.Terrain;
import org.jadv.protocol.Point;

/** A short patrol through the account meadow. A landing can be deferred indefinitely. */
final class Patrol extends Npc {
    /** Centre of the initial patrol route. */
    private Point home;

    /** Respawns at the currently released patrol centre. */
    @Override Patrol respawn() { return new Patrol(geometry,home); }

    /** @return current centre for validating future steps */
    Point home() { return home; }
    /** The second walk begins with a landing only after both blocking flags are restored. */
    private static final String[] PHASES={"walk","run","fly","land","fire"};
    /** Index of the next phase. */
    private int phase;
    /** Earliest step for the next change of behaviour. */
    private long until;

    /**
     * @param map terrain used during flight and on the ground
     * @param start validated centre
     */
    Patrol(Terrain map,Point start) {
        super(map,Game.ACCOUNT_DRAGON,start,Game.DRAGON_RADIUS,new GameCharacter.PlacementId("dragon"));
        home=start;
        change(true,true,java.util.List.of());
    }

    /**
     * Keep flight and its original start through pursuit and return.
     * Combat cleanup can coincide with the first confirmed landing step.
     * @param next requested pose
     * @param tick current simulation step
     * @param restart whether to restart the requested pose
     */
    @Override void animate(String next,long tick,boolean restart) {
        if (altitude>0 && !next.equals("fly")) return;
        if (!restart && next.equals("idle") && landing()) return;
        super.animate(next,tick,restart);
    }

    /** Identify landing attempts before collecting nearby occupants.
     * @param tick current simulation step
     * @return whether the next patrol step will try to restore both blocking flags */
    boolean landingDue(long tick) { return altitude>0 && tick>=until; }

    /** End combat at the patrol centre without forcing a flying dragon onto occupied ground.
     * Flight keeps its current deadline and retries landing through the usual contact check.
     * @param tick current simulation step */
    void resetEncounter(long tick) {
        if (altitude>0) {
            before=position=home;
            threat.anchor(home);
        } else relocate(home,tick);
    }

    /**
     * @param point validated new patrol centre
     * @param tick current step
     */
    void relocate(Point point,long tick) {
        home=before=position=point;
        threat.anchor(point);
        path.clear();
        phase=0;
        until=tick+3*HZ;
        change(true,true,java.util.List.of());
        altitude=0;
        animate("idle",tick,true);
    }

    /**
     * @param tick current world step
     * @param bodies other actors, including possible landing conflicts
     */
    void step(long tick,Collection<? extends Body> bodies) {
        before=position;
        if (tick>=until) {
            String action=PHASES[phase];
            boolean grounded=!action.equals("fly");
            if (!change(grounded,grounded,bodies)) return;
            altitude=grounded?0:5;
            path.clear();
            animate(action,tick,true);
            if (!action.equals("fire")) {
                double offset=switch (phase) { case 0 -> -1.5; case 1 -> 1.5; case 2 -> -1; default -> 0; };
                var goal=new Point(home.x()+offset,home.y());
                if (Navigation.distance(position,goal)>0 && navigation(java.util.List.of()).canMove(position,goal)) {
                    path.add(goal);
                }
            }
            phase=(phase+1)%PHASES.length;
            until=tick+3*HZ;
        }
        finishLanding(tick);
        if (path.isEmpty()) return;
        var obstacles=new ArrayList<Body>();
        for (var other : bodies) {
            if (other instanceof Npc npc ? npc.blocks(this) : blocks(other)) obstacles.add(other);
        }
        advance(phase==2?3.8:1.7,obstacles);
    }
}
