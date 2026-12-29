package org.jadv.client.render.terrain;

import com.google.protobuf.ByteString;
import com.jme3.scene.Geometry;
import com.jme3.system.JmeSystem;
import java.awt.image.BufferedImage;
import java.util.Map;
import org.jadv.client.render.asset.TerrainImages;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.Surface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Qualitative geometry and base-colour checks without starting the native desktop. */
@Tag("JADV-64") @Tag("JADV-148")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class GroundTexturesTest {
    /** Reuse one image material for a block, keeping background and remembered cells separate. */
    @Test void reusedOnlyForLiveFields() {
        var assets = JmeSystem.newAssetManager(JmeSystem.getPlatformAssetConfigURL());
        var ground = new GroundTextures(assets);
        var image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(1, 0, 0xff173842);
        int base = 0x526e3b;
        var opaque = GroundTextures.composite(image, base);
        assertEquals(0xff000000 | base, opaque.getRGB(0, 0));
        assertEquals(0xff173842, opaque.getRGB(1, 0));

        char a = (char) Surface.FIRST;
        char b = (char) (a + 1);
        String digest = "f".repeat(64);
        var first = new Surface(a, "bog", 1, "Moor", "Eigene Probe", "#526e3b", digest, true, 50, 100, 8);
        var second = new Surface(b, "bog", 2, "Moor", "Eigene Probe", "#704c3d", digest, true, 50, 100, 8);
        var samples = Map.of(a, new TerrainImages.Sample(first, image), b, new TerrainImages.Sample(second, image));
        var one = new Patch(0, 0, String.valueOf(a).repeat(Patch.SIDE * Patch.SIDE));
        var two = new Patch(0, 0, String.valueOf(b).repeat(Patch.SIDE * Patch.SIDE));
        var batch = ground.layer(one, 0, 8, samples);
        assertEquals(1, batch.getQuantity());
        var mesh = (Geometry) batch.getChild(0);
        assertEquals(64 * 2, mesh.getTriangleCount());
        assertSame(mesh.getMaterial(), ((Geometry) ground.layer(one, 8, 8, samples).getChild(0)).getMaterial());
        assertNotSame(mesh.getMaterial(), ((Geometry) ground.layer(two, 0, 8, samples).getChild(0)).getMaterial());
        byte[] history = new byte[Patch.SIDE * Patch.SIDE / 8];
        java.util.Arrays.fill(history, (byte) 0xff);
        var old = new Patch(0, 0, one.cells(), ByteString.copyFrom(history));
        assertNull(ground.layer(old, 0, 8, samples));
        ground.retain(Map.of());
        assertNotSame(mesh.getMaterial(), ((Geometry) ground.layer(one, 0, 8, samples).getChild(0)).getMaterial());
    }

    /** All bundled materials resolve from live tile symbols, and the same GLB keys load in the scene. */
    @Test @Tag("JADV-163")
    void courtyardAssetsAreDistinctAndLoadable() {
        var assets = JmeSystem.newAssetManager(JmeSystem.getPlatformAssetConfigURL());
        var ground = new GroundTextures(assets);
        var symbols = new StringBuilder();
        var colours = new java.util.HashSet<Integer>();
        for (var material : BuildKit.Ground.values()) {
            symbols.append(material.symbol());
            assertTrue(colours.add(TerrainTile.builtInColour(material.symbol())), material.id());
        }
        var cells = symbols + "?".repeat(Patch.SIDE * Patch.SIDE - symbols.length());
        var view = new Patch(0, 0, cells);
        var layer = ground.layer(view, 1, symbols.length() - 1, Map.of());
        assertEquals(symbols.length() - 1, layer.getQuantity());
        for (var cell : layer.getChildren()) assertEquals(2, ((Geometry) cell).getTriangleCount());
        assertNull(ground.layer(new Patch(0, 0, cells, ByteString.copyFrom(new byte[]{-1, 1})), 1,
                symbols.length() - 1, Map.of()));

        var keys = new java.util.HashSet<String>();
        for (var piece : BuildKit.Piece.values()) {
            assertTrue(keys.add(piece.id()));
            assertSame(piece, BuildKit.Piece.find(piece.id()));
            assertTrue(assets.loadModel(piece.modelResource()).getTriangleCount() > 0, piece.id());
        }
        assertEquals(8, keys.size());
    }
}
