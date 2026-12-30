package de.jadventure.application.world;

import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.facade.game.client.protocol.ViewWire;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Compute a personal field of view using terrain and the active area's gate state.
 *
 * <p>Create a sight query at the viewer's cell and use it to inspect candidate cells against the distance and
 * obstruction rules. The query accepts only supported map dimensions. {@link PersonalViews} owns exploration memory and
 * deciding which entities the current visit is allowed to see.</p>
 */
final class TerrainSight {
    /** Observation distance in metres at the current character profile's strength 100. */
    static final int RANGE = 30;
    /** Maximum terrain coordinate admitted by the wire dialect. */
    private static final int MAX_AXIS = ViewWire.AXIS_LIMIT;
    /** Area holding the terrain definition. */
    private final Area area;
    /** Current confirmed eye cell. */
    private final Cell eye;
    /** Closed gates captured for this observation. */
    private final Set<Cell> closed;

    /**
     * Capture one observation's occluders against the confirmed area.
     * @param area current authorized area under its monitor
     * @param eye confirmed observer position
     * @throws IllegalArgumentException if the map exceeds the generated protocol's coordinate range
     */
    TerrainSight(Area area, Cell eye) {
        this(area, eye, null);
    }

    /**
     * Capture the personally open gates for a currently observed cell.
     * @param area active area under its monitor
     * @param eye confirmed observer position
     * @param character canonical owner of the view, or null for common gates
     * @throws IllegalArgumentException if the map exceeds the supported coordinate range
     */
    TerrainSight(Area area, Cell eye, String character) {
        if (area.map().width() > MAX_AXIS || area.map().height() > MAX_AXIS) {
            throw new IllegalArgumentException("Personal view supports map axes from 1 to 32768 cells");
        }
        this.area = area;
        this.eye = eye;
        closed = area.map().gates().entrySet().stream().filter(gate -> !area.isGateOpen(gate.getKey(), character))
                .map(Map.Entry::getValue).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Compute current personally revealed fixed symbols, including visible opaque frontier fields.
     * @return fixed terrain by packed absolute coordinate
     */
    Map<Integer, Integer> visible() {
        var visible = new HashMap<Integer, Integer>();
        for (int y = Math.max(0, eye.y() - RANGE); y <= Math.min(area.map().height() - 1, eye.y() + RANGE); y++) {
            for (int x = Math.max(0, eye.x() - RANGE); x <= Math.min(area.map().width() - 1, eye.x() + RANGE); x++) {
                var cell = new Cell(x, y);
                int symbol = area.map().terrain().symbol(cell);
                if (symbol != 0 && distanceSquared(cell) <= RANGE * RANGE && ray(cell)) {
                    visible.put(ViewWire.pair(x, y), symbol);
                }
            }
        }
        return Map.copyOf(visible);
    }

    /**
     * Determine whether a placed object is actually identifiable from this position.
     * @param cell confirmed object position
     * @param range maximum object distance
     * @return whether the object is directly visible without looking into an opaque cell
     */
    boolean sees(Cell cell, int range) {
        return distanceSquared(cell) <= range * range && !opaque(cell) && ray(cell);
    }

    /**
     * Measure the squared difference across cell centres.
     * @param cell target centre
     * @return Euclidean distance squared in map units
     */
    long distanceSquared(Cell cell) {
        long dx = (long) cell.x() - eye.x();
        long dy = (long) cell.y() - eye.y();
        return dx * dx + dy * dy;
    }

    /**
     * Trace the whole segment through crossed cells. At a grid corner both incident cells
     * must permit a line beyond them. The destination itself establishes the opaque frontier.
     * @param target candidate visible cell
     * @return whether the ray reaches the candidate
     */
    private boolean ray(Cell target) {
        if (eye.equals(target)) {
            return true;
        }
        if (opaque(eye)) {
            return false;
        }
        int x = eye.x();
        int y = eye.y();
        int dx = Math.abs(target.x() - x);
        int dy = Math.abs(target.y() - y);
        int sx = Integer.compare(target.x(), x);
        int sy = Integer.compare(target.y(), y);
        int ix = 0;
        int iy = 0;
        while (ix < dx || iy < dy) {
            int boundary = (1 + 2 * ix) * dy - (1 + 2 * iy) * dx;
            if (boundary == 0 && (opaque(new Cell(x + sx, y)) || opaque(new Cell(x, y + sy)))) {
                return false;
            }
            if (boundary <= 0) {
                x += sx;
                ix++;
            }
            if (boundary >= 0) {
                y += sy;
                iy++;
            }
            var cell = new Cell(x, y);
            if (cell.equals(target)) {
                return true;
            }
            if (opaque(cell)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Determine opacity independently of walkability and avoid looking through unavailable chunks.
     * @param cell map position
     * @return whether the cell stops a ray
     */
    private boolean opaque(Cell cell) {
        int symbol = area.map().terrain().symbol(cell);
        return symbol == 0 || symbol == '#' || closed.contains(cell);
    }
}
