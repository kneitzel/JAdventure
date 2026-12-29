package org.jadv.client.render.equipment;

import com.jme3.anim.SkinningControl;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;
import com.jme3.system.NullRenderer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.model.Artwork;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.quality.ModelQuality;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Validate the real rigid exports and their placement on compatible humanoid bodies. */
@Tag("JADV-168")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class EquipmentExpansionTest {
    /** Reviewed body models and their per-window copies. */
    private final Models models = new Models(new DesktopAssetManager(true));

    /** The same active world view draws all new visible types and falls back on an unmapped type. */
    @Test void ground() {
        var drops = new HashMap<String, Point>();
        var types = new HashMap<String, String>();
        int column = 10;
        for (var type : Gear.Type.values()) {
            if (type.art != Artwork.GEAR_EXPANSION) continue;
            drops.put(type.key(), new Point(column++, 15));
            types.put(type.key(), type.key());
        }
        assertEquals(10, drops.size());
        drops.put("fibre", new Point(14, 14));
        types.put("fibre", "wood");
        var self = new Actor("Mira", 15, 15, 0, "idle", 0, Set.of(), null);
        var frame = new Frame(1, List.of(self), drops, types, Set.of(), "walk", "", "");
        var release = new Play(null, frame, 1, 0, List.of(), true, true, 1, null, null,
                null, null, null, null, null, List.of());
        var manager = new RenderManager(new NullRenderer());
        var camera = new CameraRig();
        camera.layout(900, 600, new Tools.Box(0, 0, 900, 600));
        camera.accept(self, null);
        try (var scene = new PersonalScene(models, manager)) {
            var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
            scene.show(900, 600, new Hero(UUID.randomUUID(), "Mira", "human"), release, camera, null, Map.of());
            scene.update();
            for (var id : drops.keySet()) {
                var group = (Node) stage.getChild("ground:" + id);
                assertNotNull(group.getChild(id.equals("fibre") ? "Fund" : id), id);
            }
        }
    }

    /** Both daggers have independent handles. A long bow or staff spans existing hand joints.
     * @throws IOException for damaged packaged rigs
     */
    @Test void grips() throws IOException {
        var body = Human.load(models, Gear.load(models), BodyForm.ORC_MALE);
        var skin = skin(body.model());
        var dagger = Gear.Type.DAGGER;
        body.clothes().wear(new Outfit(Map.of(), Set.of(dagger), Map.of("main", dagger, "off", dagger)));
        var main = skin.getAttachmentsNode("grip.R").getChild("dagger");
        var off = skin.getAttachmentsNode("grip.L").getChild("dagger");
        assertNotNull(main);
        assertNotNull(off);
        assertNotSame(main, off);
        for (var type : List.of(Gear.Type.STAFF, Gear.Type.BOW)) {
            var visible = new Outfit(Map.of(), Set.of(type), Map.of("main", type, "off", type));
            body.clothes().wear(visible);
            body.clock().setCurrentAction("walk");
            body.clock().setTime(.17);
            body.model().updateLogicalState(0);
            body.model().updateGeometricState();
            var weapon = (Node) skin.getAttachmentsNode("grip.R").getChild(type.key());
            assertNotNull(weapon);
            assertNull(main.getParent());
            assertNull(off.getParent());
            var marker = weapon.getChild(type.key() + "_second");
            var palm = skin.getAttachmentsNode("grip.L");
            float distance = marker.getWorldTranslation().distance(palm.getWorldTranslation());
            assertTrue(distance < .09f, type.key() + " distance " + distance);
        }
        body.clothes().wear(Outfit.BASE);
        assertNull(skin.getAttachmentsNode("grip.R").getChild("bow"));
    }

    /** Boots, coat and robe substitute or overlay the intended partitions across the shared rig.
     * @throws IOException on an inconsistent packaged model
     */
    @Test void garments() throws IOException {
        var gear = Gear.load(models);
        assertEquals(3, gear.garments().pieces().size());
        for (var form : BodyForm.values()) {
            var body = Human.load(models, gear, form);
            var rig = skin(body.model());
            var manager = new RenderManager(new NullRenderer());
            var viewport = manager.createMainView("Gewichtungsprüfung", new com.jme3.renderer.Camera(1, 1));
            rig.setHardwareSkinningPreferred(false);
            rig.render(manager, viewport);
            body.clothes().wear(new Outfit(Map.of(), Set.of(Gear.Type.BOOTS, Gear.Type.TRAVEL_COAT, Gear.Type.ROBE)));
            var boots = geometry(body.model(), "boots_leather");
            var coat = geometry(body.model(), "travel_coat");
            var robe = geometry(body.model(), "robe_violet");
            assertNotSame(gear.garments().pieces().get(Gear.Type.BOOTS).getFirst().getMesh(), boots.getMesh());
            for (var garment : List.of(boots, coat, robe)) {
                assertEquals(Spatial.CullHint.Inherit, garment.getLocalCullHint());
                assertEquals(VertexBuffer.Usage.Stream, garment.getMesh().getBuffer(VertexBuffer.Type.Position).getUsage());
            }
            assertEquals(Spatial.CullHint.Always, geometry(body.model(), "base_chest_tunic").getLocalCullHint());
            body.clock().setCurrentAction("walk");
            body.clock().setTime(.28);
            body.detail().choose(ModelQuality.SIMPLE, 32, false);
            body.model().updateLogicalState(0);
            rig.render(manager, viewport);
            var targets = Arrays.asList(rig.getTargets());
            for (var garment : List.of(boots, coat, robe)) assertTrue(targets.contains(garment.getMesh()));
            body.clothes().wear(Outfit.BASE);
            for (var garment : List.of(boots, coat, robe)) assertNull(garment.getParent());
            assertEquals(Spatial.CullHint.Inherit, geometry(body.model(), "base_chest_tunic").getLocalCullHint());
        }
    }

    /** @param root test body
     * @param material exact material key
     * @return the selected weighted geometry */
    private static Geometry geometry(Spatial root, String material) {
        var result = new ArrayList<Geometry>();
        root.depthFirstTraversal(part -> {
            if (part instanceof Geometry g && material.equals(g.getMaterial().getName())) result.add(g);
        });
        return result.getFirst();
    }

    /** @param root test body
     * @return existing rig control */
    private static SkinningControl skin(Spatial root) {
        var result = new ArrayList<SkinningControl>();
        root.depthFirstTraversal(part -> {
            var control = part.getControl(SkinningControl.class);
            if (control != null) result.add(control);
        });
        return result.getFirst();
    }
}
