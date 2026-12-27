package de.jadventure.world;

import org.jadv.protocol.Actor;
import org.jadv.protocol.BodyForm;
import org.jadv.protocol.Terrain;
import org.jadv.protocol.Obstacle;
import org.jadv.protocol.Point;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.Set;

import static de.jadventure.world.Navigation.distance;

/** Continuous motion and animation of one actor owned by the zone's simulation loop. */
class Body {
    /** Server steps per second. */
    static final int HZ = 20;
    /** First 400 ms of the grounded walk after flight, in simulation steps. */
    private static final int LANDING_TICKS = 8;
    /** Current level collision geometry, including hidden barriers. */
    final Terrain geometry;
    /** Profile or dragon name. */
    final String name;
    /** Collision radius, unchanged in flight or combat. */
    final double radius;
    /** Current world position. */
    Point position;
    /** Position at the start of the current simulation step. */
    Point before;
    /** Final requested destination, distinct from the next route point. */
    Point target;
    /** Remaining waypoints. */
    Deque<Point> path = new ArrayDeque<>();
    /** Heading in degrees, clockwise from north. */
    double heading = 20;
    /** Elevation of the lower boundary. */
    double altitude;
    /** Height of the target volume. */
    double height=1.8;
    /** Resources are shared by NPCs and player characters. */
    /** Runtime class state of this incarnation. */
    final Training training=new Training(this);
    /** Current balances. */
    Abilities book=new Abilities(10,10,10,10);
    /** Active absorption effects. */
    final java.util.List<Settlement.Ward> wards=new java.util.ArrayList<>();
    /** Active personal guards. */
    final java.util.List<Settlement.Link> links=new java.util.ArrayList<>();
    /** Reflection fraction in basis points. */
    int reflect;
    /** Drain fraction in basis points. */
    int drain;
    /** Single-use prevention. */
    boolean rescue;

    /** @return single participant responsible for rewards */
    Body responsible() { return this instanceof Spells.Spirit spirit?spirit.owner:this; }

    /** @return whether ordinary actions are permitted */
    boolean alive() { return book.amount("Leben")>0; }

    /** Temporary protection refreshed by the instance. */
    boolean shielded;
    /** Outgoing multiplier, basis points. */
    int power=10000;

    /** Personal mitigation before any external protection. */
    Damage.Defence defence=new Damage.Defence(new Damage.Chances(0,0,0),0,0,0,Set.of(),java.util.List.of(),0,0);

    /** @param attacker source of an incoming strike
     * @return whether the source is strictly behind this body */
    boolean behind(Body attacker) {
        double headingRadians=Math.toRadians(heading);
        return (attacker.position.x()-position.x())*Math.sin(headingRadians)
                -(attacker.position.y()-position.y())*Math.cos(headingRadians)<-1e-10;
    }

    /** Authenticated identity for a player body only. */
    java.util.UUID hero;
    /** Opponents and stance. */
    final Combat combat=new Combat();

    /** Independent spell preparation. */
    final Spells spells=new Spells(this);
    /** Weapon channel independent of locomotion. */
    final Actions actions=new Actions(this);
    /** Current animation identifier. */
    private String action = "idle";
    /** Local revision for an animation switch, including a restart in the same step. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE) @lombok.experimental.Accessors(fluent=true)
    private long animation;
    /** Tick on which this animation started. */
    private long started;

    /**
     * Spawns an actor.
     * @param terrain server collision map
     * @param name display name
     * @param position valid initial location
     * @param radius ground footprint radius
     */
    Body(Terrain terrain, String name, Point position, double radius) {
        this.geometry = terrain;
        this.name = name;
        this.radius = radius;
        this.position = before = position;
    }

    /**
     * Chooses the animation, preserving phase across consecutive movement steps.
     * @param next desired animation
     * @param tick current time in steps
     * @param restart whether to restart even when the previous action matches
     */
    void animate(String next, long tick, boolean restart) {
        if (restart || !action.equals(next)) {
            animation++;
            action = next;
            started = tick;
        }
    }

    /** Check whether the grounded walk still shows its initial landing pose.
     * @return true until the pose expires or another action replaces it */
    boolean landing() { return action.equals("land"); }

    /**
     * Resume walking at the original deadline, even after skipped steps.
     * A combat pose or relocation already replacing the landing takes precedence.
     * @param tick current simulation step
     */
    void finishLanding(long tick) {
        if (landing() && tick - started >= LANDING_TICKS) {
            animate("walk", started + LANDING_TICKS, true);
        }
    }

    /** @return confirmed player body form or null for a local profile or NPC */
    BodyForm form() { return null; }

    /** @return confirmed class key or empty for an actor without a published class appearance */
    String vocation() { return ""; }

    /**
     * Builds public state without private inventory data.
     * @param tick server step
     * @param equipped visible item IDs
     * @return detached network snapshot
     */
    Actor view(long tick, Set<String> equipped) {
        return view(tick, equipped, java.util.Map.of(), java.util.Map.of());
    }

    /** @param tick server step
     * @param equipped visible item IDs
     * @param slots authorised slot bindings
     * @param grades authorised equipment grade details
     * @return detached network snapshot */
    Actor view(long tick, Set<String> equipped, java.util.Map<String,String> slots,
               java.util.Map<String,org.jadv.protocol.ItemGrade> grades) {
        return new Actor(name, position.x(), position.y(), heading, alive()?action:"dead",
                (tick - started) / (double) HZ, equipped, target, 0, 0, 0, form(), vocation(), slots, grades);
    }

    /**
     * Supplies a planner that takes the other bodies into account.
     * @param actors currently active bodies
     * @return current obstacle snapshot for this actor
     */
    Navigation navigation(Collection<Body> actors) {
        return new Navigation(geometry, radius, actors.stream().filter(b -> b != this)
                .map(b -> new Obstacle(b.name, b.position.x(), b.position.y(), b.radius)).toList());
    }

    /**
     * Advances by at most one segment. Each actor considers both current
     * placements and the simultaneous movement of bodies that have already stepped.
     * @param speed units per second
     * @param actors active bodies including this one
     * @return true on an accepted step, false when replanning is required
     */
    boolean advance(double speed, Collection<Body> actors) {
        try { return travel(speed*factor(),actors); }
        catch (ChunkMap.Unavailable pending) { return false; }
    }

    /** Read the surface before authorizing a step.
     * @return speed multiplier at the current position
     * @throws ChunkMap.Unavailable if the starting page needs to be reloaded */
    double factor() {
        var surface=geometry.type(geometry.cell(position.x(),position.y()));
        return surface==null?1:surface.speed()/100.0;
    }

    /** Release the previous movement when a combat approach takes over or ends. */
    void clearRoute() {
        path.clear();
        target=null;
    }

    /** Identify the next attempted position without moving the body.
     * @param speed metres per second after surface adjustment
     * @return bounded endpoint of the next simulation step */
    Point endpoint(double speed) {
        Point next=path.getFirst();
        double distance=distance(position,next);
        if (distance<=speed/HZ) return next;
        double fraction=speed/HZ/distance;
        return new Point(position.x()+(next.x()-position.x())*fraction,position.y()+(next.y()-position.y())*fraction);
    }

    /** Apply one adjusted movement segment.
     * @param speed metres per second after surface adjustment
     * @param actors potential collisions
     * @return whether the step was accepted
     * @throws ChunkMap.Unavailable when a missing page requires retrying the same step */
    boolean travel(double speed,Collection<Body> actors) {
        Point end=endpoint(speed);
        double dx=end.x()-position.x(),dy=end.y()-position.y();
        if (!navigation(actors).clearMove(position, end)) return false;
        for (Body other : actors) {
            if (other != this && !Navigation.separated(position.x() - other.before.x(),
                    position.y() - other.before.y(), end.x() - other.position.x(),
                    end.y() - other.position.y(), radius + other.radius)) {
                return false;
            }
        }
        heading = Math.toDegrees(Math.atan2(dx, -dy));
        position = end;
        if (end==path.getFirst()) path.removeFirst();
        return true;
    }
}
