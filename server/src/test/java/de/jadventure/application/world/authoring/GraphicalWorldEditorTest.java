package de.jadventure.application.world.authoring;

import de.jadventure.application.world.authoring.MapDraft.Brush;
import de.jadventure.application.world.authoring.MapDraft.Layer;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify what the graphical tools write to the ordinary V2 world.
 *
 * <p>These tests use the shared grid controller and renderer without opening a native window.
 * A separate account probe checks the exported result through a regular client transport.</p>
 */
final class GraphicalWorldEditorTest {
    /** Original zero-based sample world with a 32-cell chunk boundary. */
    private static final Path SOURCE = Path.of("src/test/resources/graphical-world");
    /** Sole map in the original sample. */
    private static final WorldAddress MAP = new WorldAddress("map:lantern-yard");
    /** West cell of the cross-chunk brush stroke. */
    private static final Cell WEST = new Cell(31, 5);
    /** East cell of the cross-chunk brush stroke. */
    private static final Cell EAST = new Cell(32, 5);
    /** Separate checked output and temporary authoring documents. */
    @TempDir
    Path output;

    /** Create an isolated JUnit case using its own output directory. */
    GraphicalWorldEditorTest() {
    }

    /**
     * Place two copies, edit one occurrence in place, paint both chunks and reopen the same map.
     * @throws IOException if a checked edit or export fails
     */
    @Test
    @Tag("JADV-239")
    @Tag("JADV-239/E")
    void editsAcrossChunksAndReopensTheCheckedWorld() throws IOException {
        var original = WorldFolder.read(SOURCE);
        var draft = new WorldDraft(original);
        var grid = new MapDraft(draft, MAP);
        grid.place(new Cell(29, 3), "straight-wall", 0, "");
        grid.place(new Cell(33, 3), "straight-wall", 0, "");
        grid.rotate(1);
        grid.move(1, new Cell(32, 3));
        assertEquals(2, grid.map().terrain().decorations().size());
        assertEquals(1, grid.map().terrain().decorations().get(1).turns());
        grid.remove(1);
        assertEquals(List.of(new Cell(29, 3)), grid.map().terrain().decorations().stream().map(piece -> piece.cell()).toList());
        assertTrue(draft.undo());
        assertEquals(new Cell(32, 3), grid.map().terrain().decorations().get(1).cell());
        assertTrue(draft.redo());
        grid.paint(WEST, EAST, Brush.WALL);
        assertFalse(grid.map().terrain().isWalkable(WEST));
        assertFalse(grid.map().terrain().isWalkable(EAST));
        assertTrue(grid.map().terrain().isWalkable(new Cell(33, 5)));
        assertTrue(draft.undo());
        assertTrue(grid.map().terrain().isWalkable(WEST));
        assertTrue(grid.map().terrain().isWalkable(EAST));
        assertTrue(draft.redo());

        Path saved = output.resolve("copy");
        WorldFolder.publish(draft.catalog(), saved, List.of(WorldFolder.inputRoot(SOURCE)));
        var reopened = WorldFolder.read(saved.resolve("World.json")).open(MAP);
        assertEquals(new Cell(30, 4), reopened.map().entry("porch").orElseThrow());
        assertFalse(reopened.isCellOpen(WEST));
        assertFalse(reopened.isCellOpen(EAST));
        assertEquals("straight-wall", reopened.map().terrain().decorations().getFirst().artwork());
        assertTrue(reopened.isCellOpen(new Cell(29, 3)));
        assertTrue(original.differences(WorldFolder.read(SOURCE)).isEmpty());
    }

    /**
     * Reject stale or locked changes before the previous valid version is disturbed.
     * @throws IOException if test authoring documents cannot be written
     */
    @Test
    @Tag("JADV-239")
    @Tag("JADV-239/F")
    void reportsLockedLayersAndBadReferencesWithoutChangingTheDraft() throws IOException {
        var original = WorldFolder.read(SOURCE);
        var draft = new WorldDraft(original);
        var grid = new MapDraft(draft, MAP);
        grid.lock(Layer.BUILDINGS, true);
        String locked = assertThrows(IllegalArgumentException.class,
                () -> grid.place(WEST, "straight-wall", 0, "")).getMessage();
        assertTrue(locked.contains("/decorations") && locked.contains("Buildings layer is locked"), locked);
        grid.lock(Layer.BUILDINGS, false);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> grid.place(WEST, "unknown-piece", 0, ""))
                .getMessage().contains("/decorations/artwork"));
        String invalidGate = assertThrows(IllegalArgumentException.class,
                () -> grid.place(WEST, "straight-wall", 0, "yard")).getMessage();
        assertTrue(invalidGate.contains("/decorations/gate") && invalidGate.contains("stock door"), invalidGate);
        assertTrue(assertThrows(IOException.class, () -> grid.place(WEST, "door", 0, "missing"))
                .getMessage().contains("missing"));
        grid.lock(Layer.COLLISION, true);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> grid.paint(WEST, EAST, Brush.WALL))
                .getMessage().contains("Collision layer is locked"));
        grid.lock(Layer.COLLISION, false);
        grid.place(new Cell(30, 4), "earth", 0, "");
        var withFloor = draft.catalog();
        assertTrue(assertThrows(IOException.class, () -> grid.paint(new Cell(30, 4), EAST, Brush.WALL))
                .getMessage().contains("/terrain"));
        assertSame(withFloor, draft.catalog());
        assertTrue(draft.undo());
        Path raw = output.resolve("raw-map.json");
        Files.writeString(raw, """
                {"changes":[{"id":"map:lantern-yard","path":"/terrain","value":[]}]}
                """);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> draft.applyCatalogue(raw))
                .getMessage().contains("Use the map tools"));
        assertSame(original, draft.catalog());
        assertFalse(draft.undo());
    }

    /**
     * Apply a non-map catalogue edit and a map tool edit to the same history.
     * @throws IOException if the catalogue edit cannot be read or validated
     */
    @Test
    @Tag("JADV-239")
    @Tag("JADV-239/E")
    void sharesHistoryAcrossCatalogueAndGridTools() throws IOException {
        var original = WorldFolder.read(SOURCE)
                .merge(WorldFolder.read(Path.of("src/test/resources/editor-world")));
        var draft = new WorldDraft(original);
        var grid = new MapDraft(draft, MAP);
        grid.paint(WEST, EAST, Brush.WALL);
        var changedMap = draft.catalog();
        Path edit = output.resolve("catalogue.json");
        Files.writeString(edit, """
                {"changes":[{"id":"item:practice-blade","path":"/name","value":"Lantern Blade"}]}
                """);
        draft.applyCatalogue(edit);
        var changedDefinition = draft.catalog();
        assertEquals("Lantern Blade", changedDefinition.resolved().get("item/practice-blade").require("name", String.class));
        assertTrue(draft.undo());
        assertSame(changedMap, draft.catalog());
        assertTrue(draft.undo());
        assertSame(original, draft.catalog());
        assertTrue(draft.redo());
        assertTrue(draft.redo());
        assertSame(changedDefinition, draft.catalog());
        assertFalse(grid.map().terrain().isWalkable(EAST));
    }

    /**
     * Confirm exact canvas coordinates and independent projected collision visibility.
     * @throws IOException if the actual authored map cannot be opened
     */
    @Test
    @Tag("JADV-239")
    @Tag("JADV-239/E")
    void projectsThePaintedCellAtTheGridCoordinate() throws IOException {
        var grid = new MapDraft(new WorldDraft(WorldFolder.read(SOURCE)), MAP);
        grid.paint(WEST, EAST, Brush.WALL);
        var wall = new Cell(29, 3);
        grid.place(wall, "straight-wall", 1, "");
        var canvas = new WorldMapCanvas((from, to) -> { });
        canvas.display(grid.map(), null);
        var bounds = WorldMapCanvas.bounds(EAST);
        var wallBounds = WorldMapCanvas.bounds(wall);
        assertEquals(EAST, canvas.cellAt(bounds.x + 5, bounds.y + 5).orElseThrow());
        assertTrue(canvas.cellAt(bounds.x + 4 * WorldMapCanvas.CELL_SIZE, bounds.y + 5).isEmpty());
        int shown = render(canvas).getRGB(bounds.x + 5, bounds.y + 5);
        canvas.visible(Layer.COLLISION, false);
        assertNotEquals(shown, render(canvas).getRGB(bounds.x + 5, bounds.y + 5));
        int rotated = render(canvas).getRGB(wallBounds.x + 6, wallBounds.y + 15);
        canvas.visible(Layer.BUILDINGS, false);
        assertNotEquals(rotated, render(canvas).getRGB(wallBounds.x + 6, wallBounds.y + 15));
        assertFalse(grid.map().terrain().isWalkable(EAST));
    }

    /**
     * Show sparse terrain holes as nonwalkable when collision is the only visible ground layer.
     * @throws IOException if the sparse map cannot be created or opened
     */
    @Test
    @Tag("JADV-239")
    @Tag("JADV-239/E")
    void distinguishesMissingChunkFromWalkableFloorInCollisionLayer() throws IOException {
        var checked = new WorldDraft(WorldFolder.read(SOURCE));
        checked.apply(new AttributeMap(java.util.Map.of("changes", List.of(new AttributeMap(
                java.util.Map.of("id", MAP.value(), "path", "/terrain/1"))))));
        var map = checked.catalog().open(MAP).map();
        var canvas = new WorldMapCanvas((from, to) -> { });
        canvas.display(map, null);
        canvas.visible(Layer.TERRAIN, false);
        var west = WorldMapCanvas.bounds(WEST);
        var east = WorldMapCanvas.bounds(EAST);
        var collision = render(canvas);
        assertTrue(map.terrain().isWalkable(WEST));
        assertFalse(map.terrain().isWalkable(EAST));
        assertNotEquals(collision.getRGB(west.x + 10, west.y + 10), collision.getRGB(east.x + 10, east.y + 10));
        canvas.visible(Layer.COLLISION, false);
        var hidden = render(canvas);
        assertEquals(hidden.getRGB(west.x + 10, west.y + 10), hidden.getRGB(east.x + 10, east.y + 10));
    }

    /**
     * Capture the native component's drawing code into an in-memory image.
     * @param canvas workbench component carrying the actual map
     * @return raster with the map at its normal cell scale
     */
    private static BufferedImage render(WorldMapCanvas canvas) {
        var dimensions = canvas.getPreferredSize();
        canvas.setSize(dimensions);
        var image = new BufferedImage(dimensions.width, dimensions.height, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            canvas.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }
}
