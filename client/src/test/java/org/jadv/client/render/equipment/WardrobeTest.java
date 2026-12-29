package org.jadv.client.render.equipment;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.system.NullRenderer;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.client.render.equipment.Outfit.*;
import static org.junit.jupiter.api.Assertions.*;

/** The real GLB materials, hand nodes and loose models must follow independent selections. */
@Tag("JADV-18") @Tag("JADV-19")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class WardrobeTest {
    /** Common cache to expose unintentional mutation across clones. */
    private final DesktopAssetManager assets = new DesktopAssetManager(true);

    /** Record all visible body and garment materials without depending on mesh order.
     * @param root actor model
     * @return material names and colours
     */
    private static Map<String, ColorRGBA> visible(Spatial root) {
        var result = new HashMap<String, ColorRGBA>();
        root.depthFirstTraversal(piece -> {
            if (piece instanceof Geometry g && g.getCullHint() != Spatial.CullHint.Always) {
                var material = g.getMaterial();
                ColorRGBA color = material.getParamValue("BaseColor");
                result.put(material.getName(), color.clone());
            }
        });
        return result;
    }

    /** Cycle every part separately before mixing all three styles, then dye one layer.
     * @throws IOException if a real export is missing
     */
    @Test void parts() throws IOException {
        var library = Gear.load(new Models(assets));
        var first = Human.load(new Models(assets), library);
        var second = Human.load(new Models(assets), library);
        var original = visible(second.model());
        var outfit = Outfit.BASE;
        for (var region : Region.values()) {
            for (var style : Style.values()) {
                var before = visible(first.model());
                outfit = outfit.with(region, style);
                first.clothes().wear(outfit);
                var after = visible(first.model());
                String group = "_" + region.name().toLowerCase(Locale.ROOT) + "_";
                String prefix = style.name().toLowerCase(Locale.ROOT) + group;
                assertTrue(after.keySet().stream().anyMatch(n -> n.startsWith(prefix)), prefix);
                assertTrue(after.keySet().stream().filter(n -> n.contains(group) && !n.startsWith("body_"))
                        .allMatch(n -> n.startsWith(prefix)));
                before.keySet().removeIf(n -> n.contains(group));
                after.keySet().removeIf(n -> n.contains(group));
                assertEquals(before, after);
            }
            outfit = outfit.with(region, Style.values()[region.ordinal() % Style.values().length]);
            first.clothes().wear(outfit);
        }
        var expected = visible(first.model());
        assertTrue(expected.keySet().stream().anyMatch(n -> n.startsWith("knight_")));
        assertTrue(expected.keySet().stream().anyMatch(n -> n.startsWith("ranger_")));
        var violet = new ColorRGBA(.165f, .079f, .845f, 1);
        first.clothes().tunic().setColor("BaseColor", violet);
        assertNotNull(expected.replace("base_chest_tunic", violet));
        assertEquals(expected, visible(first.model()));
        assertEquals(original, visible(second.model()));
    }

    /** Change one held shield without recolouring its neighbour, a drop or the shared template.
     * @throws IOException if a real export is missing
     */
    @Test void shieldDye() throws IOException {
        var gear = Gear.load(new Models(assets));
        var type = Gear.Type.SHIELD;
        var first = gear.copy(type);
        var second = gear.copy(type);
        var loose = gear.loose(type);
        var original = visible(gear.pieces().get(type));
        assertEquals(original, visible(first));
        first.depthFirstTraversal(piece -> {
            if (piece instanceof Geometry g) g.getMaterial().setColor("BaseColor", ColorRGBA.Magenta.clone());
        });
        assertNotEquals(original, visible(first));
        assertEquals(original, visible(second));
        assertEquals(original, visible(loose));
        assertEquals(original, visible(gear.pieces().get(type)));
    }

    /** Publish only the passed handles, with five independent types at distinct locations.
     * @param sequence approved view
     * @param types personal type table
     * @param worn equipped handles
     * @param drops visible offers
     * @return personal release
     */
    private static Play release(int sequence, Map<String, String> types, Set<String> worn, Map<String, Point> drops) {
        var self = new Actor("Lia", 17, 15, 0, "walk", .125, worn, null);
        var other = new Actor("Lia", 18, 15, 90, "block", .15, Set.of("worn-shield"), null, 2, 0);
        var frame = new Frame(sequence, List.of(self, other), drops, types, Set.of(), "walk", "", "");
        return new Play(null, frame, sequence, 0, List.of(), true, true, sequence, null, null,
                null, null, null, null, null, List.of());
    }

    /** Show every type loose, then move exactly those identifiers to the player. Swap both hands.
     * The namesake never inherits the local loadout.
     */
    @Test @Tag("JADV-16") @Tag("JADV-25") @Tag("JADV-78") void equipment() {
        var types = Map.of("a", "sword", "b", "shield", "c", "greatsword", "d", "chest", "e", "legs",
                "worn-shield", "shield");
        var drops = Map.of("a", new Point(14, 15), "b", new Point(15, 15), "c", new Point(16, 15),
                "d", new Point(17, 16), "e", new Point(18, 16));
        var manager = new RenderManager(new NullRenderer());
        var hero = new Hero(UUID.randomUUID(), "Lia", "human");
        try (var scene = new PersonalScene(assets, manager)) {
            var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
            var camera = new CameraRig();
            camera.layout(900, 600, new Tools.Box(0, 0, 900, 600));
            var first = release(1, types, Set.of(), drops);
            camera.accept(first.frame().actors().getFirst(), null);
            scene.show(900, 600, hero, first, camera, null, Map.of());
            scene.update();
            for (var id : drops.keySet()) {
                var offer = (Node) stage.getChild("ground:" + id);
                assertNotNull(offer.getChild(types.get(id)));
                assertTrue(offer.getWorldBound().getCenter().y > 0);
            }
            var other = (Node) stage.getChild("#2");
            var shield = other.getChild("shield");
            assertNotNull(shield);
            var pair = release(2, types, Set.of("a", "b", "d", "e"), Map.of());
            scene.show(900, 600, hero, pair, camera, null, Map.of());
            scene.update();
            for (var id : drops.keySet()) assertNull(stage.getChild("ground:" + id));
            var self = (Node) stage.getChild("Spielfigur");
            var sword = self.getChild("sword");
            assertNotNull(sword);
            assertNotNull(self.getChild("shield"));
            assertNotSame(shield, self.getChild("shield"));
            var materials = visible(self.getChild(0));
            assertTrue(materials.containsKey("armor_chest_plate"));
            assertTrue(materials.containsKey("armor_legs_pad"));
            assertFalse(materials.containsKey("base_chest_tunic"));
            var both = release(3, types, Set.of("c"), Map.of());
            scene.show(900, 600, hero, both, camera, null, Map.of());
            scene.update();
            assertNotNull(self.getChild("greatsword"));
            assertNull(self.getChild("shield"));
            assertNull(sword.getParent());
            assertSame(shield, other.getChild("shield"));
            assertTrue(visible(self.getChild(0)).containsKey("base_chest_tunic"));
            scene.hide();
            assertNull(other.getParent());
            assertNull(self.getChild("greatsword"));
        }
    }
}
