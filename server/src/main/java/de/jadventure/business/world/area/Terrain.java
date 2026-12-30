package de.jadventure.business.world.area;

import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.model.world.AttributeMap;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Immutable walkability and sparse ground-elevation data for one rectangular map. */
@Accessors(fluent = true)
public final class Terrain {
    /** Maximum full-page width and height in cells. */
    public static final int CHUNK_SIZE = 32;
    /** Largest explicitly authored extent on either axis. */
    private static final int MAX_EXTENT = 32_768;
    /** Number of map columns. */
    @Getter
    private final int width;
    /** Number of map rows. */
    @Getter
    private final int height;
    /** Explicit definitions in file order. */
    private final java.util.Map<ChunkPosition, Chunk> chunks;
    /** Explicit nonzero ground heights in the authored order. */
    private final java.util.Map<Cell, Integer> elevations;
    /** Whether a legacy map has implicit open ground across all its bounds. */
    private final boolean implicit;

    /**
     * Create explicitly chunked terrain. Omitted chunks are unavailable.
     * @param width number of map columns
     * @param height number of map rows
     * @param chunks authored pages in file order
     * @throws IllegalArgumentException if the bounds or a chunk position or size is invalid, or pages are duplicated
     */
    public Terrain(int width, int height, List<Chunk> chunks) {
        this(width, height, chunks, List.of(), false);
    }

    /**
     * Create authored terrain with sparse confirmed ground elevations.
     * @param width number of map columns
     * @param height number of map rows
     * @param chunks authored pages in file order
     * @param elevations authored changes from the default zero surface
     * @throws IllegalArgumentException if pages or elevation cells are invalid
     */
    public Terrain(int width, int height, List<Chunk> chunks, List<Elevation> elevations) {
        this(width, height, chunks, elevations, false);
    }

    /**
     * Prepare either explicit pages or the implicit floor used by old maps.
     * @param width number of map columns
     * @param height number of map rows
     * @param chunks explicitly authored pages
     * @param elevations authored changes from the default ground height
     * @param implicit whether the entire old map is implicitly open
     * @throws IllegalArgumentException if the extent or a supplied chunk is invalid
     */
    private Terrain(int width, int height, List<Chunk> chunks, List<Elevation> elevations, boolean implicit) {
        if (width < 1 || height < 1 || (!implicit && (width > MAX_EXTENT || height > MAX_EXTENT))) {
            throw new IllegalArgumentException("Invalid terrain dimensions: " + width + " × " + height);
        }
        this.width = width;
        this.height = height;
        this.implicit = implicit;
        var index = new LinkedHashMap<ChunkPosition, Chunk>();
        for (Chunk chunk : chunks) {
            ChunkPosition position = chunk.position();
            if (!containsChunk(position) || chunk.width() != chunkExtent(width, position.x())
                    || chunk.height() != chunkExtent(height, position.y())) {
                throw new IllegalArgumentException("Invalid terrain chunk bounds: " + position);
            }
            if (index.putIfAbsent(position, chunk) != null) {
                throw new IllegalArgumentException("Duplicate terrain chunk: " + position);
            }
        }
        this.chunks = Collections.unmodifiableMap(index);
        var heights = new LinkedHashMap<Cell, Integer>();
        for (Elevation elevation : elevations) {
            if (!isWalkable(elevation.cell()) || heights.putIfAbsent(elevation.cell(), elevation.units()) != null) {
                throw new IllegalArgumentException("Invalid or repeated terrain elevation: " + elevation.cell());
            }
        }
        heights.values().removeIf(units -> units == 0);
        this.elevations = Collections.unmodifiableMap(heights);
    }

    /**
     * Preserve the completely open floor of an old map without materializing its cells.
     * @param width number of columns
     * @param height number of rows
     * @return implicit terrain for the existing map format
     * @throws IllegalArgumentException if either map dimension is nonpositive
     */
    static Terrain implicit(int width, int height) {
        return new Terrain(width, height, List.of(), List.of(), true);
    }

    /**
     * Read terrain from a map definition or use its original implicit floor.
     * @param map saved map attributes
     * @return terrain matching the saved dimensions
     * @throws IllegalArgumentException if dimensions, chunk attributes, positions or rows are missing or invalid
     * @throws ArithmeticException if a dimension or chunk index exceeds the integer range
     */
    static Terrain read(AttributeMap map) {
        int width = map.require("width", BigInteger.class).intValueExact();
        int height = map.require("height", BigInteger.class).intValueExact();
        var heights = map.values().containsKey("elevations")
                ? map.requireList("elevations", AttributeMap.class).stream().map(Elevation::read).toList() : List.<Elevation>of();
        boolean implicit = !map.values().containsKey("terrain");
        var chunks = implicit ? List.<Chunk>of()
                : map.requireList("terrain", AttributeMap.class).stream().map(Chunk::read).toList();
        return new Terrain(width, height, chunks, heights, implicit);
    }

    /**
     * Add the explicit pages to a map snapshot. Old maps keep their original shape.
     * @param attributes attributes being written by the map
     */
    void writeAttributes(java.util.Map<String, Object> attributes) {
        if (!implicit) {
            attributes.put("terrain", chunks.values().stream().map(Chunk::attributes).toList());
        }
        if (!elevations.isEmpty()) {
            attributes.put("elevations", elevations.entrySet().stream().map(entry -> new Elevation(entry.getKey(), entry.getValue()).attributes())
                    .toList());
        }
    }

    /**
     * Read the authored ground height without inferring the cell's walkability.
     * @param cell absolute map cell
     * @return explicit height or the legacy default zero
     */
    public int elevation(Cell cell) {
        return elevations.getOrDefault(cell, 0);
    }

    /**
     * Find the shared authored chunk or describe an implicit old chunk on demand.
     * @param position zero-based chunk indices
     * @return chunk if available at this address
     */
    public Optional<Chunk> chunk(ChunkPosition position) {
        if (!containsChunk(position)) {
            return Optional.empty();
        }
        if (implicit) {
            var row = ".".repeat(chunkExtent(width, position.x()));
            return Optional.of(new Chunk(position, Collections.nCopies(chunkExtent(height, position.y()), row)));
        }
        return Optional.ofNullable(chunks.get(position));
    }

    /**
     * Check the half-open terrain bounds without inferring whether it is available.
     * @param cell absolute map cell
     * @return whether the coordinates belong to this map
     */
    public boolean contains(Cell cell) {
        return cell.x() >= 0 && cell.x() < width && cell.y() >= 0 && cell.y() < height;
    }

    /**
     * Read terrain without loading any data or allowing movement into absent cells.
     * @param cell absolute map cell
     * @return whether this cell has walkable terrain
     */
    public boolean isWalkable(Cell cell) {
        return symbol(cell) == '.';
    }

    /**
     * Read the authored cell or zero for an absent chunk or out-of-bounds point.
     * @param cell absolute map cell
     * @return open floor, opaque obstacle, transparent obstacle or zero
     */
    public int symbol(Cell cell) {
        if (!contains(cell)) {
            return 0;
        }
        if (implicit) {
            return '.';
        }
        Chunk chunk = chunks.get(new ChunkPosition(cell.x() / CHUNK_SIZE, cell.y() / CHUNK_SIZE));
        return chunk == null ? 0 : chunk.rows().get(cell.y() % CHUNK_SIZE).charAt(cell.x() % CHUNK_SIZE);
    }

    /**
     * Check whether this map can contain a chunk beginning at the given indices.
     * @param position zero-based chunk indices
     * @return whether the chunk overlaps the map
     */
    private boolean containsChunk(ChunkPosition position) {
        return position.x() >= 0 && position.x() <= (width - 1) / CHUNK_SIZE
                && position.y() >= 0 && position.y() <= (height - 1) / CHUNK_SIZE;
    }

    /**
     * Measure a valid chunk axis, including its partial map edge.
     * @param extent full map width or height
     * @param index chunk index on that axis
     * @return width or height of the chunk
     */
    private static int chunkExtent(int extent, int index) {
        return Math.min(CHUNK_SIZE, extent - index * CHUNK_SIZE);
    }

    /**
     * One ground height embedded in the immutable authored terrain.
     * @param cell absolute floor coordinates
     * @param units signed height in map units
     */
    public record Elevation(Cell cell, int units) {
        /** Require an explicit cell before validating the enclosing terrain. */
        public Elevation {
            Objects.requireNonNull(cell, "elevation cell");
        }

        /**
         * Restore one authored height from its enclosing map.
         * @param attributes saved position and height
         * @return exact detached definition
         */
        private static Elevation read(AttributeMap attributes) {
            return new Elevation(Cell.read(attributes), attributes.require("z", BigInteger.class).intValueExact());
        }

        /** @return original private map authoring representation */
        private AttributeMap attributes() {
            return new AttributeMap(java.util.Map.of("x", cell.x(), "y", cell.y(), "z", units));
        }
    }

    /**
     * Address of a page within the rectangular chunk grid.
     * @param x zero-based page column
     * @param y zero-based page row
     */
    public record ChunkPosition(int x, int y) {
    }

    /**
     * A full or partial terrain page with immutable rows of open and blocked cells.
     * @param position page address in the map
     * @param rows successive rows with {@code .} open, {@code #} opaque, and {@code ~} transparent but blocked
     */
    public record Chunk(ChunkPosition position, List<String> rows) {
        /**
         * Snapshot and validate a page before checking it against the enclosing map.
         * @throws IllegalArgumentException if the rows do not form a supported rectangle or have unknown symbols
         */
        public Chunk {
            Objects.requireNonNull(position, "chunk position");
            rows = List.copyOf(rows);
            if (rows.isEmpty() || rows.size() > CHUNK_SIZE) {
                throw new IllegalArgumentException("Invalid terrain chunk height: " + position);
            }
            int width = rows.getFirst().length();
            if (width == 0 || width > CHUNK_SIZE || rows.stream()
                    .anyMatch(row -> row.length() != width || row.chars().anyMatch(cell -> cell != '.' && cell != '#' && cell != '~'))) {
                throw new IllegalArgumentException("Invalid terrain chunk rows: " + position);
            }
        }

        /** @return number of columns in this chunk */
        public int width() {
            return rows.getFirst().length();
        }

        /** @return number of rows in this chunk */
        public int height() {
            return rows.size();
        }

        /**
         * Read a page from the map's embedded attributes.
         * @param attributes saved page position and rows
         * @return immutable page
         * @throws IllegalArgumentException if the coordinates or terrain rows are missing or invalid
         * @throws ArithmeticException if a chunk index exceeds the integer range
         */
        private static Chunk read(AttributeMap attributes) {
            Cell address = Cell.read(attributes);
            return new Chunk(new ChunkPosition(address.x(), address.y()), attributes.requireList("rows", String.class));
        }

        /** @return embedded attributes for this page */
        private AttributeMap attributes() {
            return new AttributeMap(java.util.Map.of("x", position.x(), "y", position.y(), "rows", rows));
        }
    }
}
