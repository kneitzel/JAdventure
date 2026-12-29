package org.jadv.client.render.quality;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jme3.anim.AnimComposer;
import com.jme3.anim.SkinningControl;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Transform;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;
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
import org.jadv.client.render.model.Artwork;
import org.jadv.client.render.model.ModelPaintTest;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.model.ModelsTest;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.client.render.quality.ModelQuality.*;
import static org.junit.jupiter.api.Assertions.*;

/** Use the actual renderer graph and both packaged levels without connecting to a server. */
@Tag("JADV-18") @Tag("JADV-19") @Tag("JADV-51") @Tag("JADV-97")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class ModelQualityTest {
    /** Assets shared across figures to detect accidental mutation of the model cache. */
    private final DesktopAssetManager assets = new DesktopAssetManager(true);

    /** Verify ordered switch points and all values in each hysteresis band. */
    @Test void thresholds() {
        var descent = new ArrayList<Integer>();
        var ascent = new ArrayList<Integer>();
        for (var profile : values()) {
            boolean small = false;
            for (int pixels = 300; pixels >= 60; pixels--) {
                boolean next = profile.simplify(pixels, small);
                if (next && !small) descent.add(pixels);
                small = next;
            }
            assertTrue(small);
            for (int pixels = 60; pixels <= 300; pixels++) {
                boolean next = profile.simplify(pixels, small);
                if (!next && small) ascent.add(pixels);
                small = next;
            }
            assertFalse(small);
        }
        assertEquals(List.of(99, 169, 239), descent);
        assertEquals(List.of(120, 190, 260), ascent);
        assertFalse(BALANCED.simplify(177, false));
        assertTrue(BALANCED.simplify(183, true));
    }

    /** Run the same orthographic zoom route in each profile with a 2× framebuffer. */
    @Test void cameraFlight() {
        var manager = new RenderManager(new NullRenderer());
        var hero = new Hero(UUID.randomUUID(), "Asta", "human");
        var self = new Actor("Asta", 18, 12, 0, "idle", 0, Set.of(), null);
        var rig = new CameraRig();
        rig.layout(1300, 970, new Tools.Box(0, 0, 1300, 970));
        rig.accept(self, null);
        try (var scene = new PersonalScene(assets, manager)) {
            var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
            var play = release(1, self, "attack", "fly");
            var flight = new Flight(scene, hero, rig, play, stage);
            for (var profile : values()) {
                scene.quality(profile);
                var bandCentres = switch (profile) {
                    case HIGH -> Set.of(63, 57);
                    case BALANCED -> Set.of(103, 93);
                    case SIMPLE -> Set.of(143, 129);
                };
                var outward = flight.route(150, 50, bandCentres);
                var inward = flight.route(50, 150, bandCentres);
                assertEquals(switch (profile) {
                    case HIGH -> List.of(57, 51);
                    case BALANCED -> List.of(97, 87);
                    case SIMPLE -> List.of(137, 123);
                }, outward, profile.getLabel());
                assertEquals(switch (profile) {
                    case HIGH -> List.of(62, 69);
                    case BALANCED -> List.of(99, 109);
                    case SIMPLE -> List.of(135, 150);
                }, inward, profile.getLabel());
            }
        }
    }

    /** Actual projection and displayed triangles throughout a camera route.
     * @param scene presentation under test
     * @param hero local player
     * @param rig active world camera
     * @param play fixed confirmed sample, independent of the camera
     * @param stage world actor nodes
     */
    private record Flight(PersonalScene scene, Hero hero, CameraRig rig, Play play, Node stage) {
        /** Measure both meshes at the specified zoom without advancing the action clock.
         * @param zoom requested camera zoom in percent
         * @return triangle total of each live body
         */
        List<Integer> at(int zoom) {
            rig.zoom((zoom - rig.percent()) / 10.0, 650, 485);
            assertEquals(zoom, rig.percent());
            scene.show(2600, 1940, hero, play, rig, null, Map.of(), play.frame().actors(), null, "");
            scene.update();
            return List.of(triangles(stage.getChild("#2")), triangles(stage.getChild("#3")));
        }

        /** Record the camera zoom at each actual mesh change, in traversal order.
         * @param from initial zoom in percent
         * @param to final zoom in percent
         * @param bandCentres approximate band centres for both bodies
         * @return zoom value of every change across both bodies
         */
        List<Integer> route(int from, int to, Set<Integer> bandCentres) {
            var switches = new ArrayList<Integer>();
            var previous = at(from);
            int direction = Integer.compare(to, from);
            for (int zoom = from; zoom != to;) {
                zoom += direction;
                var current = at(zoom);
                for (int body = 0; body < current.size(); body++) {
                    if (!current.get(body).equals(previous.get(body))) switches.add(zoom);
                }
                if (bandCentres.contains(zoom)) {
                    assertEquals(current, at(zoom + direction));
                    assertEquals(current, at(zoom));
                }
                previous = current;
            }
            return switches;
        }
    }

    /** Absent or malformed settings restore balanced; a valid save survives a read.
     * @param tmp disposable home
     * @throws IOException if setup or save fails
     */
    @Test void preference(@TempDir Path tmp) throws IOException {
        var file = tmp.resolve(".jadventure/jme/model-quality.txt");
        assertEquals(BALANCED, read(file));
        SIMPLE.save(file);
        assertEquals(SIMPLE, read(file));
        HIGH.save(file);
        assertEquals(HIGH, read(file));
        Files.writeString(file, "SIMPLE;HIGH");
        assertEquals(BALANCED, read(file));
    }

    /** Switch human and dragon geometry on the same actor nodes during all four actions. */
    @Test void phase() {
        var manager = new RenderManager(new NullRenderer());
        var hero = new Hero(UUID.randomUUID(), "Asta", "human");
        var self = new Actor("Asta", 18, 12, 0, "idle", 0, Set.of(), null);
        var rig = new CameraRig();
        var box = new Tools.Box(0, 0, 1000, 650);
        rig.layout(1000, 650, box);
        rig.accept(self, null);
        try (var scene = new PersonalScene(assets, manager)) {
            var view = manager.getMainView("Aufenthalt");
            var stage = (Node) view.getScenes().getFirst();
            int sequence = 1;
            for (String dragonAction : List.of("fly", "fire", "attack")) {
                String action = dragonAction.equals("fly") ? "attack" : "block";
                var ready = release(sequence++, self, action, dragonAction);
                // This span gives full detail in HIGH and the small mesh in SIMPLE.
                scene.quality(HIGH);
                show(scene, hero, rig, ready, "");
                var person = stage.getChild("#2");
                var hatchling = stage.getChild("#3");
                var personalModel = stage.getChild("Spielfigur");
                var weapon = ((Node) person).getChild(action.equals("attack") ? "greatsword" : "shield");
                var fx = ((Node) hatchling).getChild("Funken");
                var warning = ((Node) hatchling).getChild("Biss");
                assertNotNull(weapon);
                assertNotNull(fx);
                assertNotNull(warning);
                // Let the new model inherit its placed world transform before comparing grips.
                show(scene, hero, rig, ready, "");
                var state = snapshot(person, hatchling);
                show(scene, hero, rig, ready, "");
                assertEquals(state, snapshot(person, hatchling));
                int ownTriangles = triangles(personalModel);
                verifySupport(person, weapon, action);
                scene.quality(SIMPLE);
                show(scene, hero, rig, ready, "");
                assertSame(person, stage.getChild("#2"));
                assertSame(hatchling, stage.getChild("#3"));
                assertSame(weapon, ((Node) person).getChild(weapon.getName()));
                assertSame(fx, ((Node) hatchling).getChild("Funken"));
                assertSame(warning, ((Node) hatchling).getChild("Biss"));
                assertEquals(ownTriangles, triangles(personalModel));
                var small = snapshot(person, hatchling);
                assertTrue(small.humanTriangles() < state.humanTriangles() * .6);
                assertTrue(small.dragonTriangles() < state.dragonTriangles() * .6);
                skinningUnchanged(state, small);
                verifySupport(person, weapon, action);
                show(scene, hero, rig, ready, "#3");
                var selected = snapshot(person, hatchling);
                assertEquals(state.dragonTriangles(), selected.dragonTriangles());
                assertEquals(small.humanTriangles(), selected.humanTriangles());
                skinningUnchanged(state, selected);
                scene.quality(HIGH);
                show(scene, hero, rig, ready, "");
                assertEquals(state, snapshot(person, hatchling));
                assertEquals(dragonAction.equals("fire"), fx.getCullHint() != Spatial.CullHint.Always);
                assertEquals(dragonAction.equals("attack"), warning.getCullHint() != Spatial.CullHint.Always);
            }
        }
    }

    /** Resolve corresponding package fallback independently and keep the original meadow colour.
     * @param folder disposable override folder
     * @throws IOException for fixture or model failure
     */
    @Test void independentFallback(@TempDir Path folder) throws IOException {
        ModelsTest.violet(folder);
        Files.write(folder.resolve(Artwork.WARDROBE_SIMPLE.getId() + ".glb"), Artwork.WARDROBE.bundled());
        Files.write(folder.resolve(Artwork.HATCHLING_SIMPLE.getId() + ".glb"), Artwork.HATCHLING_SIMPLE.bundled());
        var models = Models.open(assets, folder);
        assertTrue(models.local(Artwork.WARDROBE));
        assertFalse(models.local(Artwork.WARDROBE_SIMPLE));
        assertFalse(models.local(Artwork.HATCHLING));
        assertTrue(models.local(Artwork.HATCHLING_SIMPLE), models.notices()::toString);
        var body = Human.load(models, Gear.load(models));
        var regular = Human.load(new Models(assets), Gear.load(models));
        var violet = new ColorRGBA(.51f, .05f, .79f, 1);
        assertEquals(violet, body.clothes().tunic().getParamValue("BaseColor"));
        regular.detail().choose(SIMPLE, 150, false);
        body.detail().choose(SIMPLE, 150, false);
        assertEquals(triangles(regular.model()), triangles(body.model()));
        assertEquals(violet, body.clothes().tunic().getParamValue("BaseColor"));
        body.detail().choose(HIGH, 150, false);
        assertEquals(violet, body.clothes().tunic().getParamValue("BaseColor"));
        regular.detail().choose(HIGH, 150, false);
        regular.clothes().tunic().setColor("BaseColor", ColorRGBA.Cyan);
        regular.detail().choose(SIMPLE, 150, false);
        assertEquals(ColorRGBA.Cyan, regular.clothes().tunic().getParamValue("BaseColor"));
    }

    /** A valid local simple mesh inherits the full appearance and gets its own UV projection.
     * @param folder disposable override folder
     * @throws IOException for fixture or model failure
     */
    @Test void matchingAppearance(@TempDir Path folder) throws IOException {
        ModelsTest.violet(folder);
        Files.write(folder.resolve(Artwork.WARDROBE_SIMPLE.getId() + ".glb"), Artwork.WARDROBE_SIMPLE.bundled());
        Files.write(folder.resolve("cloth.png"), ModelPaintTest.pattern(16, BufferedImage.TYPE_INT_RGB));
        var mapping = (ObjectNode) Artwork.WARDROBE.mapping();
        mapping.putObject("textures").put("base_chest_tunic", "cloth.png");
        Files.writeString(folder.resolve("wardrobe.json"), mapping.toString());
        var models = Models.open(assets, folder);
        assertTrue(models.local(Artwork.WARDROBE));
        assertTrue(models.local(Artwork.WARDROBE_SIMPLE), models.notices()::toString);
        var body = Human.load(models, Gear.load(models));
        var paint = body.clothes().tunic();
        assertEquals(new ColorRGBA(.51f, .05f, .79f, 1), paint.getParamValue("BaseColor"));
        assertNotNull(paint.getParam("BaseColorMap"));
        var full = triangles(body.model());
        body.detail().choose(SIMPLE, 150, false);
        assertTrue(triangles(body.model()) < full * .6);
        assertSame(paint, body.clothes().tunic());
        body.model().depthFirstTraversal(part -> {
            if (part instanceof Geometry g && g.getMaterial() == paint) {
                var uv = g.getMesh().getBuffer(VertexBuffer.Type.TexCoord);
                assertNotNull(uv);
                assertEquals(g.getMesh().getVertexCount(), uv.getNumElements());
            }
        });
        body.detail().choose(HIGH, 150, false);
        assertEquals(full, triangles(body.model()));
        assertSame(paint, body.clothes().tunic());
        var simpleMapping = (ObjectNode) Artwork.WARDROBE_SIMPLE.mapping();
        simpleMapping.putObject("textures").put("base_chest_tunic", "cloth.png");
        Files.writeString(folder.resolve("wardrobe-simple.json"), simpleMapping.toString());
        var fallback = Models.open(assets, folder);
        assertTrue(fallback.local(Artwork.WARDROBE));
        assertFalse(fallback.local(Artwork.WARDROBE_SIMPLE));
        assertTrue(fallback.notices().contains("wardrobe-simple · Paket · Textur der Detailform zuordnen"));
    }

    /** Compare items and validated gameplay presentation independently of triangle counts.
     * @param full full-detail result
     * @param simple reduced or mixed result
     */
    private static void skinningUnchanged(Snapshot full, Snapshot simple) {
        assertEquals(full.humanTime(), simple.humanTime());
        assertEquals(full.dragonTime(), simple.dragonTime());
        assertEquals(full.poses(), simple.poses());
        assertEquals(full.mouth(), simple.mouth());
        assertEquals(full.fire(), simple.fire());
        assertEquals(full.warning(), simple.warning());
    }

    /** Inspect two distinct observations, including the display-only warning.
     * @param person identified equipped human
     * @param hatchling current visible dragon
     * @return rig state and actual exported triangles
     */
    private static Snapshot snapshot(Spatial person, Spatial hatchling) {
        var human = skin(person).getArmature();
        var dragon = skin(hatchling).getArmature();
        var poses = List.of(human.getJoint("grip.R").getModelTransform().clone(),
                human.getJoint("grip.L").getModelTransform().clone(),
                dragon.getJoint("wing.L").getModelTransform().clone());
        var mouth = ((Node) hatchling).getChild("Funken");
        var warning = ((Node) hatchling).getChild("Biss");
        return new Snapshot(triangles(person), triangles(hatchling),
                skin(person).getSpatial().getControl(AnimComposer.class).getTime(),
                skin(hatchling).getSpatial().getControl(AnimComposer.class).getTime(),
                poses, mouth.getWorldTransform().clone(), mouth.getCullHint(), warning.getCullHint());
    }

    /** One instantaneous graph observation.
     * @param humanTriangles triangles using the human skin
     * @param dragonTriangles triangles using the dragon skin
     * @param humanTime confirmed human clip time
     * @param dragonTime confirmed dragon clip time
     * @param poses left and right hand and wing transforms
     * @param mouth flame attachment pose
     * @param fire current flame visibility
     * @param warning current bite warning visibility
     */
    private record Snapshot(int humanTriangles, int dragonTriangles, double humanTime, double dragonTime,
                            List<Transform> poses, Transform mouth, Spatial.CullHint fire, Spatial.CullHint warning) {}

    /** Inspect the active control below a world actor.
     * @param actor actor node
     * @return its only skinned body
     * @throws java.util.NoSuchElementException if the renderer did not attach a skinned model
     */
    private static SkinningControl skin(Spatial actor) {
        var skins = new ArrayList<SkinningControl>();
        actor.depthFirstTraversal(piece -> {
            var control = piece.getControl(SkinningControl.class);
            if (control != null) skins.add(control);
        });
        return skins.getFirst();
    }

    /** Compare only the weighted surface; loose gear and fire are separate meshes.
     * @param actor one released actor
     * @return triangle total across material regions
     */
    private static int triangles(Spatial actor) {
        int[] count = {0};
        actor.depthFirstTraversal(part -> {
            if (part instanceof Geometry g && g.getMesh().isAnimated()) count[0] += g.getTriangleCount();
        });
        return count[0];
    }

    /** Check the second hand against the physical marker in the greatsword.
     * @param person current actor
     * @param weapon prop kept through the model switch
     * @param action attack or block
     */
    private static void verifySupport(Spatial person, Spatial weapon, String action) {
        var skin = skin(person);
        if (action.equals("attack")) {
            var second = ((Node) weapon).getChild("greatsword_second").getWorldTranslation();
            var support = skin.getAttachmentsNode("grip.L").getWorldTranslation();
            assertTrue(second.distance(support) < .001f);
        } else {
            assertSame(skin.getAttachmentsNode("grip.L"), weapon.getParent());
        }
    }

    /** Present one immutable confirmed frame without advancing simulation time.
     * @param scene prepared world scene
     * @param hero local owner
     * @param rig active camera
     * @param play last approved release
     * @param selected authorised opponent key or empty
     */
    private static void show(PersonalScene scene, Hero hero, CameraRig rig, Play play, String selected) {
        scene.show(2000, 1420, hero, play, rig, null, Map.of(), play.frame().actors(), null, selected);
        scene.update();
    }

    /** Place an equipped human and a dragon at separate view positions.
     * @param sequence approved view number
     * @param self local actor
     * @param humanAction attack or block
     * @param dragonAction fly, fire or a visible bite
     * @return approved personal release
     */
    private static Play release(int sequence, Actor self, String humanAction, String dragonAction) {
        var types = Map.of("long", "greatsword", "guard", "shield");
        var person = new Actor("Kira", 16, 12, 20, humanAction, .45,
                Set.of(humanAction.equals("attack") ? "long" : "guard"), null, 2, 0);
        var hatchling = new Actor(Game.ACCOUNT_DRAGON, 17.5, 14, 90, dragonAction,
                dragonAction.equals("attack") ? .2 : .7, Set.of(), null, 3, -1);
        var data = new Frame(sequence, List.of(self, person, hatchling), Map.of(), types, Set.of(), "walk", "", "");
        return new Play(null, data, sequence, 0, List.of(), true, true, sequence, null, null,
                null, null, null, null, null, List.of());
    }
}
