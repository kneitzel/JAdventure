package de.jadventure.application.world.authoring;

import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.area.Terrain.Decoration;
import de.jadventure.facade.game.client.protocol.SceneArtwork;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Translate grid edits into atomically checked changes of an offline world.
 *
 * <p>Every coordinate is a zero-based cell of the selected V2 map. Painting
 * updates the rows in their owning terrain chunks. A stock placement only
 * changes the decorative layer of the map; walkability belongs to the terrain
 * and gates. Locks are checked before submitting the change to {@link
 * WorldDraft}, which owns validation and project-wide undo and redo.</p>
 */
final class MapDraft {
    /** Largest checked stroke in cells, including selections crossing chunk boundaries. */
    private static final long MAX_STROKE_CELLS = 4_096;
    /** Maximum legacy floor size the brush can expand into explicit pages. */
    private static final long MAX_IMPLICIT_CELLS = 262_144;
    /** Stock catalogue entries that alter the appearance of the construction layer. */
    private static final Set<String> STRUCTURES = Set.of("straight-wall", "wall-corner", "doorframe", "door", "passage");

    /** Complete checked authoring transaction and its history. */
    private final WorldDraft draft;
    /** Exact selected map in the checked catalog. */
    private final WorldAddress address;
    /** Authoring locks, independent of which layers are currently visible. */
    private final EnumSet<Layer> locked = EnumSet.noneOf(Layer.class);

    /**
     * Bind grid editing to one loaded map in a shared world draft.
     * @param draft checked project
     * @param address exact map definition ID
     */
    MapDraft(WorldDraft draft, WorldAddress address) {
        this.draft = draft;
        this.address = address;
    }

    /**
     * Read the selected map through the same startup path as the preview.
     * @return detached runtime map for inspection and rendering
     * @throws IOException if the map is missing or fails to start
     */
    Map map() throws IOException {
        return draft.catalog().open(address).map();
    }

    /**
     * Lock or unlock the given editing layer without changing the saved draft.
     * @param layer affected layer
     * @param lock whether to prevent subsequent edits
     */
    void lock(Layer layer, boolean lock) {
        if (lock) {
            locked.add(layer);
        } else {
            locked.remove(layer);
        }
    }

    /**
     * Paint an inclusive rectangle of actual terrain cells as one history entry.
     * @param from first selected cell
     * @param to last selected cell
     * @param brush shared terrain symbol to write
     * @throws IOException if the new world fails the common validation
     * @throws IllegalArgumentException if the rectangle is outside the editable terrain or locked
     */
    void paint(Cell from, Cell to, Brush brush) throws IOException {
        requireUnlocked(Layer.TERRAIN, "/terrain");
        requireUnlocked(Layer.COLLISION, "/terrain");
        Map map = map();
        requireCell(map, from, "/terrain");
        requireCell(map, to, "/terrain");
        int left = Math.min(from.x(), to.x());
        int top = Math.min(from.y(), to.y());
        int right = Math.max(from.x(), to.x());
        int bottom = Math.max(from.y(), to.y());
        if ((right - left + 1L) * (bottom - top + 1L) > MAX_STROKE_CELLS) {
            throw invalid("/terrain", "Select at most " + MAX_STROKE_CELLS + " cells");
        }
        var changed = new LinkedHashMap<ChunkPosition, char[][]>();
        boolean differs = false;
        for (int y = top; y <= bottom; y++) {
            for (int x = left; x <= right; x++) {
                var cell = new Cell(x, y);
                int old = map.terrain().symbol(cell);
                if (old == 0) {
                    throw invalid("/terrain", "No authored chunk at " + cell);
                }
                if (old != brush.symbol) {
                    var position = new ChunkPosition(x / Terrain.CHUNK_SIZE, y / Terrain.CHUNK_SIZE);
                    var rows = changed.computeIfAbsent(position, key -> map.terrain().chunk(key).orElseThrow().rows()
                            .stream().map(String::toCharArray).toArray(char[][]::new));
                    rows[y % Terrain.CHUNK_SIZE][x % Terrain.CHUNK_SIZE] = brush.symbol;
                    differs = true;
                }
            }
        }
        if (!differs) {
            return;
        }
        var pages = pages(map);
        changed.forEach((position, rows) -> {
            var fields = new LinkedHashMap<>(pages.get(position).values());
            fields.put("rows", java.util.Arrays.stream(rows).map(String::new).toList());
            pages.put(position, new AttributeMap(fields));
        });
        change("/terrain", List.copyOf(pages.values()));
    }

    /**
     * Place one instance of a reusable stock piece on the checked map.
     * @param cell absolute map cell
     * @param key exact shared stock catalogue key
     * @param turns rotation in quarter turns
     * @param gate optional gate bound to a visible door
     * @throws IOException if the new placement fails common validation
     * @throws IllegalArgumentException if a piece, cell, layer or rotation is invalid
     */
    void place(Cell cell, String key, int turns, String gate) throws IOException {
        Map map = map();
        requireCell(map, cell, "/decorations");
        if (!SceneArtwork.contains(key)) {
            throw invalid("/decorations/artwork", "Unknown stock piece: " + key);
        }
        requireUnlocked(Layer.of(key), "/decorations");
        if (!gate.isEmpty() && !key.equals("door")) {
            throw invalid("/decorations/gate", "Choose a stock door to bind it to a gate");
        }
        var pieces = pieces(map);
        pieces.add(decoration(new Decoration(cell, key, turns, gate)));
        change("/decorations", pieces);
    }

    /**
     * Move the exact selected placement without changing its orientation.
     * @param index placement slot in current checked map order
     * @param cell absolute destination
     * @throws IOException if the moved piece fails common validation
     * @throws IllegalArgumentException if the placement, layer or destination is invalid
     */
    void move(int index, Cell cell) throws IOException {
        Map map = map();
        requireCell(map, cell, "/decorations");
        modify(map, index, piece -> new Decoration(cell, piece.artwork(), piece.turns(), piece.gate()));
    }

    /**
     * Rotate the exact selected placement by one quarter turn.
     * @param index placement slot in current checked map order
     * @throws IOException if the rotated piece fails common validation
     * @throws IllegalArgumentException if the placement or layer is invalid
     */
    void rotate(int index) throws IOException {
        modify(map(), index, piece -> new Decoration(piece.cell(), piece.artwork(), (piece.turns() + 1) % 4, piece.gate()));
    }

    /**
     * Remove the exact selected placement while preserving other instances of its key.
     * @param index placement slot in current checked map order
     * @throws IOException if the remaining world fails common validation
     * @throws IllegalArgumentException if the placement or layer is invalid
     */
    void remove(int index) throws IOException {
        modify(map(), index, piece -> null);
    }

    /**
     * Replace or remove a single checked placement by list slot.
     * @param map current checked map
     * @param index placement slot in map order
     * @param operation edit or removal of its exact element
     * @throws IOException if the resulting candidate is invalid
     */
    private void modify(Map map, int index, UnaryOperator<Decoration> operation) throws IOException {
        var current = map.terrain().decorations();
        if (index < 0 || index >= current.size()) {
            throw invalid("/decorations", "Select a current placement");
        }
        var piece = current.get(index);
        requireUnlocked(Layer.of(piece.artwork()), "/decorations/" + index);
        var pieces = pieces(map);
        var replacement = operation.apply(piece);
        if (replacement == null) {
            pieces.remove(index);
        } else {
            pieces.set(index, decoration(replacement));
        }
        change("/decorations", pieces);
    }

    /**
     * Recover the saved placement attributes in their validated order.
     * @param map current map rendered in the editor
     * @return detached, editable copy of the exact snapshot rows
     */
    private static ArrayList<AttributeMap> pieces(Map map) {
        return new ArrayList<>(map.terrain().decorations().stream().map(MapDraft::decoration).toList());
    }

    /**
     * Index authored chunk attributes or materialize an existing implicit floor.
     * @param map current checked map
     * @return editable attribute pages in original or grid order
     * @throws IllegalArgumentException if the legacy floor is too large to materialize
     */
    private LinkedHashMap<ChunkPosition, AttributeMap> pages(Map map) {
        var source = draft.catalog().resolved().get(address.storeId());
        var pages = new LinkedHashMap<ChunkPosition, AttributeMap>();
        if (source.values().containsKey("terrain")) {
            for (var entry : source.requireList("terrain", AttributeMap.class)) {
                var position = new ChunkPosition(entry.require("x", BigInteger.class).intValueExact(),
                        entry.require("y", BigInteger.class).intValueExact());
                pages.put(position, entry);
            }
            return pages;
        }
        if ((long) map.width() * map.height() > MAX_IMPLICIT_CELLS
                || map.width() > 32_768 || map.height() > 32_768) {
            throw invalid("/terrain", "The legacy floor is too large for graphical conversion");
        }
        for (int y = 0; y <= (map.height() - 1) / Terrain.CHUNK_SIZE; y++) {
            for (int x = 0; x <= (map.width() - 1) / Terrain.CHUNK_SIZE; x++) {
                var position = new ChunkPosition(x, y);
                var chunk = map.terrain().chunk(position).orElseThrow();
                pages.put(position, new AttributeMap(java.util.Map.of("x", x, "y", y, "rows", chunk.rows())));
            }
        }
        return pages;
    }

    /**
     * Record one placement in the existing map attribute format.
     * @param piece checked-by-map decorative instance
     * @return detached placement fields
     */
    private static AttributeMap decoration(Decoration piece) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("x", piece.cell().x());
        fields.put("y", piece.cell().y());
        fields.put("artwork", piece.artwork());
        fields.put("turns", piece.turns());
        if (!piece.gate().isEmpty()) {
            fields.put("gate", piece.gate());
        }
        return new AttributeMap(fields);
    }

    /**
     * Submit a checked field update without saving or activating a world.
     * @param path existing map attribute pointer
     * @param value new data in the shared attribute format
     * @throws IOException if the entire new draft cannot be admitted
     */
    private void change(String path, Object value) throws IOException {
        var change = new AttributeMap(java.util.Map.of("id", address.value(), "path", path, "value", value));
        try {
            draft.apply(new AttributeMap(java.util.Map.of("changes", List.of(change))));
        } catch (IOException failure) {
            throw new IOException(address.value() + " " + path + ": " + failure.getMessage(), failure);
        }
    }

    /**
     * Require an actual cell on the selected map.
     * @param map bounding world definition
     * @param cell proposed cell
     * @param path affected field
     * @throws IllegalArgumentException if the cell is outside the map
     */
    private void requireCell(Map map, Cell cell, String path) {
        if (!map.contains(cell)) {
            throw invalid(path, "Cell is outside the map: " + cell);
        }
    }

    /**
     * Disallow changes to a locked layer before checking or changing data.
     * @param layer affected authored layer
     * @param path affected field
     * @throws IllegalArgumentException if the layer is locked
     */
    private void requireUnlocked(Layer layer, String path) {
        if (locked.contains(layer)) {
            throw invalid(path, layer.title + " layer is locked");
        }
    }

    /**
     * Report both the map address and field at the UI boundary.
     * @param path affected map field
     * @param reason failure cause suitable for authors
     * @return diagnostic for the rejected edit
     */
    private IllegalArgumentException invalid(String path, String reason) {
        return new IllegalArgumentException(address.value() + " " + path + ": " + reason);
    }

    /** Independently visible and lockable layers of the map authoring surface. */
    enum Layer {
        /** Base floor and the decorative ground images. */
        TERRAIN("Terrain"),
        /** Courtyard pieces used to represent buildings. */
        BUILDINGS("Buildings"),
        /** Accessories and scenery placed over authored ground. */
        DECORATION("Decoration"),
        /** Actual nonwalkable cells and closed gate positions. */
        COLLISION("Collision");

        /** Author-facing label. */
        final String title;

        /**
         * Name one authoring layer.
         * @param title title used for display and diagnostics
         */
        Layer(String title) {
            this.title = title;
        }

        /**
         * Group a checked stock placement into the layer used by the editor.
         * @param key shared catalogue identifier
         * @return layer to draw or lock
         */
        static Layer of(String key) {
            if (SceneArtwork.floor(key)) {
                return TERRAIN;
            }
            return STRUCTURES.contains(key) ? BUILDINGS : DECORATION;
        }
    }

    /** Ground brushes using the ordinary V2 terrain contract. */
    enum Brush {
        /** Walkable terrain. */
        FLOOR("Open floor", '.'),
        /** Blocked terrain which also obstructs sight. */
        WALL("Opaque obstacle", '#'),
        /** Blocked terrain that preserves sight. */
        TRANSPARENT("Transparent obstacle", '~');

        /** Label shown in the tool selector. */
        private final String label;
        /** Terrain character stored in the affected chunk. */
        final char symbol;

        /**
         * Bind one graphic brush to a valid terrain character.
         * @param label name shown to authors
         * @param symbol character in the V2 chunk format
         */
        Brush(String label, char symbol) {
            this.label = label;
            this.symbol = symbol;
        }

        /** {@inheritDoc} */
        @Override
        public String toString() {
            return label;
        }
    }
}
