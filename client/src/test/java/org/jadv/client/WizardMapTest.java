package org.jadv.client;

import org.jadv.protocol.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.jadv.protocol.Wizard.data;
import static org.junit.jupiter.api.Assertions.*;

/** Verify bounded read-only loading and isolated preferences without touching native windows. */
@Tag("JADV-59")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class WizardMapTest {
    /** Complete a non-square instance and separately request a detailed boundary tile. */
    @Test void completeAndDetail() {
        var map = new WizardMap(data("level", "Probe", "width", 270, "height", 265));
        var tiles = List.of(new WizardMap.Tile(0, 0), new WizardMap.Tile(256, 0),
                new WizardMap.Tile(0, 256), new WizardMap.Tile(256, 256));
        for (var tile : tiles) {
            assertEquals(tile, map.next());
            region(map, tile, 'f', 1, true);
        }
        assertEquals(4, map.regions);
        assertEquals(4, map.loaded);
        assertTrue(map.details.isEmpty());
        var tile = map.tile(new Point(269.5, 264.5));
        assertEquals(tiles.getLast(), tile);
        region(map, tile, 'f', 1, false);
        var image = map.details.get(tile);
        assertEquals(14, image.getWidth());
        assertEquals(9, image.getHeight());
        assertEquals(TerrainTile.builtInColour('f'), image.getRGB(13, 0) & 0xFFFFFF);
        assertEquals(image.getRGB(13, 0), map.overview.getRGB(269, 0));
    }

    /** Ignore a later rectangle when it is on a different geometry generation, then restart it. */
    @Test void geometryChangesDuringCompleteLoad() {
        var map = new WizardMap(data("level", "Probe", "width", 270, "height", 265));
        var first = map.next();
        region(map, first, 'g', 1, true);
        region(map, first, 'g', 1, false);
        region(map, map.next(), '~', 2, true);
        assertEquals(first, map.next());
        assertEquals(0, map.loaded);
        assertTrue(map.details.isEmpty());
        assertEquals(TerrainTile.DARK, map.overview.getRGB(0, 264) & 0xFFFFFF);
        region(map, first, '~', 2, true);
        assertEquals(1, map.loaded);
        assertEquals(TerrainTile.builtInColour('~'), map.overview.getRGB(0, 264) & 0xFFFFFF);
        assertThrows(IllegalArgumentException.class, () -> region(map, first, 'g', 1, true));
    }

    /** Preserve technical identities and remaining time, reject malformed pagination. */
    @Test void entityRows() {
        var map = new WizardMap(data("level", "Probe", "width", 300, "height", 300));
        var row = data("kind", "vacant", "key", "n-site-2", "label", "Kappe", "x", 12.5, "y", 30.5, "seconds", 32);
        assertEquals(-1, map.entities(data("offset", 0, "total", 1, "version", 1, "rows", List.of(row)), 0));
        assertEquals(new WizardMap.Entity("vacant", "n-site-2", "", "Kappe", new Point(12.5, 30.5), 32), map.entities.getFirst());
        assertThrows(IllegalArgumentException.class,
                () -> map.entities(data("offset", 1, "total", 2, "version", 1, "rows", List.of()), 1));
        assertEquals(1, map.entities.size());
    }

    /** Save only coordinates, geometry and zoom in a private character profile.
     * @param root isolated test profile
     * @throws IOException if the file cannot be written
     */
    @Test void preferences(@TempDir Path root) throws IOException {
        var map = new WizardMap(data("level", "Probe", "width", 300, "height", 300));
        var robin = root.resolve("jme/wizard-robin.txt");
        var mira = root.resolve("jme/wizard-mira.txt");
        var saved = new WizardPreference(new WindowBounds(-500, 35, 760, 550), new Point(34.5, 21.5), 3);
        saved.save(robin);
        assertEquals(saved, WizardPreference.read(robin, map));
        assertEquals(new Point(150, 150), WizardPreference.read(mira, map).centre());
        assertFalse(Files.exists(mira));
        assertEquals("-500 35 760 550 34.5 21.5 3.0", Files.readString(robin).strip());
        Files.writeString(robin, "1 2 520 360 NaN 12 2");
        assertNull(WizardPreference.read(robin, map).bounds());
    }

    /** Build the same clipped rectangle an authorised server can return.
     * @param map destination map
     * @param tile requested origin
     * @param symbol synthetic geometry
     * @param revision terrain version
     * @param complete whether the request advances full loading
     */
    private static void region(WizardMap map, WizardMap.Tile tile, char symbol, long revision, boolean complete) {
        int width = Math.min(WizardMap.SIDE, map.width - tile.x());
        int height = Math.min(WizardMap.SIDE, map.height - tile.y());
        map.region(data("x", tile.x(), "y", tile.y(), "width", width, "height", height,
                "version", revision, "cells", String.valueOf(symbol).repeat(width * height)), tile, complete);
    }
}
