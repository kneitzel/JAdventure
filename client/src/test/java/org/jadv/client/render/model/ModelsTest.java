package org.jadv.client.render.model;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.NullRenderer;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.render.asset.LocalGlbTest;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.render.scene.PersonalSceneTest;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.client.render.model.Artwork.*;
import static org.junit.jupiter.api.Assertions.*;

/** Per-window local artwork, including the actual jME loader and the unchanged packaged cache. */
@Tag("JADV-18") @Tag("JADV-19")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
public final class ModelsTest {
    /** Deliberately shared to expose cache pollution between windows. */
    private final DesktopAssetManager assets = new DesktopAssetManager(true);
    /** Disposable directory, never a user's model directory. */
    @TempDir Path folder;

    /** Edit only the colour of the chest in a copy of the bundled export.
     * @param directory destination
     * @throws IOException for missing inputs or an unwritable directory
     */
    public static void violet(Path directory) throws IOException {
        var source = WARDROBE.bundled();
        var data = Game.JSON.readTree(LocalGlbTest.json(source));
        for (var material : data.path("materials")) {
            if (material.path("name").asText().equals("base_chest_tunic")) {
                ((ObjectNode) material.path("pbrMetallicRoughness")).putArray("baseColorFactor")
                        .add(.51).add(.05).add(.79).add(1);
            }
        }
        Files.write(directory.resolve("wardrobe.glb"), LocalGlbTest.replaceJson(source, data.toString()));
    }

    /** Inspect the undyed equipped base garment.
     * @param models catalogue to use
     * @return tunic colour
     * @throws IOException if a model cannot be used
     */
    private static ColorRGBA tunic(Models models) throws IOException {
        return Human.load(models, Gear.load(models)).clothes().tunic().getParamValue("BaseColor");
    }

    /** Another window and a later package-only session must never see the author colour.
     * @throws IOException on an unexpected file or loader failure
     */
    @Test void separate() throws IOException {
        var before = Models.open(assets, null);
        var original = tunic(before);
        violet(folder);
        Files.write(folder.resolve("gear.glb"), GEAR.bundled());
        Files.write(folder.resolve("hatchling.glb"), HATCHLING.bundled());
        var local = Models.open(assets, folder);
        assertEquals(List.of("wardrobe · Lokal", "gear · Lokal", "hatchling · Lokal"), local.notices());
        assertEquals(new ColorRGBA(.51f, .05f, .79f, 1), tunic(local));
        assertEquals(original, tunic(before));
        var after = Models.open(assets, null);
        assertEquals(original, tunic(after));
        assertFalse(after.local(WARDROBE));
        assertNotNull(Dragon.load(local));
        Files.writeString(folder.resolve("gear.glb"), "damaged");
        var retry = Models.open(assets, folder);
        assertTrue(retry.local(WARDROBE));
        assertTrue(retry.local(HATCHLING));
        assertFalse(retry.local(GEAR));
        assertTrue(retry.notices().get(1).startsWith("gear · Paket · Ungültiger GLB-Kopf"));
        assertNotNull(Gear.load(retry).loose(Gear.Type.SHIELD));
        Files.delete(folder.resolve("wardrobe.glb"));
        assertEquals(tunic(local), tunic(retry));
        assertEquals(original, tunic(Models.open(assets, folder)));
    }

    /** An explicitly selected, valid PNG can only be used by its assigned material.
     * @throws IOException for missing fixtures
     */
    @Test @Tag("JADV-64") void texture() throws IOException {
        violet(folder);
        var png = folder.resolve("cloth.png");
        Files.write(png, ModelPaintTest.pattern(16, BufferedImage.TYPE_INT_RGB));
        var file = folder.resolve("wardrobe.json");
        var data = (ObjectNode) WARDROBE.mapping();
        data.putObject("textures").put("base_chest_tunic", "cloth.png");
        Files.writeString(file, data.toString());
        var local = Models.open(assets, folder);
        assertTrue(local.local(WARDROBE), local.notices()::toString);
        var painted = Human.load(local, Gear.load(local));
        assertNotNull(painted.clothes().tunic().getParam("BaseColorMap"));
        Files.writeString(png, "invalid");
        var invalid = Models.open(assets, folder);
        assertFalse(invalid.local(WARDROBE));
        assertTrue(invalid.notices().getFirst().contains("PNG"));
        assertNull(Human.load(invalid, Gear.load(invalid)).clothes().tunic().getParam("BaseColorMap"));
        assertNotNull(painted.clothes().tunic().getParam("BaseColorMap"));
    }

    /** Never allow alternative paths, changed assignments, ambiguous JSON or oversized inputs.
     * @throws IOException on temporary file failure
     */
    @Test void directory() throws IOException {
        assertEquals(folder, StartMenu.Options.parse("--models=" + folder).models());
        assertNull(StartMenu.Options.parse().models());
        for (String invalid : List.of("--models", "--models=", "--models=relative", "--models=//host/share",
                "--models=https://example.invalid", "--models=\\\\host\\share")) {
            assertThrows(IllegalArgumentException.class, () -> StartMenu.Options.parse(invalid));
        }
        var file = folder.resolve("wardrobe.json");
        var data = (ObjectNode) WARDROBE.mapping();
        Files.writeString(file, data.toString());
        rejected("GLB-Datei fehlt");
        violet(folder);
        for (String invalid : List.of("../private.png", "/private.png", "https://example.invalid/private.png",
                "C:\\private.png", "dir/private.png", "NUL.png", "file:private.png", "a.png:stream")) {
            data.putObject("textures").put("base_chest_tunic", invalid);
            Files.writeString(file, data.toString());
            rejected("PNG-Pfad");
        }
        data.remove("textures");
        for (int i = 0; i < 9; i++) data.withObjectProperty("textures").put("area" + i, "cloth.png");
        Files.writeString(file, data.toString());
        rejected("acht PNG");
        data.remove("textures");
        Files.writeString(file, data.toString().replace("wardrobe.glb", "../private.glb"));
        rejected("Modellpfad");
        Files.writeString(file, data.toString().replace("MeadowHuman", "MeadowDragon"));
        rejected("Skelett");
        Files.writeString(file, data.toString().replace("grip.R", "missing"));
        rejected("Anker");
        Files.writeString(file, "{\"id\":\"wardrobe\"," + data.toString().substring(1));
        rejected("JSON");
        Files.write(file, new byte[16385]);
        rejected("zu groß");
        Files.delete(file);
        Files.write(folder.resolve("wardrobe.glb"), new byte[4 * 1024 * 1024 + 1]);
        rejected("zu groß");
    }

    /** Verify a bounded failure message independent of user input.
     * @param reason expected diagnosis
     */
    private void rejected(String reason) {
        var result = Models.open(assets, folder);
        assertFalse(result.local(WARDROBE));
        var message = result.notices().getFirst();
        assertTrue(message.startsWith("wardrobe · Paket · ") && message.contains(reason), message);
        assertFalse(message.contains("private"));
    }

    /** Even a valid external model must remain outside the selected folder.
     * @throws IOException on unexpected file failure
     */
    @Test void link() throws IOException {
        violet(folder);
        var child = Files.createDirectory(folder.resolve("selection"));
        try {
            Files.createSymbolicLink(child.resolve("wardrobe.glb"), folder.resolve("wardrobe.glb"));
        } catch (IOException | UnsupportedOperationException unavailable) {
            org.junit.jupiter.api.Assumptions.abort("No link support");
        }
        var result = Models.open(assets, child);
        assertFalse(result.local(WARDROBE));
        assertTrue(result.notices().getFirst().contains("Verknüpfungen"));
    }

    /** Preserve the exact frame and carried handles while rejected artwork falls back.
     * @throws IOException on a temporary file failure
     */
    @Test void inventory() throws IOException {
        violet(folder);
        Files.writeString(folder.resolve("gear.glb"), "damaged");
        var hero = new Hero(UUID.randomUUID(), "Isa", "human");
        var self = new Actor("Isa", 17, 15, 0, "walk", .2, Set.of("private"), null);
        var play = PersonalSceneTest.release(17, null, Map.of(), self);
        var camera = new CameraRig();
        camera.layout(900, 600, new Tools.Box(0, 0, 900, 600));
        camera.accept(self, null);
        var manager = new RenderManager(new NullRenderer());
        for (var choice : List.of(Models.open(assets, folder), Models.open(assets, null))) {
            try (var scene = new PersonalScene(choice, manager)) {
                scene.show(900, 600, hero, play, camera, null, Map.of());
                scene.update();
                var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
                assertNotNull(stage.getChild("sword"));
                assertEquals(Set.of("private"), play.frame().inventory());
                assertEquals(Set.of("private"), self.equipped());
            }
            assertTrue(manager.getMainViews().isEmpty());
        }
    }
}
