package org.jadv.client.render.terrain;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import com.jme3.util.BufferUtils;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jadv.client.render.asset.TerrainImages;
import org.jadv.client.render.model.ModelPaint;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.Texture;

/** Batches opaque terrain textures over the existing coloured mesh, on live authorised cells only. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PUBLIC)
public final class GroundTextures {
    /** Existing renderer assets and standard jME material definitions. */
    private final AssetManager assets;
    /** Reusable material per PNG and base colour held by this currently admitted display. */
    private final Map<Key, Material> materials = new HashMap<>();

    /** Package-owned textures independent of a particular visit's online palette. */
    private final Map<BuildKit.Ground, Material> bundled = new EnumMap<>(BuildKit.Ground.class);

    /** Content identity includes the background applied to partially transparent source pixels.
     * @param digest checked byte digest
     * @param rgb opaque base colour
     */
    private record Key(String digest, int rgb) {
        /** @param sample currently approved texture and immutable terrain version */
        Key(TerrainImages.Sample sample) {
            this(sample.surface().texture(), Integer.parseInt(sample.surface().colour().substring(1), 16));
        }
    }

    /** Retain only materials that can still occur in the current display.
     * @param images textures with active live permissions
     */
    public void retain(Map<Character, TerrainImages.Sample> images) {
        var allowed = images.values().stream().map(Key::new).collect(Collectors.toSet());
        materials.keySet().retainAll(allowed);
    }

    /** Draw at most one textured geometry per material in the current block.
     * @param patch filtered display
     * @param start first patch index in the block
     * @param size edge length of the block
     * @param images live approved samples keyed by terrain version
     * @return texture layer or null when all cells retain their ordinary base colour
     */
    public Node layer(Patch patch, int start, int size, Map<Character, TerrainImages.Sample> images) {
        var cells = new IdentityHashMap<Material, ArrayList<Integer>>();
        for (int row = 0; row < size; row++) {
            for (int col = 0; col < size; col++) {
                int index = start + row * Patch.SIDE + col;
                if (patch.remembered(index)) continue;
                var surface = surface(patch.cells().charAt(index), images);
                if (surface != null) cells.computeIfAbsent(surface, ignored -> new ArrayList<>()).add(index);
            }
        }
        if (cells.isEmpty()) return null;
        var layer = new Node("Geländebilder " + start);
        cells.forEach((surface, positions) -> {
            var geometry = new Geometry("Geländebild", mesh(patch, positions));
            geometry.setMaterial(surface);
            layer.attachChild(geometry);
        });
        return layer;
    }

    /**
     * @param symbol field from the personal view
     * @param images live samples authorised for this visit
     * @return a package or authorised material, or null for an untextured cell
     */
    private Material surface(char symbol, Map<Character, TerrainImages.Sample> images) {
        var sample = images.get(symbol);
        if (sample != null && sample.surface().symbol() == symbol) {
            var key = new Key(sample);
            return materials.computeIfAbsent(key, ignored -> material(
                    ModelPaint.texture(composite(sample.image(), key.rgb))));
        }
        var ground = BuildKit.Ground.find(symbol);
        if (ground == null || ground.imageResource() == null) return null;
        return bundled.computeIfAbsent(ground, this::bundledMaterial);
    }

    /**
     * @param ground built-in tile with an original PNG resource
     * @return material decoded with the existing Java PNG loader
     */
    private Material bundledMaterial(BuildKit.Ground ground) {
        try (var stream = BuildKit.class.getResourceAsStream("/" + ground.imageResource())) {
            if (stream == null) throw new IllegalStateException("Fehlendes Geländebild: " + ground.imageResource());
            return material(ModelPaint.texture(Texture.check(stream.readNBytes(Texture.LIMIT + 1))));
        } catch (IOException error) {
            throw new UncheckedIOException("Geländebild: " + ground.imageResource(), error);
        }
    }

    /**
     * @param texture opaque tile for current live fields
     * @return unshaded material for cell quads
     */
    private Material material(com.jme3.texture.Texture texture) {
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setTexture("ColorMap", texture);
        material.getAdditionalRenderState().setFaceCullMode(RenderState.FaceCullMode.Off);
        return material;
    }

    /** Produce an opaque preview and renderer input from the same transparent PNG.
     * @param source verified original image
     * @param background terrain RGB under partially transparent pixels
     * @return opaque image in sRGB
     */
    public static BufferedImage composite(BufferedImage source, int background) {
        var opaque = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        var g = opaque.createGraphics();
        try {
            g.setColor(new Color(background));
            g.fillRect(0, 0, opaque.getWidth(), opaque.getHeight());
            g.drawImage(source, 0, 0, null);
            return opaque;
        } finally {
            g.dispose();
        }
    }

    /** Build the bounded texture geometry above the existing ground and beneath actor markers.
     * @param patch source position mapping
     * @param cells live visible positions sharing one material
     * @return one mesh for every full-cell texture quad in the batch
     */
    private static Mesh mesh(Patch patch, List<Integer> cells) {
        var position = BufferUtils.createFloatBuffer(cells.size() * 12);
        var uv = BufferUtils.createFloatBuffer(cells.size() * 8);
        var index = BufferUtils.createIntBuffer(cells.size() * 6);
        float y = .003f;
        for (int i = 0; i < cells.size(); i++) {
            int cell = cells.get(i);
            float x = patch.left() + cell % Patch.SIDE;
            float z = -patch.top() - cell / Patch.SIDE;
            int a = i * 4;
            position.put(x).put(y).put(z).put(x + 1).put(y).put(z)
                    .put(x + 1).put(y).put(z - 1).put(x).put(y).put(z - 1);
            uv.put(0).put(0).put(1).put(0).put(1).put(1).put(0).put(1);
            index.put(a).put(a + 1).put(a + 2).put(a).put(a + 2).put(a + 3);
        }
        var mesh = new Mesh();
        mesh.setBuffer(VertexBuffer.Type.Position, 3, position.flip());
        mesh.setBuffer(VertexBuffer.Type.TexCoord, 2, uv.flip());
        mesh.setBuffer(VertexBuffer.Type.Index, 3, index.flip());
        mesh.updateBound();
        return mesh;
    }
}
