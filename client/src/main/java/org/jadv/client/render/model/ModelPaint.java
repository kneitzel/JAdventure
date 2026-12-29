package org.jadv.client.render.model;

import com.jme3.math.Vector3f;
import com.jme3.scene.Geometry;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer.Type;
import com.jme3.texture.Image;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.terrain.Texture;

/** Optional local images for the named PBR surfaces of a single model variant. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class ModelPaint {

    /**
     * Validate every assignment before changing the detached model. A base colour map
     * multiplies the existing dye and leaves the material's lighting and blend mode intact.
     * @param model validated GLB instance in its rest pose before attaching equipment
     * @param images bounded local PNG files by exact material name
     * @throws IOException for an unused material name or invalid PNG
     */
    static void apply(Spatial model, Map<String, byte[]> images) throws IOException {
        if (images.isEmpty()) return;
        var surfaces = new HashMap<String, List<Geometry>>();
        model.depthFirstTraversal(part -> {
            if (part instanceof Geometry g) {
                surfaces.computeIfAbsent(g.getMaterial().getName(), key -> new ArrayList<>()).add(g);
            }
        });
        if (!surfaces.keySet().containsAll(images.keySet())) {
            throw new IOException("Unbekanntes Material für PNG");
        }
        var textures = new HashMap<String, Texture2D>();
        for (var entry : images.entrySet()) {
            try {
                textures.put(entry.getKey(), texture(Texture.check(entry.getValue())));
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Ungültige PNG-Textur");
            }
        }
        textures.forEach((name, texture) -> project(model, surfaces.get(name), texture));
    }

    /** Reproject checked textures on the simpler meshes in their own bind pose.
     * @param model detached simpler model
     * @param regions unique material assignments of the simpler model
     * @param full local full model before posing
     */
    static void inheritMaps(Spatial model, Map<String, Geometry> regions, Spatial full) {
        full.depthFirstTraversal(part -> {
            if (!(part instanceof Geometry g)) return;
            Texture2D texture = g.getMaterial().getParamValue("BaseColorMap");
            var recipient = regions.get(g.getMaterial().getName());
            if (texture != null && recipient != null) project(model, List.of(recipient), texture);
        });
    }

    /**
     * Convert Java's top-down ARGB to a bottom-up RGBA texture without a second decoder.
     * @param image checked RGB or RGBA pattern
     * @return independent sRGB colour map
     */
    public static Texture2D texture(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        var buffer = BufferUtils.createByteBuffer(width * height * 4);
        var pixels = buffer.order(ByteOrder.BIG_ENDIAN).asIntBuffer();
        for (int y = height - 1; y >= 0; y--) {
            for (int x = 0; x < width; x++) pixels.put(Integer.rotateLeft(image.getRGB(x, y), 8));
        }
        return new Texture2D(new Image(Image.Format.RGBA8, width, height, buffer, ColorSpace.sRGB));
    }

    /**
     * Project from positive Z. Span the image once over all matching geometry in model
     * space, with increasing X to the right and increasing Y towards the top of the PNG.
     * @param model root defining the coordinate system
     * @param pieces primitives sharing a material name, possibly on different items
     * @param texture read-only base colour map for this assignment
     */
    private static void project(Spatial model, List<Geometry> pieces, Texture2D texture) {
        var min = new Vector3f(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY);
        var max = new Vector3f(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY);
        var point = new Vector3f();
        var coordinates = new HashMap<Geometry, float[]>();
        for (var piece : pieces) {
            var mesh = piece.getMesh();
            var positions = mesh.getFloatBuffer(Type.Position);
            var uv = new float[2 * mesh.getVertexCount()];
            for (int i = 0; i < mesh.getVertexCount(); i++) {
                point.set(positions.get(3 * i), positions.get(3 * i + 1), positions.get(3 * i + 2));
                piece.localToWorld(point, point);
                model.worldToLocal(point, point);
                min.minLocal(point);
                max.maxLocal(point);
                uv[2 * i] = point.x;
                uv[2 * i + 1] = point.y;
            }
            coordinates.put(piece, uv);
        }
        coordinates.forEach((piece, uv) -> {
            for (int i = 0; i < uv.length; i += 2) {
                uv[i] = min.x == max.x ? .5f : (uv[i] - min.x) / (max.x - min.x);
                uv[i + 1] = min.y == max.y ? .5f : (uv[i + 1] - min.y) / (max.y - min.y);
            }
            var mesh = piece.getMesh().deepClone();
            mesh.clearBuffer(Type.TexCoord);
            mesh.setBuffer(Type.TexCoord, 2, uv);
            piece.setMesh(mesh);
            var material = piece.getMaterial().clone();
            material.setTexture("BaseColorMap", texture);
            piece.setMaterial(material);
        });
    }
}
