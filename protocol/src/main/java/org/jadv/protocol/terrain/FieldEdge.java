package org.jadv.protocol.terrain;

import java.util.List;
import java.util.function.BiPredicate;

/**
 * An authored wall, opening or ornament attached to a whole-metre grid edge.
 * @param id stable placement key on this map
 * @param x anchor column, including the outer boundary
 * @param y anchor row, including the outer boundary
 * @param turns quarter turns from +X towards +Y
 * @param piece stable model key from the building catalogue
 * @param blocksMovement whether this edge stops movement and reach checks
 * @param blocksSight whether this edge stops sight
 */
public record FieldEdge(String id, int x, int y, int turns, String piece,
                        boolean blocksMovement, boolean blocksSight) {
    /** Maximum placement count in an authored map and one personal window. */
    public static final int LIMIT = 512;

    /** Reject unknown pieces, invalid coordinates and blocking ornaments. */
    public FieldEdge {
        var model = BuildKit.Piece.find(piece);
        if (id == null || !id.matches("[a-z0-9-]{1,48}") || model == null
                || x < 0 || y < 0 || x > 32768 || y > 32768 || turns < 0 || turns > 3
                || (blocksMovement || blocksSight) && !structural(model)) {
            throw new IllegalArgumentException("Ungültiges Wandbauteil");
        }
    }

    /**
     * @param piece declared model from the original catalogue
     * @return whether the model may have blocking rules
     */
    public static boolean structural(BuildKit.Piece piece) {
        return piece == BuildKit.Piece.STRAIGHT_WALL || piece == BuildKit.Piece.WALL_CORNER
                || piece == BuildKit.Piece.DOOR;
    }

    /**
     * @param edges placements to validate
     * @param width complete level width
     * @param height complete level height
     * @return immutable placements with their checked geometry
     */
    public static List<FieldEdge> checked(List<FieldEdge> edges, int width, int height) {
        return edges.isEmpty() ? List.of() : new FieldEdges(edges, width, height);
    }

    /** @return the unit segments this model touches */
    public List<Segment> segments() {
        return corner() ? List.of(segment(-1, 0), segment(0, 1)) : List.of(segment(1, 0));
    }

    /** @return whether the model is mounted at the join of two edges */
    public boolean corner() { return piece.equals(BuildKit.Piece.WALL_CORNER.id()); }

    /** @return model pivot in map coordinates, independent of edge blocking rules */
    public Point centre() {
        if (corner()) return new Point(x, y);
        var segment = segment(1, 0);
        return new Point(segment.x() + (segment.vertical() ? 0 : .5), segment.y() + (segment.vertical() ? .5 : 0));
    }

    /**
     * @param x local endpoint offset east
     * @param y local endpoint offset north
     * @return normalized segment after the declared rotation
     */
    private Segment segment(int x, int y) {
        int dx = switch (turns) { case 0 -> x; case 1 -> -y; case 2 -> -x; default -> y; };
        int dy = switch (turns) { case 0 -> y; case 1 -> x; case 2 -> -y; default -> -x; };
        return new Segment(this.x + Math.min(dx, 0), this.y + Math.min(dy, 0), dx == 0);
    }

    /**
     * Check both faces of every segment. A corner is released after both of its runs can be seen.
     * @param cell supplied predicate for permitted neighboring cells
     * @return whether the whole model lies at the boundary of permitted ground
     */
    public boolean beside(BiPredicate<Integer, Integer> cell) {
        for (var segment : segments()) if (!segment.beside(cell)) return false;
        return true;
    }

    /**
     * An unordered unit segment represented by its lower endpoint.
     * @param x column of the low endpoint
     * @param y row of the low endpoint
     * @param vertical true along Y, false along X
     */
    public record Segment(int x, int y, boolean vertical) {
        /** @return eastmost endpoint */ public int right() { return x + (vertical ? 0 : 1); }
        /** @return northmost endpoint */ public int top() { return y + (vertical ? 1 : 0); }

        /**
         * @param cells permitted cells in map coordinates
         * @return whether at least one adjacent cell meets the selection
         */
        public boolean beside(BiPredicate<Integer,Integer> cells) {
            return cells.test(x,y) || cells.test(x-(vertical?1:0),y-(vertical?0:1));
        }
    }
}
