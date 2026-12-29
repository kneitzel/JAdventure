package org.jadv.client.render.model;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.system.NullRenderer;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.render.scene.PersonalSceneTest;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.Hero;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Inspect the two live human instances through the same scene used on account visits. */
@Tag("JADV-18")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class MeadowDyeTest {
    /** One cache shared between local model selections. */
    private final DesktopAssetManager assets = new DesktopAssetManager(true);
    /** Test renderer without a desktop window. */
    private final RenderManager manager = new RenderManager(new NullRenderer());

    /** Locate the base tunic under any chest armour.
     * @param root name of the controlled or observed human
     * @return the live tunic geometry of the named human
     */
    private Geometry tunic(String root) {
        var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
        var result = new ArrayList<Geometry>();
        stage.getChild(root).depthFirstTraversal(part -> {
            if (part instanceof Geometry g && "base_chest_tunic".equals(g.getMaterial().getName())) {
                result.add(g);
            }
        });
        assertEquals(1, result.size());
        return result.getFirst();
    }

    /** Exercise both directions, including a namesake account with the same sequence and ID.
     * @throws IOException if the packaged model cannot be read
     */
    @Test void profiles() throws IOException {
        var models = new Models(assets);
        ColorRGBA original = Human.load(models, Gear.load(models)).clothes().tunic().getParamValue("BaseColor");
        var green = new ColorRGBA(.014444f, .242281f, .072272f, 1);
        var plum = new ColorRGBA(.439657f, .052861f, .138432f, 1);
        try (var scene = new PersonalScene(models, manager)) {
            compare(scene, "Robin", green, plum, original);
            compare(scene, "Mira", plum, green, original);
        }
    }

    /** An unmodified local copy keeps the profile dye when taking the breastplate off.
     * @param folder disposable copy of the bundled wardrobe
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-15") void armour(@TempDir Path folder) throws IOException {
        Files.write(folder.resolve("wardrobe.glb"), Artwork.WARDROBE.bundled());
        var models = Models.open(assets, folder);
        assertTrue(models.local(Artwork.WARDROBE));
        var hero = new Hero(UUID.randomUUID(), "Robin", "human");
        var camera = new CameraRig();
        camera.layout(800, 600, new Tools.Box(0, 0, 800, 600));
        try (var scene = new PersonalScene(models, manager)) {
            for (int step = 1; step <= 3; step++) {
                boolean worn = step == 2;
                var self = new Actor("Robin", 5, 6, 0, "walk", .2, worn ? Set.of("plate") : Set.of(), null);
                var frame = new Frame(step, List.of(self), Map.of(), Map.of("plate", "chest"),
                        worn ? Set.of() : Set.of("plate"), "walk", "", "");
                var play = new Play(null, frame, step, step - 1, List.of(), true, true, step, null, null,
                        null, null, null, null, null, List.of());
                camera.accept(self, null);
                scene.showMeadow(800, 600, hero, play, camera, frame.actors(), null);
                scene.update();
                var cloth = tunic("Spielfigur");
                assertEquals(worn, cloth.getCullHint() == Spatial.CullHint.Always);
                ColorRGBA colour = cloth.getMaterial().getParamValue("BaseColor");
                assertEquals(new ColorRGBA(.014444f, .242281f, .072272f, 1), colour);
            }
        }
    }

    /** Keep an author's edited colour on both actors.
     * @param folder disposable model selection
     * @throws IOException on fixture failure
     */
    @Test void editedColour(@TempDir Path folder) throws IOException {
        ModelsTest.violet(folder);
        var violet = new ColorRGBA(.51f, .05f, .79f, 1);
        try (var scene = new PersonalScene(Models.open(assets, folder), manager)) {
            compare(scene, "Robin", violet, violet, violet);
        }
    }

    /** A texture alone protects its original colour factor from the meadow dye.
     * @param folder disposable model selection
     * @throws IOException on fixture failure
     */
    @Test void texture(@TempDir Path folder) throws IOException {
        var data = (ObjectNode) Artwork.WARDROBE.mapping();
        data.putObject("textures").put("base_chest_tunic", "cloth.png");
        Files.writeString(folder.resolve("wardrobe.json"), data.toString());
        Files.write(folder.resolve("wardrobe.glb"), Artwork.WARDROBE.bundled());
        Files.write(folder.resolve("cloth.png"), ModelPaintTest.pattern(16, BufferedImage.TYPE_INT_RGB));
        var models = Models.open(assets, folder);
        ColorRGBA original = Human.load(models, Gear.load(models)).clothes().tunic().getParamValue("BaseColor");
        try (var scene = new PersonalScene(models, manager)) {
            compare(scene, "Mira", original, original, original);
            assertNotNull(tunic("Spielfigur").getMaterial().getParam("BaseColorMap"));
            assertNotNull(tunic("#2").getMaterial().getParam("BaseColorMap"));
            assertNotNull(tunic("#2").getMesh().getBuffer(com.jme3.scene.VertexBuffer.Type.TexCoord));
        }
    }

    /** Use the exact same projection for both entry points so only the mode can affect the colour.
     * @param scene renderer to reuse
     * @param name local player
     * @param own expected player colour
     * @param peer expected observer colour
     * @param account undyed colour for both namesakes
     */
    private void compare(PersonalScene scene, String name, ColorRGBA own, ColorRGBA peer, ColorRGBA account) {
        var hero = new Hero(UUID.randomUUID(), name, "human");
        var self = new Actor(name, 5, 6, 0, "walk", .2, Set.of(), null);
        var other = new Actor(name.equals("Robin") ? "Mira" : "Robin", 6, 7, 0, "idle", 0, Set.of(), null, 2, 0);
        var play = PersonalSceneTest.release(1, null, Map.of(), self, other);
        var camera = new CameraRig();
        camera.layout(800, 600, new Tools.Box(0, 0, 800, 600));
        camera.accept(self, null);
        scene.showMeadow(800, 600, hero, play, camera, play.frame().actors(), null);
        scene.update();
        assertEquals(own, tunic("Spielfigur").getMaterial().getParamValue("BaseColor"));
        assertEquals(peer, tunic("#2").getMaterial().getParamValue("BaseColor"));
        scene.show(800, 600, hero, play, camera, null, Map.of());
        scene.update();
        assertEquals(account, tunic("Spielfigur").getMaterial().getParamValue("BaseColor"));
        assertEquals(account, tunic("#2").getMaterial().getParamValue("BaseColor"));
    }
}
