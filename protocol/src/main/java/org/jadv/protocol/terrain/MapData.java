package org.jadv.protocol.terrain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Immutable terrain in world coordinates, independent of any level or playthrough.
 * @param width number of columns
 * @param height number of rows
 * @param obstacles circular scenery
 * @param rows ground cells in increasing Y order, empty for the original procedural meadow
 * @param edges authored walls, passages and decoration
 */
public record MapData(int width, int height, List<Obstacle> obstacles, List<String> rows,
                      @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FieldEdge> edges) implements Terrain {
    /**
     * @param width number of columns
     * @param height number of rows
     * @param obstacles circular scenery
     * @param rows ground without edge placements
     */
    public MapData(int width, int height, List<Obstacle> obstacles, List<String> rows) {
        this(width, height, obstacles, rows, List.of());
    }
    /** Bound client texture allocation and check the whole raster before use. */
    public MapData {
        obstacles = List.copyOf(obstacles);
        rows = List.copyOf(rows);
        if (width < 1 || height < 1 || width > 64 || height > 64 || obstacles.size() > 256
                || (!rows.isEmpty() && (rows.size() != height || rows.stream()
                        .anyMatch(row -> row.length() != width || !row.chars().allMatch(BuildKit::terrainSymbol))))) {
            throw new IllegalArgumentException("Ungültige Kartengröße oder Bodenart");
        }
        edges = edges == null ? List.of() : FieldEdge.checked(edges, width, height);
        for (Obstacle o : obstacles) {
            if (o.kind() == null || !o.kind().matches("[a-z]{1,16}") || !(o.radius() > 0 && o.radius() <= 64)
                    || !(o.x() >= 0 && o.x() < width && o.y() >= 0 && o.y() < height)) {
                throw new IllegalArgumentException("Ungültiges Kartenobjekt");
            }
        }
    }

    /** Reads one cell inside the map.
     * @param x horizontal world coordinate
     * @param y vertical world coordinate
     * @return ground symbol
     */
    public char cell(double x, double y) {
        return rows.isEmpty() ? 'g' : rows.get((int)y).charAt((int)x);
    }
}
