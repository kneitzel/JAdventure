package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import de.jadventure.world.simulation.GameCharacter;
import java.util.ArrayList;
import java.util.Collection;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** A short patrol through the account meadow. A landing can be deferred indefinitely. */
public final class Patrol extends Npc {
    /** Centre of the initial patrol route. */
    private Point home;

    /** Respawns at the currently released patrol centre. */
    @Override public Patrol respawn() { return new Patrol(getGeometry(),home); }

    /** @return current centre for validating future steps */
    public Point home() { return home; }
    /** The second walk begins with a landing only after both blocking flags are restored. */
    private static final String[] PHASES={"walk","run","fly","land","fire"};
    /** Index of the next phase. */
    private int phase;
    /** Earliest step for the next change of behaviour. */
    private long until;
    /** Waypoint of the current demonstration phase, independent of combat movement. */
    private Point waypoint;

    /**
     * @param map terrain used during flight and on the ground
     * @param start validated centre
     */
    public Patrol(Terrain map,Point start) {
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
    @Override public void animate(String next,long tick,boolean restart) {
        if (getAltitude()>0 && !next.equals("fly")) return;
        if (!restart && next.equals("idle") && landing()) return;
        super.animate(next,tick,restart);
    }

    /** Identify landing attempts before collecting nearby occupants.
     * @param tick current simulation step
     * @return whether the next patrol step will try to restore both blocking flags */
    public boolean landingDue(long tick) { return getAltitude()>0 && tick>=until; }

    /** End combat at the patrol centre without forcing a flying dragon onto occupied ground.
     * Flight keeps its current deadline and retries landing through the usual contact check.
     * @param tick current simulation step */
    public void resetEncounter(long tick) {
        if (getAltitude()>0) {
            relocate(home);
            getThreat().anchor(home);
        } else relocate(home,tick);
    }

    /**
     * @param point validated new patrol centre
     * @param tick current step
     */
    public void relocate(Point point,long tick) {
        if (!outsideSettlement(point)) throw new IllegalArgumentException("Feindlicher NPC liegt im Siedlungsschutz.");
        home=point;
        relocate(point);
        getThreat().anchor(point);
        clearRoute();
        waypoint=null;
        phase=0;
        until=tick+3*HZ;
        change(true,true,java.util.List.of());
        setAltitude(0);
        animate("idle",tick,true);
    }

    /**
     * @param tick current world step
     * @param bodies other actors, including possible landing conflicts
     */
    void step(long tick,Collection<? extends Body> bodies) {
        step(tick,bodies,(goal,speed,obstacles)->{
            if (getPath().isEmpty()) setPath(navigation(java.util.List.of()).route(getPosition(),goal,0));
            if (!getPath().isEmpty()) advance(speed,obstacles);
            return getPosition().equals(goal);
        });
    }

    /** The world supplies the same guarded movement used by other autonomous bodies. */
    @FunctionalInterface public interface Motion {
        /** @param goal current waypoint
         * @param speed units per second before the terrain multiplier
         * @param obstacles possible blocking bodies
         * @return whether the waypoint has been reached or safely corrected */
        boolean move(Point goal,double speed,java.util.List<Body> obstacles);
    }

    /** @param tick current step @param bodies potential contacts @param motion movement itself */
    public void step(long tick,Collection<? extends Body> bodies,Motion motion) {
        setBefore(getPosition());
        if (tick>=until) {
            String action=PHASES[phase];
            boolean grounded=!action.equals("fly");
            if (!change(grounded,grounded,bodies)) return;
            setAltitude(grounded?0:5);
            clearRoute();
            waypoint=null;
            animate(action,tick,true);
            if (!action.equals("fire")) {
                double offset=switch (phase) { case 0 -> -1.5; case 1 -> 1.5; case 2 -> -1; default -> 0; };
                var goal=new Point(home.x()+offset,home.y());
                if (!getPosition().equals(goal)) waypoint=goal;
            }
            phase=(phase+1)%PHASES.length;
            until=tick+3*HZ;
        }
        finishLanding(tick);
        if (waypoint==null) return;
        var obstacles=new ArrayList<Body>();
        for (var other : bodies) {
            if (other instanceof Npc npc ? npc.blocks(this) : blocks(other)) obstacles.add(other);
        }
        if (motion.move(waypoint,phase==2?3.8:1.7,obstacles)) {
            waypoint=null;
            clearRoute();
        }
    }
}
