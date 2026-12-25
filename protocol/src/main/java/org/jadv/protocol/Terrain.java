package org.jadv.protocol;

import java.util.List;

/** Continuous world coordinates over a square-metre grid. Implementations own their storage. */
public interface Terrain {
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
        char value=cell(x,y);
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
        char symbol=cell(x,y);
        if (Surface.dynamic(symbol)) return type(symbol).light()==0;
        return symbol=='#' || symbol=='f';
    }
}
