package de.jadventure.client.view;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.math.FastMath;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.shape.Quad;
import com.jme3.texture.Texture2D;
import com.jme3.texture.plugins.AWTLoader;
import de.jadventure.facade.game.client.protocol.SceneArtwork;
import de.jadventure.facade.game.client.protocol.SceneDecoration;
import de.jadventure.facade.game.client.protocol.ViewWire;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Render the original decorative placements released for a personal scene.
 *
 * <p>Call {@link #create(List)} with the current list of generated placements. This
 * constructs scene geometry for known floors, courtyard structures and scenery.
 * The shared {@link de.jadventure.facade.game.client.protocol.SceneArtwork}
 * catalogue defines available keys. The placements affect appearance only.
 * Terrain and interaction remain tied to the authorized personal projection.</p>
 */
final class CourtyardScene {
    /** Original door leaf pivot from the V1 model, measured from its middle. */
    private static final float HINGE = .43f;
    /** Local loader for the existing material and model pipeline. */
    private final AssetManager assets;
    /** Shared floor materials within this scene. */
    private final Map<String, Material> floors = new HashMap<>();

    /**
     * Create one courtyard layer builder for a personal scene.
     * @param assets local packaged GLBs and images
     */
    CourtyardScene(AssetManager assets) {
        this.assets = assets;
    }

    /**
     * Build authorized artwork in cell coordinates without changing base terrain.
     * @param placements approved placements in the current personal view
     * @return detached courtyard layer
     */
    Node create(List<SceneDecoration> placements) {
        var layer = new Node("released-decorations");
        for (var placement : placements) {
            String key = placement.getArtwork();
            float x = ViewWire.x(placement.getCell());
            float z = -ViewWire.y(placement.getCell());
            var root = new Node(key);
            root.setLocalTranslation(x + .5f, 0, z - .5f);
            root.rotate(0, placement.getTurns() * FastMath.HALF_PI, 0);
            Spatial part;
            if (SceneArtwork.floor(key)) {
                part = floor(key);
            } else if (SceneArtwork.kit(key)) {
                part = OriginalModels.load(assets, "build-kit/pieces/" + key);
                if (part != null) {
                    var edge = new Node("edge");
                    edge.setLocalTranslation(0, 0, -.5f);
                    if (placement.getOpen()) {
                        var hinge = new Node("door-hinge");
                        hinge.setLocalTranslation(-HINGE, 0, 0);
                        hinge.rotate(0, FastMath.HALF_PI, 0);
                        part.move(HINGE, 0, 0);
                        hinge.attachChild(part);
                        edge.attachChild(hinge);
                    } else {
                        edge.attachChild(part);
                    }
                    part = edge;
                }
            } else {
                part = OriginalScenery.create(assets, key);
            }
            if (part != null) {
                root.attachChild(part);
                layer.attachChild(root);
            }
        }
        return layer;
    }

    /**
     * Use the original texture at one repeat per metre.
     * @param key exact floor texture name
     * @return flat textured quad or null to retain the common floor
     */
    private Geometry floor(String key) {
        var material = floors.computeIfAbsent(key, this::floorMaterial);
        if (material == null) {
            return null;
        }
        var tile = new Geometry(key, new Quad(1, 1));
        tile.setMaterial(material);
        tile.rotate(-FastMath.HALF_PI, 0, 0);
        tile.setLocalTranslation(-.5f, .004f, .5f);
        return tile;
    }

    /**
     * Decode the original PNG with the Java desktop image loader.
     * @param key exact floor texture name
     * @return retained material, or null when the base floor should stay visible
     */
    private Material floorMaterial(String key) {
        String path = "/" + OriginalModels.ROOT + "build-kit/ground/" + key + ".png";
        try (var stream = CourtyardScene.class.getResourceAsStream(path)) {
            if (stream == null) {
                return null;
            }
            var image = new AWTLoader().load(stream, true);
            if (image == null) {
                return null;
            }
            var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
            material.setTexture("ColorMap", new Texture2D(image));
            return material;
        } catch (IOException unavailable) {
            return null;
        }
    }
}
