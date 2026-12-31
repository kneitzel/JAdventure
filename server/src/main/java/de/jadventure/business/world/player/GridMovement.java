package de.jadventure.business.world.player;

import de.jadventure.business.world.area.Map.Cell;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Finds routes through the cells currently available to an admitted player.
 *
 * <p>Pass a cell-availability predicate captured for the current admitted player.
 * {@link #route(Cell, Cell, Predicate)} searches for a route to an exact cell and
 * {@link #routeTo(Cell, Predicate, Predicate)} permits a set of acceptable destinations.
 * A route contains steps after the starting position. If the starting cell already meets the
 * goal, an empty route can be a successful result. An unreachable goal also yields an empty
 * route. An empty optional means the bounded search reached its work limit.</p>
 */
public final class GridMovement {
    /** Cap the cells examined in one request while the world services are locked. */
    private static final int SEARCH_LIMIT = 16_384;
    /** Neighbor offsets in order of preference for equally short routes. */
    private static final List<Cell> DIRECTIONS = List.of(
            new Cell(1, 0), new Cell(0, 1), new Cell(-1, 0), new Cell(0, -1));

    /** Routes require no shared or persistent state. */
    private GridMovement() {
    }

    /**
     * Find the shortest route without diagonals, in deterministic neighbor order.
     * @param start last confirmed cell
     * @param target requested destination other than the start
     * @param open whether a cell is inside the grid and currently usable
     * @return empty optional when the work limit is reached, otherwise the ordered route
     *     with no cells when the destination is unreachable
     */
    public static Optional<Deque<Cell>> route(Cell start, Cell target, Predicate<Cell> open) {
        if (!open.test(target)) {
            return Optional.of(new ArrayDeque<>());
        }
        return routeTo(start, target::equals, open);
    }

    /**
     * Find the shortest route to any legal destination, using the same ordered search and work limit.
     * @param start last confirmed cell
     * @param reaches whether the cell meets the caller's destination rule
     * @param open whether a cell is inside the grid and currently usable
     * @return empty optional at the search limit, otherwise the ordered route or an empty route
     */
    public static Optional<Deque<Cell>> routeTo(Cell start, Predicate<Cell> reaches, Predicate<Cell> open) {
        var route = new ArrayDeque<Cell>();
        if (reaches.test(start)) {
            return Optional.of(route);
        }
        var remaining = new ArrayDeque<Cell>();
        var previous = new HashMap<Cell, Cell>();
        remaining.add(start);
        previous.put(start, start);

        while (!remaining.isEmpty()) {
            Cell cell = remaining.removeFirst();
            for (Cell direction : DIRECTIONS) {
                var next = new Cell(cell.x() + direction.x(), cell.y() + direction.y());
                if (!previous.containsKey(next) && open.test(next)) {
                    if (previous.size() == SEARCH_LIMIT) {
                        return Optional.empty();
                    }
                    previous.put(next, cell);
                    if (reaches.test(next)) {
                        for (Cell step = next; !step.equals(start); step = previous.get(step)) {
                            route.addFirst(step);
                        }
                        return Optional.of(route);
                    }
                    remaining.addLast(next);
                }
            }
        }
        return Optional.of(route);
    }

    /** Timing of one cardinal step for each supported gait. */
    @Getter
    @Accessors(fluent = true)
    public enum Gait {
        /** Walk two cells per second when driven at the required cadence. */
        WALK(Duration.ofMillis(500)),
        /** Run four cells per second when driven at the required cadence. */
        RUN(Duration.ofMillis(250));

        /** Minimum time between confirmed steps in monotonic nanoseconds. */
        private final long stepNanos;

        /**
         * Set the step duration for this gait.
         * @param stepDuration minimum time for one cell
         */
        Gait(Duration stepDuration) {
            stepNanos = stepDuration.toNanos();
        }
    }
}
