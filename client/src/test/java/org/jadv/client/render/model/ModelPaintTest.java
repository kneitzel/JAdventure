package org.jadv.client.render.model;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.math.ColorRGBA;
import com.jme3.scene.Geometry;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer.Type;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;
import com.jme3.texture.image.ImageRaster;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.jadv.protocol.terrain.Texture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the original three exports with in-memory pixel patterns only. */
@Tag("JADV-18") @Tag("JADV-19")
public final class ModelPaintTest {
    /** Common source cache deliberately shared between the compared instances. */
    private final DesktopAssetManager assets;

    /** Load the desktop asset configuration into a fresh cache for each test. */
    ModelPaintTest() {
        assets = new DesktopAssetManager(true);
    }

    /**
     * Mark the top left red and bottom right blue to reveal flipped coordinates.
     * @param width number of columns
     * @param type RGB or RGBA image layout
     * @return encoded eight-row pattern
     * @throws IOException if the local encoder fails
     */
    public static byte[] pattern(int width, int type) throws IOException {
        var image = new BufferedImage(width, 8, type);
        image.setRGB(0, 0, 0xffff0000);
        image.setRGB(width - 1, 7, 0xff0000ff);
        var bytes = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "png", bytes));
        return bytes.toByteArray();
    }

    /**
     * Locate every occurrence independently of mesh order.
     * @param model complete GLB scene
     * @param name material to select
     * @return matching primitives
     */
    private static List<Geometry> parts(Spatial model, String name) {
        var result = new ArrayList<Geometry>();
        model.depthFirstTraversal(part -> {
            if (part instanceof Geometry g && name.equals(g.getMaterial().getName())) result.add(g);
        });
        assertFalse(result.isEmpty());
        return result;
    }

    /**
     * Retain the tunic's dye, PBR settings and weights. Neither a shared mesh nor a
     * second application may overwrite another figure's UVs or image.
     * @throws IOException if the generated PNG is unavailable or rejected
     */
    @Test void tunic() throws IOException {
        String name = "base_chest_tunic";
        var source = assets.loadModel("models/human/wardrobe.glb");
        var first = source.deepClone();
        var tunic = parts(first, name).getFirst();
        var scarf = parts(first, "base_chest_scarf").getFirst();
        var old = tunic.getMaterial();
        var mesh = tunic.getMesh();
        byte[] png = pattern(8, BufferedImage.TYPE_INT_ARGB);
        ModelPaint.apply(first, Map.of(name, png));
        var painted = tunic.getMaterial();
        assertSame(old.getMaterialDef(), painted.getMaterialDef());
        for (String key : List.of("BaseColor", "Metallic", "Roughness")) {
            assertEquals(old.getParam(key), painted.getParam(key));
        }
        assertNotNull(tunic.getMesh().getBuffer(Type.BoneWeight));
        assertNull(old.getParam("BaseColorMap"));
        assertNull(mesh.getBuffer(Type.TexCoord));
        assertNull(scarf.getMaterial().getParam("BaseColorMap"));
        assertNull(scarf.getMesh().getBuffer(Type.TexCoord));
        Texture2D texture = painted.getParamValue("BaseColorMap");
        assertEquals(ColorSpace.sRGB, texture.getImage().getColorSpace());
        var pixels = ImageRaster.create(texture.getImage());
        assertEquals(ColorRGBA.Red, pixels.getPixel(0, 7));
        assertEquals(ColorRGBA.Blue, pixels.getPixel(7, 0));
        assertEquals(0, pixels.getPixel(3, 5).a);

        var second = first.clone(true);
        ModelPaint.apply(second, Map.of(name, png));
        var other = parts(second, name).getFirst();
        Texture2D copy = other.getMaterial().getParamValue("BaseColorMap");
        assertNotSame(texture.getImage().getData(0), copy.getImage().getData(0));
        var uv = tunic.getMesh().getFloatBuffer(Type.TexCoord);
        assertEquals(2 * mesh.getVertexCount(), uv.limit());
        assertNotSame(uv, other.getMesh().getFloatBuffer(Type.TexCoord));
        assertNull(parts(source, name).getFirst().getMaterial().getParam("BaseColorMap"));
    }

    /**
     * Every golden piece shares one projection. Move one piece far to the right in model space.
     * @throws IOException if the generated RGB image is rejected
     */
    @Test void gear() throws IOException {
        var gear = assets.loadModel("models/human/gear.glb").deepClone();
        var pieces = parts(gear, "gold");
        assertEquals(5, pieces.size());
        var right = pieces.getFirst();
        right.move(10, 0, 0);
        float bottom = 1, top = 0;
        ModelPaint.apply(gear, Map.of("gold", pattern(256, BufferedImage.TYPE_INT_RGB)));
        for (var piece : pieces) {
            assertNotNull(piece.getMaterial().getParam("BaseColorMap"));
            var uv = piece.getMesh().getFloatBuffer(Type.TexCoord);
            for (int i = 0; i < uv.limit(); i += 2) {
                assertTrue(uv.get(i) >= 0 && uv.get(i) <= 1);
                assertTrue(uv.get(i + 1) >= 0 && uv.get(i + 1) <= 1);
                bottom = Math.min(bottom, uv.get(i + 1));
                top = Math.max(top, uv.get(i + 1));
                assertEquals(piece == right, uv.get(i) > .5f);
            }
        }
        assertEquals(0, bottom);
        assertEquals(1, top);
        assertNull(parts(gear, "wood").getFirst().getMaterial().getParam("BaseColorMap"));
    }

    /**
     * Reject unknown names, invalid sizes and damaged data before applying a valid companion.
     * @throws IOException if the local encoder or valid assignment fails
     */
    @Test void dragon() throws IOException {
        var dragon = assets.loadModel("models/dragon/hatchling.glb").deepClone();
        var scales = parts(dragon, "lagoon").getFirst();
        byte[] png = pattern(9, BufferedImage.TYPE_INT_RGB);
        var unknown = assertThrows(IOException.class, () ->
                ModelPaint.apply(dragon, Map.of("lagoon", png, "Reef", png)));
        assertFalse(unknown.getMessage().contains("Reef"));
        var damaged = png.clone();
        damaged[damaged.length - 1] ^= 1;
        for (byte[] invalid : List.of(damaged, new byte[Texture.LIMIT + 1],
                pattern(7, BufferedImage.TYPE_INT_RGB), pattern(257, BufferedImage.TYPE_INT_RGB))) {
            assertThrows(IOException.class, () ->
                    ModelPaint.apply(dragon, Map.of("lagoon", png, "reef", invalid)));
        }
        ModelPaint.apply(dragon, Map.of());
        assertNull(scales.getMaterial().getParam("BaseColorMap"));
        assertNull(scales.getMesh().getBuffer(Type.TexCoord));
        ModelPaint.apply(dragon, Map.of("lagoon", png, "reef", png));
        assertNotNull(scales.getMaterial().getParam("BaseColorMap"));
        assertNotNull(parts(dragon, "reef").getFirst().getMaterial().getParam("BaseColorMap"));
    }
}
