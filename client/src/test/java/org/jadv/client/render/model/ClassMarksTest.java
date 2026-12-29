package org.jadv.client.render.model;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.bounding.BoundingBox;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.system.NullRenderer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import org.jadv.client.account.CharacterPicker;
import org.jadv.client.account.HumanPreview;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.equipment.Outfit;
import org.jadv.client.render.quality.ModelQuality;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Vocation;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the real authored class mesh over the same armour with both geometry levels. */
@Tag("JADV-167")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class ClassMarksTest {
    /** Identical sample protection without a weapon. */
    private static final Outfit ARMOUR = new Outfit(Outfit.BASE.styles(), Set.of(Gear.Type.CHEST, Gear.Type.LEGS));

    /** Bind all class shapes on all playable forms at rest and in the current movement phase.
     * @throws IOException if a real packaged rig is incomplete
     */
    @Test void allForms() throws IOException {
        var models = new Models(new DesktopAssetManager(true));
        var gear = Gear.load(models);
        assertEquals(5, models.marks().styles().size());
        for (var form : BodyForm.values()) {
            var body = Human.load(models, gear, form);
            assertTrue(body.clothes().wear(ARMOUR));
            var outlines = new HashSet<String>();
            for (var vocation : Vocation.HUMAN) {
                body.classMark(vocation.key());
                var mark = marker(body.model(), vocation.key());
                assertNotNull(mark, form + ": " + vocation.key());
                assertEquals(1, markCount(body.model()));
                body.clock().setCurrentAction("idle");
                body.clock().setTime(0);
                body.model().updateLogicalState(0);
                body.model().updateGeometricState();
                var bound = (BoundingBox) mark.getWorldBound();
                assertTrue(bound.getCenter().y > 1 && bound.getCenter().y < 1.65);
                assertTrue(outlines.add(bound.toString()), vocation.key());
                var still = mark.getWorldRotation().clone();
                body.detail().choose(ModelQuality.SIMPLE, 32, false);
                body.clock().setCurrentAction("walk");
                body.clock().setTime(.17);
                body.model().updateLogicalState(0);
                body.model().updateGeometricState();
                assertNotEquals(still, mark.getWorldRotation());
                assertSame(mark, marker(body.model(), vocation.key()));
                body.detail().choose(ModelQuality.HIGH, 32, false);
                assertEquals(.17, body.clock().getTime(), 1e-5);
                assertSame(mark, marker(body.model(), vocation.key()));
            }
            body.classMark("");
            assertEquals(0, markCount(body.model()));
        }
    }

    /** Model and material replacements on one actor leave the second actor's class untouched.
     * @throws IOException on an invalid rig or wardrobe
     */
    @Test void independent() throws IOException {
        var models = new Models(new DesktopAssetManager(true));
        var gear = Gear.load(models);
        var mine = Human.load(models, gear, BodyForm.ORC_FEMALE);
        var other = Human.load(models, gear, BodyForm.HUMAN_FEMALE);
        mine.classMark("mage");
        other.classMark("mage");
        var mineMark = marker(mine.model(), "mage");
        var otherMark = marker(other.model(), "mage");
        assertNotSame(mineMark, otherMark);
        var mineMaterial = firstMesh(mineMark).getMaterial();
        var otherMaterial = firstMesh(otherMark).getMaterial();
        assertNotSame(mineMaterial, otherMaterial);
        ColorRGBA unchanged = otherMaterial.getParamValue("BaseColor");
        mineMaterial.setColor("BaseColor", ColorRGBA.Red);
        assertEquals(unchanged, otherMaterial.getParamValue("BaseColor"));
        mine.clothes().wear(ARMOUR);
        assertSame(mineMark, marker(mine.model(), "mage"));
        mine.classMark("rogue");
        assertNull(marker(mine.model(), "mage"));
        assertNotNull(marker(mine.model(), "rogue"));
        assertSame(otherMark, marker(other.model(), "mage"));
    }

    /** Changing class in an active preview draws the correct ornament without starting a world visit. */
    @Test void preview() {
        var manager = new RenderManager(new NullRenderer());
        try (var preview = new HumanPreview(new DesktopAssetManager(true), manager)) {
            for (var vocation : Vocation.HUMAN) {
                var look = new CharacterPicker.Look(0, 0, "idle", ARMOUR, BodyForm.ORC_MALE, vocation.key());
                preview.show(800, 600, .5f, 1, 0, 1, look);
                var stage = manager.getMainViews().getFirst().getScenes().getFirst();
                assertNotNull(marker(stage, vocation.key()));
                assertEquals(1, markCount(stage));
            }
        }
    }

    /** @param model drawing root
     * @param key exact published class mesh node
     * @return the class ornament, or null if absent */
    private static Spatial marker(Spatial model, String key) {
        return ((Node) model).getChild(key + "_art");
    }

    /** @param mark class model
     * @return first geometry bound to a material */
    private static Geometry firstMesh(Spatial mark) {
        var meshes = new ArrayList<Geometry>();
        mark.depthFirstTraversal(node -> { if (node instanceof Geometry geometry) meshes.add(geometry); });
        return meshes.getFirst();
    }

    /** @param model drawing root
     * @return number of class attachments actually visible */
    private static long markCount(Spatial model) {
        return Vocation.HUMAN.stream().filter(vocation -> marker(model, vocation.key()) != null).count();
    }
}
