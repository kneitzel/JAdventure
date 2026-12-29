package de.jadventure.world.combat;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.movement.SettlementProtection;
import de.jadventure.world.simulation.model.TurnPhase;
import de.jadventure.world.terrain.ChunkMap;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

import static de.jadventure.world.movement.Navigation.distance;

/** Continuous motion and animation of one actor owned by the zone's simulation loop. */
public class Body {
    /** Server steps per second. */
    public static final int HZ = TurnPhase.HZ;
    /** First 400 ms of the grounded walk after flight, in simulation steps. */
    private static final int LANDING_TICKS = 8;
    /** Current level collision geometry, including hidden barriers. */
    @lombok.Getter
    private final Terrain geometry;
    /** Profile or dragon name. */
    @lombok.Getter
    private final String name;
    /** Collision radius, unchanged in flight or combat. */
    @lombok.Getter
    private final double radius;
    /** Move between locations without interpolating the intervening distance.
     * @param destination new position for both ends of this step */
    public void relocate(Point destination) {
        position=java.util.Objects.requireNonNull(destination);
        before=destination;
    }

    /** Current world position. */
    @lombok.Getter @lombok.Setter
    private Point position;
    /** Position at the start of the current simulation step. */
    @lombok.Getter @lombok.Setter
    private Point before;
    /** Final requested destination, distinct from the next route point. */
    @lombok.Getter @lombok.Setter
    private Point target;
    /** Remaining waypoints. */
    @lombok.Getter @lombok.Setter
    private Deque<Point> path = new ArrayDeque<>();
    /** Heading in degrees, clockwise from north. */
    @lombok.Getter @lombok.Setter
    private double heading = 20;
    /** Elevation of the lower boundary. */
    @lombok.Getter @lombok.Setter
    private double altitude;
    /** Height of the target volume. */
    @lombok.Getter @lombok.Setter
    private double height=1.8;
    /** @return level visible to observers */
    public int combatLevel() { return 1; }

    /** @return duration of a weapon switch in steps */
    protected int switchSteps() { return 20; }

    /** @param step current simulation time
     * @return weapon speed as a percentage */
    protected int attackSpeed(long step) { return 100; }

    /** Apply a class-specific effect on a direct holy hit.
     * @param loss effective damage
     * @param step current step
     * @param policy live permissions
     * @param heal delayed healing in fixed-point units */
    protected void holyHit(long loss,long step,Combat.Policy policy,java.util.function.ObjLongConsumer<Body> heal) {
        // Untrained bodies have no secondary reaction.
    }

    /** Current balances. */
    @lombok.Getter @lombok.Setter
    private Abilities book=new Abilities(10,10,10,10);
    /** Active absorption effects. */
    @lombok.Getter
    private final java.util.List<Settlement.Ward> wards=new java.util.ArrayList<>();
    /** Active personal guards. */
    private final java.util.List<Settlement.Link> links=new java.util.ArrayList<>();
    /** Read-only view shared across hit checks. */
    private final java.util.List<Settlement.Link> protection=java.util.Collections.unmodifiableList(links);

    /** @return current protection in application order */
    public java.util.List<Settlement.Link> getLinks() { return protection; }

    /** @param link new protection */
    public void protect(Settlement.Link link) { links.add(link); }

    /** @param link exact expired protection */
    public void withdraw(Settlement.Link link) { links.remove(link); }

    /** @param protector departing source */
    public void unlink(Body protector) { links.removeIf(link->link.protector()==protector); }

    /** End all protection when leaving the current life. */
    public void clearProtection() { links.clear(); }

    /** Reflection fraction in basis points. */
    @lombok.Getter @lombok.Setter
    private int reflect;
    /** Drain fraction in basis points. */
    int drain;

    /** @return drain fraction in basis points */
    public int drain() { return drain; }
    /** Single-use prevention. */
    @lombok.Getter @lombok.Setter
    private boolean rescue;

    /** @return single participant responsible for rewards */
    public Body responsible() { return this; }

    /** @return stable participant key for deterministic draws */
    public String drawIdentity() { return "hero/"+hero; }

    /** @return whether a placement prevents combat in either role */
    public boolean combatProtected() { return false; }

    /** Create a companion at spell release for actors supporting summoning.
     * @param name display name
     * @return the new body */
    protected Body summon(String name) { throw new IllegalStateException("Keine Beschwörung möglich"); }

    /** @return whether ordinary actions are permitted */
    public boolean alive() { return book.amount("Leben")>0; }

    /** Temporary protection refreshed by the instance. */
    @lombok.Getter @lombok.Setter
    private boolean shielded;
    /** Outgoing multiplier, basis points. */
    @lombok.Getter @lombok.Setter
    private int power=10000;

    /** Personal mitigation before any external protection. */
    @lombok.Getter @lombok.Setter
    private Damage.Defence defence=new Damage.Defence(new Damage.Chances(0,0,0),0,0,0,Set.of(),java.util.List.of(),0,0);

    /** @param attacker source of an incoming strike
     * @return whether the source is strictly behind this body */
    public boolean behind(Body attacker) {
        double headingRadians=Math.toRadians(heading);
        return (attacker.position.x()-position.x())*Math.sin(headingRadians)
                -(attacker.position.y()-position.y())*Math.cos(headingRadians)<-1e-10;
    }

    /** Authenticated identity for a player body only. */
    @lombok.Getter @lombok.Setter
    private java.util.UUID hero;
    /** Opponents and stance. */
    @lombok.Getter
    private final Combat combat=new Combat();

    /** Independent spell preparation. */
    @lombok.Getter
    private final Spells spells=new Spells(this);
    /** Weapon channel independent of locomotion. */
    @lombok.Getter
    private final Actions actions=new Actions(this);
    /** Monotonic series of authorized autonomous placement corrections. */
    private long correctionEpoch;

    /** @return current protected homeward state */
    public boolean returning() { return false; }

    /** @return confirmed local discontinuity count for this incarnation */
    public long correctionEpoch() { return correctionEpoch; }

    /** @param at verified correction endpoint within this level */
    public void correct(Point at) {
        position=before=at;
        clearRoute();
        correctionEpoch++;
    }

    /** Current animation identifier. */
    private String action = "idle";
    /** Local revision for an animation switch, including a restart in the same step. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC) @lombok.experimental.Accessors(fluent=true)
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
    public Body(Terrain terrain, String name, Point position, double radius) {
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
    public void animate(String next, long tick, boolean restart) {
        if (restart || !action.equals(next)) {
            animation++;
            action = next;
            started = tick;
        }
    }

    /** Check whether the grounded walk still shows its initial landing pose.
     * @return true until the pose expires or another action replaces it */
    public boolean landing() { return action.equals("land"); }

    /**
     * Resume walking at the original deadline, even after skipped steps.
     * A combat pose or relocation already replacing the landing takes precedence.
     * @param tick current simulation step
     */
    public void finishLanding(long tick) {
        if (landing() && tick - started >= LANDING_TICKS) {
            animate("walk", started + LANDING_TICKS, true);
        }
    }

    /** @return confirmed player body form or null for a local profile or NPC */
    protected BodyForm form() { return null; }

    /** @return confirmed class key or empty for an actor without a published class appearance */
    protected String vocation() { return ""; }

    /**
     * Builds public state without private inventory data.
     * @param tick server step
     * @param equipped visible item IDs
     * @return detached network snapshot
     */
    public Actor view(long tick, Set<String> equipped) {
        return view(tick,equipped,Map.of(),Map.of());
    }

    /** @param tick server step
     * @param equipped visible item IDs
     * @param slots authorised slot bindings
     * @param grades authorised equipment grade details
     * @return detached network snapshot */
    Actor view(long tick,Set<String> equipped,Map<String,String> slots,Map<String,ItemGrade> grades) {
        return view(tick,equipped,slots,grades,null);
    }

    /** @param tick server step
     * @param equipped the owner's released equipped items
     * @param slots bindings for those items
     * @param grades grades for those items
     * @return the owner's private status attached to its own appearance */
    public Actor ownView(long tick,Set<String> equipped,Map<String,String> slots,Map<String,ItemGrade> grades) {
        return view(tick,equipped,slots,grades,new Actor.Inspection(Math.max(1,combatLevel()),lifePercent(),false));
    }

    /** @param tick server step
     * @param equipped visible item IDs
     * @param slots authorised slot bindings
     * @param grades authorised equipment grade details
     * @param inspection detached personal details, absent for unfiltered views
     * @return detached network snapshot */
    private Actor view(long tick,Set<String> equipped,Map<String,String> slots,Map<String,ItemGrade> grades,
                       Actor.Inspection inspection) {
        return new Actor(name, position.x(), position.y(), heading, presentedAction(tick),
                (tick-presentedSince(tick))/(double)HZ,equipped,target,0,0,0,form(),vocation(),slots,grades,null,inspection);
    }

    /** @return confirmed whole life percentage, zero only for a defeated body */
    public int lifePercent() {
        int life=book.amount("Leben");
        return life<=0?0:Math.clamp(Math.round(100.0*life/book.maximum("Leben")),1,100);
    }

    /** @param tick current simulation step @return display pose from authoritative state */
    public String presentedAction(long tick) { return alive()?action:"dead"; }

    /** @param tick current simulation step @return step on which the displayed pose began */
    public long presentedSince(long tick) { return started; }

    /**
     * Supplies a planner that takes the other bodies into account.
     * @param actors currently active bodies
     * @return current obstacle snapshot for this actor
     */
    public Navigation navigation(Collection<Body> actors) {
        return navigation(actors,SettlementProtection.NONE);
    }

    /**
     * @param actors currently active bodies
     * @param settlement extra movement boundary for this actor
     * @return current obstacle snapshot
     */
    public final Navigation navigation(Collection<Body> actors,SettlementProtection settlement) {
        return navigation(actors,settlement,null);
    }

    /**
     * @param actors currently active bodies
     * @param settlement protected ground to avoid
     * @param residence allowed movement area, or null
     * @return current obstacle snapshot
     */
    public final Navigation navigation(Collection<Body> actors,SettlementProtection settlement,Population.Range residence) {
        return new Navigation(geometry, radius, actors.stream().filter(b -> b != this)
                .map(b -> new Obstacle(b.name, b.position.x(), b.position.y(), b.radius)).toList(),settlement,residence);
    }

    /**
     * Advances by at most one segment. Each actor considers both current
     * placements and the simultaneous movement of bodies that have already stepped.
     * @param speed units per second
     * @param actors active bodies including this one
     * @return true on an accepted step, false when replanning is required
     */
    public boolean advance(double speed, Collection<Body> actors) {
        try { return travel(speed*factor(),actors); }
        catch (ChunkMap.Unavailable pending) { return false; }
    }

    /** Read the surface before authorizing a step.
     * @return speed multiplier at the current position
     * @throws ChunkMap.Unavailable if the starting page needs to be reloaded */
    public double factor() {
        var surface=geometry.type(geometry.cell(position.x(),position.y()));
        return surface==null?1:surface.speed()/100.0;
    }

    /** Release the previous movement when a combat approach takes over or ends. */
    public void clearRoute() {
        path.clear();
        target=null;
    }

    /** Identify the next attempted position without moving the body.
     * @param speed metres per second after surface adjustment
     * @return bounded endpoint of the next simulation step */
    public Point endpoint(double speed) {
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
    public boolean travel(double speed,Collection<Body> actors) {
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
