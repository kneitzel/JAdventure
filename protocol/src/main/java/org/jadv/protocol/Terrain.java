package org.jadv.protocol;

import java.util.List;

/** Continuous world coordinates over a square-metre grid. Implementations own their storage. */
public interface Terrain {
    /** Retryable geometry read without a usable result. */
    class Pending extends IllegalStateException {
        /** Serialization version. */
        private static final long serialVersionUID=1L;

        /** Describe the pending read without including hidden data.
         * @param message reason for retry */
        protected Pending(String message) { super(message); }
    }

    /** Prove that the entire inclusive rectangle contains no optical cover, including overhangs.
     * Unavailable, partial or stale data cannot establish this proof.
     * @param left first column
     * @param top first row
     * @param right last column
     * @param bottom last row
     * @return true only with a complete current proof, otherwise require individual rays */
    default boolean open(int left,int top,int right,int bottom) { return false; }

    /** Number of cells along a chunk edge. */
    int EDGE=32;

    /** @return current geometry generation, fixed for immutable maps */
    default long generation() { return 0; }

    /**
     * @param symbol terrain symbol
     * @return immutable server definition or null for a built-in value
     */
    default Surface type(char symbol) { return null; }

    /** @return dynamic definitions in symbol order, including unused versions */
    default List<Surface> palette() { return List.of(); }

    /** @return width in metres */
    int width();

    /** @return depth in metres */
    int height();

    /** @return fixed circular blockers in addition to the grid */
    List<Obstacle> obstacles();

    /**
     * @param x horizontal coordinate in bounds
     * @param y depth coordinate in bounds
     * @return terrain symbol under the point
     */
    char cell(double x,double y);

    /**
     * @param x cell column
     * @param y cell row
     * @return whether the cell blocks travel
     */
    default boolean solid(int x,int y) {
        return solid(cell(x,y));
    }

    /** Classify travel independently of position.
     * @param value effective terrain symbol
     * @return whether the symbol blocks travel */
    default boolean solid(char value) {
        if (Surface.dynamic(value)) return !type(value).walkable();
        return switch (value) {
            case '~','#','f' -> true;
            default -> false;
        };
    }

    /**
     * @param x column in bounds
     * @param y row in bounds
     * @return whether this cell fully obstructs sight
     */
    default boolean opaque(int x,int y) {
        return opaque(cell(x,y));
    }

    /** Classify opacity independently of travel.
     * @param symbol effective terrain symbol
     * @return whether the symbol blocks sight */
    default boolean opaque(char symbol) {
        if (Surface.dynamic(symbol)) {
            var value=type(symbol);
            return value==null || value.light()==0;
        }
        return symbol=='?' || symbol=='#' || symbol=='f';
    }
}
