package de.jadventure.world;

import org.jadv.protocol.Actor;
import org.jadv.protocol.MapData;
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
    /** Current level collision geometry, including hidden barriers. */
    final MapData geometry;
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
    private double heading = 20;
    /** Current animation identifier. */
    private String action = "idle";
    /** Tick on which this animation started. */
    private long started;

    /**
     * Spawns an actor.
     * @param terrain server collision map
     * @param name display name
     * @param position valid initial location
     * @param radius ground footprint radius
     */
    Body(MapData terrain, String name, Point position, double radius) {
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
            action = next;
            started = tick;
        }
    }

    /**
     * Builds public state without private inventory data.
     * @param tick server step
     * @param equipped visible item IDs
     * @return detached network snapshot
     */
    Actor view(long tick, Set<String> equipped) {
        return new Actor(name, position.x(), position.y(), heading, action,
                (tick - started) / (double) HZ, Set.copyOf(equipped), target);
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
        Point next = path.getFirst();
        double dx = next.x() - position.x();
        double dy = next.y() - position.y();
        double fraction = Math.min(1, speed / HZ / distance(position, next));
        Point end = fraction == 1 ? next : new Point(position.x() + dx * fraction, position.y() + dy * fraction);
        if (!navigation(actors).canMove(position, end)) return false;
        for (Body other : actors) {
            if (other != this && !Navigation.separated(position.x() - other.before.x(),
                    position.y() - other.before.y(), end.x() - other.position.x(),
                    end.y() - other.position.y(), radius + other.radius)) {
                return false;
            }
        }
        heading = Math.toDegrees(Math.atan2(dx, -dy));
        position = end;
        if (fraction == 1) path.removeFirst();
        return true;
    }
}
