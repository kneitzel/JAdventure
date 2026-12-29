package org.jadv.client.render.equipment;

import com.jme3.anim.AnimComposer;
import com.jme3.anim.SkinningControl;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;
import org.jadv.client.render.model.Clip;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the bundled moving rig without depending on the appearance of an item. */
@Tag("JADV-13")
@Tag("JADV-16")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class GripTest {
    /** One model cache for all characters within a test. */
    private final DesktopAssetManager assets = new DesktopAssetManager(true);

    /** Measure both named grips at authored samples and in between, across body widths. */
    @Test void bothHandsFollowGreatsword() {
        var actor = load();
        var blade = item("greatsword");
        actor.hands.equip(blade, null, true);
        for (float width : new float[]{1, .84f, 1.21f}) {
            actor.model.setLocalScale(width, 1, width);
            for (var clip : Clip.values()) {
                actor.clock.setCurrentAction(clip.key());
                float step = (float) actor.clock.getCurrentAction().getLength() / 96;
                actor.tick(0);
                var first = actor.point("grip.L");
                float travel = 0;
                for (int i = 0; i < 96; i++) {
                    actor.tick(step);
                    String frame = clip + " " + width + " #" + i;
                    actor.touch(".R", blade, "greatsword_grip", frame);
                    actor.touch(".L", blade, "greatsword_second", frame);
                    travel = Math.max(travel, first.distance(actor.point("grip.L")));
                    actor.lengths(".R");
                    actor.lengths(".L");
                }
                assertTrue(travel > .01f, clip.key());
            }
        }
    }

    /** Independent props follow both raw hand tracks through every clip change. */
    @Test void swordAndShieldFollow() {
        var actor = load();
        var sword = item("sword");
        var shield = item("shield");
        actor.hands.equip(sword, shield, false);
        for (var clip : Clip.values()) {
            actor.clock.setCurrentAction(clip.key());
            for (int i = 0; i < 24; i++) {
                actor.tick((float) actor.clock.getCurrentAction().getLength() / 24);
                actor.touch(".R", sword, "sword_grip", clip.key());
                actor.touch(".L", shield, "shield_grip", clip.key());
            }
        }
    }

    /** Switching from both independent hands to one shared weapon, then to no weapon, leaves no pose. */
    @Test void replaceAndRelease() {
        var actor = load();
        var other = load();
        var sword = item("sword");
        var shield = item("shield");
        var blade = item("greatsword");
        actor.clock.setCurrentAction("attack");
        other.clock.setCurrentAction("attack");
        actor.hands.equip(sword, shield, false);
        actor.tick(.07f);
        other.tick(.07f);
        actor.touch(".R", sword, "sword_grip", "attack");
        actor.touch(".L", shield, "shield_grip", "attack");
        actor.hands.equip(blade, null, true);
        actor.clock.setCurrentAction("block");
        other.clock.setCurrentAction("block");
        for (int i = 0; i < 5; i++) {
            actor.tick(.01f);
            other.tick(.01f);
        }
        assertNull(sword.getParent());
        assertNull(shield.getParent());
        assertTrue(actor.point("grip.L").distance(other.point("grip.L")) > .1f);
        var paused = actor.point("grip.L");
        actor.clock.setEnabled(false);
        actor.tick(.1f);
        assertEquals(0, paused.distance(actor.point("grip.L")), 1e-5);
        actor.hands.equip(null, null, false);
        actor.tick(.1f);
        assertNull(blade.getParent());
        for (var joint : other.skin.getArmature().getJointList()) {
            assertEquals(0, actor.point(joint.getName()).distance(other.point(joint.getName())), 1e-5);
        }
        actor.hands.equip(null, shield, false);
        actor.tick(.1f);
        actor.touch(".L", shield, "shield_grip", "shield only");
    }

    /** Reject a damaged second anchor and conflicting hands before removing the sword. */
    @Test void invalidReplacement() {
        var actor = load();
        actor.clock.setCurrentAction("walk");
        var sword = item("sword");
        actor.hands.equip(sword, null, false);
        var blade = item("greatsword");
        assertThrows(IllegalArgumentException.class, () -> actor.hands.equip(blade, item("shield"), true));
        blade.detachChildNamed("greatsword_second");
        assertThrows(IllegalArgumentException.class, () -> actor.hands.equip(blade, null, true));
        actor.tick(.3f);
        actor.touch(".R", sword, "sword_grip", "kept previous sword");
    }

    /**
     * Read the actual exported attachment markers independently of the equipment controller.
     * @param name item type
     * @return detached root
     */
    private Node item(String name) {
        return (Node) ((Node) assets.loadModel("models/human/gear.glb")).getChild(name).deepClone();
    }

    /**
     * Move and turn an independent character to test world coordinates.
     * @return character with imported controls
     */
    private Actor load() {
        var model = (Node) assets.loadModel("models/human/wardrobe.glb").deepClone();
        model.move(4, 2, -7).rotate(0, .9f, 0);
        var holder = model.getChild("MeadowHuman");
        var clock = holder.getControl(AnimComposer.class);
        var skin = holder.getControl(SkinningControl.class);
        var hands = new Grip(model, clock, skin);
        assertSame(clock, holder.getControl(1));
        assertSame(hands, holder.getControl(2));
        assertSame(skin, holder.getControl(3));
        return new Actor(model, clock, skin, hands);
    }

    /**
     * Live scene references for sampling each rendered frame.
     * @param model character root
     * @param clock clip player
     * @param skin armature owner
     * @param hands weapon control
     */
    private record Actor(Node model, AnimComposer clock, SkinningControl skin, Grip hands) {
        /**
         * Run one logical frame and refresh world positions.
         * @param step seconds since previous frame
         */
        void tick(float step) {
            model.updateLogicalState(step);
            model.updateGeometricState();
        }

        /**
         * Locate an animated joint independently of rigid attachment nodes.
         * @param name skeleton joint name
         * @return world position
         */
        Vector3f point(String name) {
            var joint = skin.getArmature().getJoint(name);
            return skin.getSpatial().localToWorld(joint.getModelTransform().getTranslation(), null);
        }

        /**
         * Compare an item's named contact point to the moving hand.
         * @param side anatomical suffix
         * @param item held root
         * @param marker expected item grip
         * @param frame tested situation
         */
        void touch(String side, Node item, String marker, String frame) {
            var contact = item.getChild(marker).getWorldTranslation();
            assertEquals(0, point("grip" + side).distance(contact), 1e-5, marker + " " + frame);
        }

        /**
         * Check shoulder to elbow and elbow to wrist against the model's rest lengths.
         * @param side anatomical suffix
         */
        void lengths(String side) {
            var rig = skin.getArmature();
            for (String name : new String[]{"forearm", "hand", "grip"}) {
                var joint = rig.getJoint(name + side);
                var start = joint.getParent().getModelTransform().getTranslation();
                var end = joint.getModelTransform().getTranslation();
                assertEquals(joint.getInitialTransform().getTranslation().length(), start.distance(end), 1e-5);
            }
        }
    }
}
