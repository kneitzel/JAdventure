package org.jadv.client.exploration;

import com.google.protobuf.ByteString;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import com.jme3.system.NullRenderer;
import java.awt.image.BufferedImage;
import java.util.BitSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.render.scene.PersonalSceneTest;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.map.PersonalMap;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The same synthetic projection drives the scene graph and the actual exploration raster. */
@Tag("JADV-147")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class FacetsTest {
    /** Standing observer close to two page edges. */
    private final Actor self = new Actor("Lia", 29.5, 29.5, 0, "idle", 0, Set.of(), null);
    /** Synthetic owner of this visit. */
    private final Hero hero = new Hero(UUID.randomUUID(), self.name(), "human");
    /** Real camera without an OpenGL context. */
    private final CameraRig rig = new CameraRig();
    /** View registry of one client. */
    private final RenderManager manager = new RenderManager(new NullRenderer());
    /** First field of the page starting at 32 / 32 on a 65 by 33 rectangle. */
    private static final int INDEX = 32 * Patch.SIDE + 32;
    /** A window with no released symbols. */
    private static final String EMPTY = "?".repeat(Patch.SIDE * Patch.SIDE);
    /** Display marker at the centre of the default test projection. */
    private static final Point PLAYER = new Point(29.5, 29.5);

    /**
     * Start with one unchanged release. Vary only the supplied display and confirmed definitions.
     * @param scene personal scene
     * @param patch filtered display
     * @param definitions current definitions
     * @return cropped floor, or null without renderable fields
     */
    private Node show(PersonalScene scene, Patch patch, Map<Character, Surface> definitions) {
        rig.layout(960, 600, new Tools.Box(0, 0, 960, 600));
        rig.accept(self, patch);
        var play = PersonalSceneTest.release(1, null, Map.of(), self);
        scene.show(960, 600, hero, play, rig, patch, definitions);
        scene.update();
        var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
        return (Node) stage.getChild("Boden");
    }

    /**
     * Sample field 32 / 32 at four design units per metre, with a non-zero tool origin.
     * @param display current projection
     * @param definitions visible symbols
     * @return RGB of the sampled field
     */
    private int sample(Patch display, Map<Character, Surface> definitions) {
        var image = new BufferedImage(286, 286, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            ExploreMap.draw(graphics, new Tools.Box(15, 15, 256, 256), display, PLAYER, PLAYER, definitions, null);
        } finally {
            graphics.dispose();
        }
        assertEquals(0, image.getRGB(14, 14));
        assertEquals(display == null ? TerrainTile.DARK : 0xffd883, image.getRGB(143, 143) & 0xffffff);
        return image.getRGB(155, 131) & 0xffffff;
    }

    /**
     * Supply only field 32 / 32 in the last row.
     * @param symbol authorised terrain
     * @param memory whether this is an earlier observation
     * @return bounded window
     */
    private static Patch field(char symbol, boolean memory) {
        var bits = new BitSet();
        bits.set(INDEX, memory);
        return new Patch(0, 0, EMPTY.substring(0, INDEX) + symbol + EMPTY.substring(INDEX + 1),
                ByteString.copyFrom(bits.toByteArray()), 65, 33);
    }

    /** Late material arrival and permission withdrawal refresh both views even without a new pose. */
    @Test void delayedSurface() {
        var tile = new Surface((char) Surface.FIRST, "rock", 1, "Rot", "Test", "#c85148", "", false, 100, 0, 135);
        var definitions = Map.of(tile.symbol(), tile);
        var current = field(tile.symbol(), false);
        try (var scene = new PersonalScene(new DesktopAssetManager(true), manager)) {
            assertNull(show(scene, current, Map.of()));
            assertEquals(TerrainTile.DARK, sample(current, Map.of()));
            var floor = show(scene, current, definitions);
            assertEquals(1, floor.getQuantity());
            var block = (Geometry) floor.getChild(0);
            var vertices = block.getMesh().getFloatBuffer(VertexBuffer.Type.Position);
            float peak = 0;
            for (int i = 0; i < vertices.limit(); i += 3) {
                assertTrue(vertices.get(i) >= 32 && vertices.get(i) <= 33);
                assertTrue(vertices.get(i + 2) <= -32 && vertices.get(i + 2) >= -33);
                peak = Math.max(peak, vertices.get(i + 1));
            }
            assertEquals(1.35f, peak, .0001f);
            assertEquals(30, block.getMesh().getTriangleCount());
            assertEquals(0xc85148, sample(current, definitions));
            var grey = field(tile.symbol(), true);
            show(scene, grey, definitions);
            assertNull(block.getParent());
            assertEquals(0x707070, sample(grey, definitions));
            assertNull(show(scene, grey, Map.of()));
            assertEquals(TerrainTile.DARK, sample(grey, Map.of()));
        }
    }

    /** A walkable opaque field and a transparent barrier retain distinct appearance and relief. */
    @Test void independentCover() {
        char symbol = (char) Surface.FIRST;
        var patch = field(symbol, false);
        var mist = new Surface(symbol, "mist", 1, "Nebel", "Test", "#e7f8ff", "", true, 100, 0, 10000);
        var glass = new Surface(symbol, "glass", 1, "Glas", "Test", "#f0e2d5", "", false, 100, 100, 40);
        var tile = TerrainTile.read(patch, INDEX, Map.of(symbol, mist));
        assertTrue(tile.opaque());
        assertTrue(tile.walkable());
        assertEquals(2, tile.height());
        tile = TerrainTile.read(patch, INDEX, Map.of(symbol, glass));
        assertFalse(tile.opaque());
        assertFalse(tile.walkable());
        assertEquals(.4f, tile.height());
        assertTrue(TerrainTile.read(field('#', false), INDEX, Map.of()).opaque());
        assertTrue(TerrainTile.read(field('f', false), INDEX, Map.of()).opaque());
        assertFalse(TerrainTile.read(field('~', false), INDEX, Map.of()).opaque());
    }

    /** Moving the camera discards obsolete blocks. Updating one field leaves the adjacent batch intact. */
    @Test void batches() {
        var cells = "~".repeat(Patch.SIDE * Patch.SIDE);
        var all = new Patch(0, 0, cells);
        try (var scene = new PersonalScene(new DesktopAssetManager(true), manager)) {
            var floor = show(scene, all, Map.of());
            assertTrue(floor.getQuantity() < Patch.SIDE * Patch.SIDE / 64);
            for (var block : floor.getChildren()) assertEquals(64 * 4, ((Geometry) block).getMesh().getTriangleCount());
            var unaffected = floor.getChild(0);
            var corner = floor.getChild("Feld " + INDEX);
            var corrected = new Patch(0, 0, cells.substring(0, INDEX) + "#" + cells.substring(INDEX + 1));
            show(scene, corrected, Map.of());
            assertSame(floor, unaffected.getParent());
            assertNull(corner.getParent());
            rig.pan(50, 0);
            show(scene, corrected, Map.of());
            assertNull(unaffected.getParent());
            rig.centrePlayer();
            show(scene, corrected, Map.of());
            assertNotNull(floor.getChild("Feld " + INDEX));
        }
    }

    /** Display the offscreen location without inventing a marker, then clear the same tool on withdrawal. */
    @Test void offscreenPosition() {
        var image = new BufferedImage(200, 80, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        var box = new Tools.Box(0, 0, 200, 80);
        try {
            ExploreMap.draw(graphics, box, new Patch(0, 0, EMPTY), PLAYER, new Point(90, 90), Map.of(), null);
            assertEquals(TerrainTile.DARK, image.getRGB(100, 40) & 0xffffff);
            assertTrue(java.util.Arrays.stream(image.getRGB(0, 0, 200, 25, null, 0, 200))
                    .anyMatch(rgb -> (rgb & 0xffffff) == 0xffd883));
            ExploreMap.draw(graphics, box, null, null, null, Map.of(), null);
            assertTrue(java.util.Arrays.stream(image.getRGB(0, 0, 200, 80, null, 0, 200))
                    .allMatch(rgb -> (rgb & 0xffffff) == TerrainTile.DARK));
        } finally {
            graphics.dispose();
        }
    }

    /** Another observer, borrowed data, eviction and loss of the baseline cannot supply personal memory. */
    @Test void eviction() {
        var local = new PersonalMap();
        var other = new PersonalMap();
        var grey = field('c', true);
        local.replace(new Patch(0, 0, grey.cells(), grey.memory()));
        local.replace(new Patch(0, 0, field('#', false).cells()));
        var away = new Patch(192, 0, EMPTY);
        local.replace(away);
        other.replace(away);
        try (var scene = new PersonalScene(new DesktopAssetManager(true), manager)) {
            var memory = local.window(PLAYER);
            assertEquals(sample(grey, Map.of()), sample(memory, Map.of()));
            assertNotEquals(TerrainTile.DARK, sample(memory, Map.of()));
            assertEquals(TerrainTile.DARK, sample(other.window(PLAYER), Map.of()));
            var floor = show(scene, memory, Map.of());
            for (int i = 1; i <= 65; i++) {
                local.replace(new Patch(i * 48, 0, grey.cells(), grey.memory()));
            }
            var evicted = local.window(PLAYER);
            assertNull(show(scene, evicted, Map.of()));
            assertNull(floor.getParent());
            assertEquals(TerrainTile.DARK, sample(evicted, Map.of()));
            local.clear();
            assertNull(show(scene, local.window(PLAYER), Map.of()));
            assertEquals(TerrainTile.DARK, sample(local.window(PLAYER), Map.of()));
        }
    }

    /** A distant click in darkness gets a ring, with no coloured trail or terrain disclosure. */
    @Test @Tag("JADV-51") void distantMarker() {
        var image = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        var body = new Tools.Box(0, 0, 256, 256);
        try {
            var destination = ExploreMap.destination(body, PLAYER, 208, 48);
            assertEquals(new Point(49.5, 49.5), destination);
            ExploreMap.draw(graphics, body, new Patch(0, 0, EMPTY), PLAYER, PLAYER, Map.of(), destination);
            assertEquals(0xffd883, image.getRGB(215, 48) & 0xffffff);
            assertEquals(TerrainTile.DARK, image.getRGB(208, 48) & 0xffffff);
            assertEquals(TerrainTile.DARK, image.getRGB(168, 88) & 0xffffff);
        } finally {
            graphics.dispose();
        }
    }
}
