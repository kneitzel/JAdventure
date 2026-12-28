package de.jadventure.world;

import org.jadv.protocol.Game;
import org.jadv.protocol.Terrain;
import org.jadv.protocol.Point;

import java.util.Collection;
import java.util.List;
import java.util.Random;

/** Autonomous hatchling with an independent, seedable wandering pattern and no combat target. */
final class Hatchling extends Body {
    /** Landing uses the first steps of the second walk without extending the cycle. */
    private static final List<String> PHASES = List.of("walk", "run", "fly", "land", "fire");
    /** Reproducible phase durations and travel destinations. */
    private final Random random;
    /** Current index in the movement cycle. */
    private int phase = -1;
    /** First tick of the following phase. */
    private long until;

    /**
     * Creates the dragon for a newly loaded instance.
     * @param terrain collision map
     * @param start level start point
     * @param seed random seed for deterministic tests
     */
    Hatchling(Terrain terrain, Point start, long seed) {
        super(terrain, "Drache", start, Game.DRAGON_RADIUS);
        random = new Random(seed);
    }

    /**
     * Selects an independent goal or stays still for the three-second fire effect.
     * @param tick current fixed simulation step
     * @param actors current bodies in the zone
     */
    void step(long tick, Collection<Body> actors) {
        if (tick >= until) {
            phase = (phase + 1) % PHASES.size();
            String next = PHASES.get(phase);
            until = tick + (next.equals("fire") ? 3 * HZ : random.nextInt(52, 94));
            target = null;
            path.clear();
            animate(next, tick, true);
        }
        finishLanding(tick);
        double speed = switch (PHASES.get(phase)) {
            case "run" -> 3.8;
            case "fly" -> 4.4;
            case "fire" -> 0;
            default -> 1.7;
        };
        if (speed == 0) return;
        if (path.isEmpty()) chooseGoal(actors);
        if (!path.isEmpty() && !advance(speed, actors)) {
            path.clear();
            chooseGoal(actors);
        }
    }

    /**
     * Picks an unobstructed direction instead of following a player.
     * @param actors potential blockers
     */
    private void chooseGoal(Collection<Body> actors) {
        Navigation navigation = navigation(actors);
        target = null;
        boolean original=geometry instanceof org.jadv.protocol.MapData map && map.rows().isEmpty();
        double marginX = original ? 7 : Game.DRAGON_RADIUS;
        double marginY = original ? 5 : Game.DRAGON_RADIUS;
        for (int attempt = 0; attempt < 36; attempt++) {
            double angle = random.nextDouble() * Math.TAU;
            double length = random.nextDouble(2, 9);
            Point goal = new Point(position.x() + length * Math.cos(angle), position.y() + length * Math.sin(angle));
            // Keep the dragon in the meadow and within reach of the main paths.
            if (goal.x() >= marginX && goal.x() <= geometry.width()-marginX
                    && goal.y() >= marginY && goal.y() <= geometry.height()-marginY
                    && navigation.canMove(position, goal)) {
                target = goal;
                path.add(goal);
                return;
            }
        }
    }
}
