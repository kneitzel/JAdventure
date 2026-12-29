package org.jadv.client.account;

import com.jme3.anim.AnimComposer;
import com.jme3.anim.SkinningControl;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.bounding.BoundingBox;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.system.NullRenderer;
import java.util.ArrayList;
import java.util.List;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.equipment.Outfit;
import org.jadv.client.render.model.Artwork;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.model.ModelsTest;
import org.jadv.client.render.model.Rig;
import org.jadv.client.render.quality.ModelQuality;
import org.jadv.protocol.model.BodyForm;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Read the real bundled model without creating a graphics context or an account. */
@Tag("JADV-46")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class HumanPreviewTest {
    /** Headless view registration and camera changes. */
    private final RenderManager manager = new RenderManager(new NullRenderer());

    /** Keep the clock and unrelated styles when retrying a broken dragon alongside an edited tunic.
     * @param folder temporary local model directory
     * @throws java.io.IOException on fixture setup failure
     */
    @Test @Tag("JADV-18")
    void reload(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws java.io.IOException {
        var assets = new DesktopAssetManager(true);
        var ranger = Outfit.BASE.with(Outfit.Region.CHEST, Outfit.Style.RANGER);
        var walking = new CharacterPicker.Look(0, 0, "walk", ranger);
        var blue = new ColorRGBA(.035f, .22f, .62f, 1);
        var violet = new ColorRGBA(.51f, .05f, .79f, 1);
        var preview = new HumanPreview(assets, manager);
        preview.show(800, 600, .5f, 1, 0, 1, walking);
        preview.update(.21f);
        java.nio.file.Files.write(folder.resolve("wardrobe.glb"), Artwork.WARDROBE.bundled());
        preview = preview.replace(Models.open(assets, folder));
        preview.show(800, 600, .5f, 1, 0, 1, walking);
        var copy = Figure.inspect(manager.getMainViews().getFirst(), "ranger_chest_tunic");
        assertEquals(blue, copy.tunic.getParamValue("BaseColor"));
        ModelsTest.violet(folder);
        java.nio.file.Files.writeString(folder.resolve("hatchling.glb"), "damaged");
        try (var local = preview.replace(Models.open(assets, folder))) {
            local.show(800, 600, .5f, 1, 0, 1, walking);
            var view = manager.getMainViews().getFirst();
            assertEquals(1, manager.getMainViews().size());
            var figure = Figure.inspect(view);
            assertEquals(.21, figure.clock.getTime(), 1e-5);
            assertEquals(blue, Figure.inspect(view, "ranger_chest_tunic").tunic.getParamValue("BaseColor"));
            for (int dye : List.of(0, 1, 0)) {
                local.show(800, 600, .5f, 1, 0, 1, new CharacterPicker.Look(dye, 0, "walk"));
                assertEquals(dye == 0, violet.equals(figure.tunic.getParamValue("BaseColor")));
            }
            local.update(.1f);
            try (var reset = local.replace(Models.open(assets, null))) {
                reset.show(800, 600, .5f, 1, 0, 1, walking);
                var restored = Figure.inspect(manager.getMainViews().getFirst(), "ranger_chest_tunic");
                assertEquals(.31, restored.clock.getTime(), 1e-5);
                assertEquals(blue, restored.tunic.getParamValue("BaseColor"));
            }
        }
        assertTrue(manager.getMainViews().isEmpty());
    }

    /** Unchanged input must advance the same clock. A screen transition starts a new pose. */
    @Test void lifecycle() {
        var meadow = manager.createMainView("Meadow", new Camera(800, 600));
        var preview = new HumanPreview(new DesktopAssetManager(true), manager);
        preview.hide();
        preview.update(1);
        assertEquals(List.of(meadow), manager.getMainViews());
        preview.show(800, 600, .5f, 1, 0, 1, new CharacterPicker.Look(0, 0, "walk"));
        assertFalse(preview.isUnavailable());
        var view = manager.getMainViews().getLast();
        assertEquals(List.of(meadow, view), manager.getMainViews());
        assertFalse(view.isClearColor());
        assertTrue(view.isClearDepth());
        assertFalse(view.isClearStencil());
        assertEquals(.5f, view.getCamera().getViewPortLeft());
        var figure = Figure.inspect(view);
        preview.update(.1f);
        preview.show(800, 600, .5f, 1, 0, 1, new CharacterPicker.Look(0, 0, "walk"));
        preview.update(.1f);
        assertEquals(.2, figure.clock.getTime(), 1e-5);
        assertNotNull(figure.model.getWorldBound());
        preview.hide();
        preview.update(.1f);
        assertFalse(view.isEnabled());
        assertEquals(.2, figure.clock.getTime(), 1e-5);
        for (String action : List.of("walk", "run", "attack", "block", "idle")) {
            preview.show(1200, 800, .6f, .9f, .1f, .9f, new CharacterPicker.Look(1, 1, action));
            assertTrue(view.isEnabled());
            assertEquals(1200, view.getCamera().getWidth());
            assertEquals(.6f, view.getCamera().getViewPortLeft());
            assertEquals(.5625, view.getCamera().getFrustumRight() / view.getCamera().getFrustumTop(), 1e-5);
            preview.update(.05f);
            assertSame(figure.clock.getAction(action), figure.clock.getCurrentAction());
            assertEquals(.05, figure.clock.getTime(), 1e-5);
        }
        preview.close();
        preview.close();
        preview.update(1);
        preview.show(800, 600, .5f, 1, 0, 1, new CharacterPicker.Look(0, 0, "walk"));
        assertEquals(List.of(meadow), manager.getMainViews());
    }

    /** Two uses of the same model cache must keep independent armatures and colours. */
    @Test void independent() {
        var assets = new DesktopAssetManager(true);
        try (var first = new HumanPreview(assets, manager); var second = new HumanPreview(assets, manager)) {
            first.show(800, 600, 0, .5f, 0, 1, new CharacterPicker.Look(0, 0, "walk"));
            first.update(.15f);
            var left = Figure.inspect(manager.getMainViews().getFirst());
            ColorRGBA blue = left.tunic.getParamValue("BaseColor");
            assertTrue(blue.b > blue.g && blue.b > blue.r);
            second.show(800, 600, .5f, 1, 0, 1, new CharacterPicker.Look(1, 1, "run"));
            second.update(.2f);
            var right = Figure.inspect(manager.getMainViews().getLast());
            ColorRGBA red = right.tunic.getParamValue("BaseColor");
            assertTrue(red.r > red.b && red.r > red.g);
            assertTrue(right.model.getLocalScale().x > 1);
            assertNotSame(left.tunic, right.tunic);
            assertNotSame(left.clock, right.clock);
            assertNotSame(left.skin.getArmature(), right.skin.getArmature());
            second.show(800, 600, .5f, 1, 0, 1, new CharacterPicker.Look(2, 2, "run"));
            ColorRGBA green = right.tunic.getParamValue("BaseColor");
            assertTrue(green.g > green.b && green.g > green.r);
            assertTrue(right.model.getLocalScale().x < 1);
            assertEquals(.2, right.clock.getTime(), 1e-5);
            assertEquals(1, left.model.getLocalScale().x);
            assertEquals(blue, left.tunic.getParamValue("BaseColor"));
            assertEquals(.15, left.clock.getTime(), 1e-5);
        }
        assertTrue(manager.getMainViews().isEmpty());
    }

    /** The editable wardrobe, held pieces and phase work with both mesh levels of each form.
     * @param folder temporary directory with one incompatible model override
     * @throws java.io.IOException if the packaged model cannot be loaded
     */
    @Test @Tag("JADV-166") void forms(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws java.io.IOException {
        java.nio.file.Files.writeString(folder.resolve("orc-female.glb"), "damaged");
        var models = Models.open(new DesktopAssetManager(true), folder);
        assertFalse(models.local(Artwork.ORC_FEMALE));
        assertTrue(models.notices().getFirst().startsWith("orc-female · Paket"));
        var gear = Gear.load(models);
        var sample = new Outfit(Outfit.BASE.styles(), java.util.Set.of(Gear.Type.SWORD, Gear.Type.SHIELD));
        var facialWidths = new java.util.HashSet<Float>();
        try (var preview = new HumanPreview(models, manager)) {
            for (var form : BodyForm.values()) {
                var art = Artwork.humanoid(form);
                assertNotNull(art.simple());
                // Load the exact packaged form as well as running the preview's fallback-aware path.
                var rig = Rig.load(models, art, List.of("idle", "walk", "run", "attack", "block"));
                var face = (BoundingBox) rig.parts().get("body_skin").getMesh().getBound();
                assertTrue(facialWidths.add(face.getXExtent()), form.label());
                var body = Human.load(models, gear, form);
                assertSame(art, body.art());
                assertTrue(body.clothes().wear(sample));
                body.clock().setCurrentAction("walk");
                body.clock().setTime(.21);
                body.detail().choose(ModelQuality.SIMPLE, 32, false);
                body.detail().choose(ModelQuality.HIGH, 32, false);
                assertEquals(.21, body.clock().getTime(), 1e-5);
                var look = new CharacterPicker.Look(0, 0, "walk", sample, form);
                preview.show(800, 600, .5f, 1, 0, 1, look);
                var figure = Figure.inspect(manager.getMainViews().getFirst());
                assertSame(figure.clock.getAction("walk"), figure.clock.getCurrentAction());
                preview.update(.1f);
            }
            assertFalse(preview.isUnavailable());
        }
    }

    /** With no registered model locator the GUI must receive a failure without a partial scene. */
    @Test void missingExport() {
        try (var preview = new HumanPreview(new DesktopAssetManager(false), manager)) {
            assertTrue(preview.isUnavailable());
            preview.show(800, 600, .5f, 1, 0, 1, new CharacterPicker.Look(0, 0, "idle"));
            assertTrue(preview.isUnavailable());
            preview.update(1);
            preview.hide();
            assertTrue(manager.getMainViews().isEmpty());
        }
    }

    /**
     * Inspect rendered objects through the engine's actual scene graph.
     * @param model loaded scene
     * @param clock animation player
     * @param skin skinning control
     * @param tunic dyeable material
     */
    private record Figure(Spatial model, AnimComposer clock, SkinningControl skin, Material tunic) {
        /**
         * Find the imported controls regardless of mesh order.
         * @param view human viewport
         * @return the live components of the model
         */
        static Figure inspect(ViewPort view) {
            return inspect(view, "base_chest_tunic");
        }

        /** Look up the selected chest style in the animated model.
         * @param view human viewport
         * @param material exact name in the tested wardrobe
         * @return live figure with the requested garment
         */
        static Figure inspect(ViewPort view, String material) {
            var stage = (Node) view.getScenes().getFirst();
            var model = stage.getChild(0);
            var clocks = new ArrayList<AnimComposer>();
            var skins = new ArrayList<SkinningControl>();
            var tunics = new ArrayList<Material>();
            model.depthFirstTraversal(node -> {
                if (node.getControl(AnimComposer.class) != null) clocks.add(node.getControl(AnimComposer.class));
                if (node.getControl(SkinningControl.class) != null) skins.add(node.getControl(SkinningControl.class));
                if (node instanceof Geometry g && material.equals(g.getMaterial().getName())) tunics.add(g.getMaterial());
            });
            return new Figure(model, clocks.getFirst(), skins.getFirst(), tunics.getFirst());
        }
    }
}
