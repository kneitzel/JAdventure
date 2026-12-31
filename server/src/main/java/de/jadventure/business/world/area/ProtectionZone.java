package de.jadventure.business.world.area;

import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;

/**
 * Protected rectangular cells in a settlement, including the origin and excluding the far edges.
 *
 * <p>Construction checks a valid positive-sized rectangle. Use {@link #contains(Cell)} for a single
 * protected-cell check. {@link Map#allowsHarm(Cell, Cell)} applies these rectangles to harmful actions,
 * including actions that cross their boundary.</p>
 *
 * @param x first column
 * @param y first row
 * @param width number of columns in the zone
 * @param height number of rows in the zone
 */
public record ProtectionZone(int x, int y, int width, int height) {
    /**
     * Require a nonempty rectangle with nonnegative coordinates and representable edges.
     * @throws IllegalArgumentException if the rectangle is invalid
     */
    public ProtectionZone {
        if (x < 0 || y < 0 || width < 1 || height < 1 || (long) x + width > Integer.MAX_VALUE
                || (long) y + height > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid protection zone bounds");
        }
    }

    /**
     * Test the cell at or after the origin and before both opposite edges.
     * @param cell map cell
     * @return whether this zone protects the cell
     */
    public boolean contains(Cell cell) {
        return cell.x() >= x && cell.x() < x + width && cell.y() >= y && cell.y() < y + height;
    }

    /**
     * Check the segment between cell centers against the closed protection boundary.
     * @param source action origin cell
     * @param target action destination cell
     * @return whether the segment touches or enters the protected rectangle
     */
    boolean intersectsSegment(Cell source, Cell target) {
        Interval horizontal = axisInterval(source.x() + .5, target.x() + .5, x, x + width);
        Interval vertical = axisInterval(source.y() + .5, target.y() + .5, y, y + height);
        return Math.max(horizontal.start(), vertical.start()) <= Math.min(horizontal.end(), vertical.end());
    }

    /**
     * Clip an axis to the fraction of travel inside its closed bounds.
     * @param source coordinate at the start of the segment
     * @param target coordinate at the end of the segment
     * @param low included lower boundary
     * @param high included upper boundary
     * @return interval of segment fractions inside the bounds, empty when its start exceeds its end
     */
    private static Interval axisInterval(double source, double target, int low, int high) {
        if (source == target) {
            return source >= low && source <= high ? new Interval(0, 1) : new Interval(1, 0);
        }
        double first = (low - source) / (target - source);
        double second = (high - source) / (target - source);
        return new Interval(Math.max(0, Math.min(first, second)), Math.min(1, Math.max(first, second)));
    }

    /**
     * Check whether the entire protected rectangle is inside the map.
     * @param terrain enclosing terrain
     * @return whether the zone fits its bounds
     */
    boolean fits(Terrain terrain) {
        return x + width <= terrain.width() && y + height <= terrain.height();
    }

    /**
     * Read the embedded protected rectangle.
     * @param attributes saved origin and dimensions
     * @return decoded protection zone
     * @throws IllegalArgumentException if the saved bounds are missing or invalid
     * @throws ArithmeticException if an origin or dimension exceeds the integer range
     */
    static ProtectionZone read(AttributeMap attributes) {
        Cell origin = Cell.read(attributes);
        return new ProtectionZone(origin.x(), origin.y(), attributes.require("width", BigInteger.class).intValueExact(),
                attributes.require("height", BigInteger.class).intValueExact());
    }

    /** @return embedded attributes for this protection zone */
    AttributeMap attributes() {
        return new AttributeMap(java.util.Map.of("x", x, "y", y, "width", width, "height", height));
    }

    /**
     * Fractional segment interval on one axis.
     * @param start first included fraction
     * @param end last included fraction
     */
    private record Interval(double start, double end) {
    }
}
