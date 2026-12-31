package de.jadventure.client.view;

import com.jme3.anim.AnimComposer;
import com.jme3.anim.Armature;
import com.jme3.anim.Joint;
import com.jme3.anim.SkinningControl;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.control.AbstractControl;

/**
 * Align held cosmetic gear on one animated original figure.
 *
 * <p>Construct the control with the figure, its composer and its skinning control.
 * It samples the rig's current attachment markers during the render-thread
 * control update, aligning equipment between clip playback and skinning.
 * Two-handed presentation uses both supplied attachment positions. The control
 * owns neither the game inventory nor the authorization for an equipment change.</p>
 */
final class Grip extends AbstractControl {
    /** Body width is applied to this root, outside the armature. */
    private final Spatial model;
    /** Instance shared with the skinning control. */
    private final Armature rig;
    /** Main arm and its rigid attachment point. */
    private final Arm right;
    /** Support arm and its rigid attachment point. */
    private final Arm left;
    /** Secondary grip in the held model's local axes, null for independent hands. */
    private Vector3f secondary;

    /**
     * Bind the imported joints and insert the correction before the skin consumes the pose.
     * @param model independent character root
     * @param clock character clip player
     * @param skin control on the same MeadowHuman node
     * @throws IllegalArgumentException if the rig or control order is incompatible
     */
    Grip(Spatial model, AnimComposer clock, SkinningControl skin) {
        this.model = model;
        rig = skin.getArmature();
        Spatial holder = skin.getSpatial();
        if (holder == null || holder.getNumControls() < 2 || holder != clock.getSpatial()
                || holder.getControl(0) != clock || holder.getControl(1) != skin) {
            throw new IllegalArgumentException("Unerwartete Reihenfolge der Animation");
        }
        right = new Arm(skin, ".R");
        left = new Arm(skin, ".L");
        holder.addControlAt(1, this);
        // Transition blending starts from the previous local transforms. Give
        // the composer its own pose back before it samples the next frame.
        holder.addControlAt(0, new AbstractControl() {
            /** {@inheritDoc} */
            @Override protected void controlUpdate(float seconds) {
                right.restore();
                left.restore();
            }

            /** {@inheritDoc} */
            @Override protected void controlRender(RenderManager manager, ViewPort view) {}
        });
    }

    /**
     * Replace the confirmed pair as a unit. Each item root is centred on its named grip.
     * @param main piece in the main hand or null
     * @param off independent off-hand piece or null
     * @param twoHanded true when both hands hold main
     * @throws IllegalArgumentException if the pair or its grip markers are incompatible
     */
    void equip(Spatial main, Spatial off, boolean twoHanded) {
        Vector3f support = null;
        if (main != null) marker(main, "grip");
        if (off != null) marker(off, "grip");
        if (twoHanded) {
            if (main == null || off != null) throw new IllegalArgumentException("Zweihandgriff belegt beide Hände");
            support = marker(main, "second");
        }
        right.replace(main);
        left.replace(off);
        secondary = support;
    }

    /**
     * Verify the exported grip convention before detaching anything.
     * @param root independent item
     * @param part distinction between lead and support
     * @return marker position in metres
     * @throws IllegalArgumentException if the child is absent or displaced
     */
    private static Vector3f marker(Spatial root, String part) {
        String name = root.getName() + "_" + part;
        Spatial child = root instanceof Node node ? node.getChild(name) : null;
        if (child == null || child.getParent() != root) throw new IllegalArgumentException("Griff fehlt: " + name);
        var location = child.getLocalTranslation();
        float metres = location.length();
        if (!(part.equals("grip") ? metres < 1e-6f : metres > .05f && metres < .42f)) {
            throw new IllegalArgumentException("Ungültiger Griff: " + name);
        }
        return location.clone();
    }

    /**
     * Read this frame's shoulder and hand positions. A raised main arm pitches the
     * blade forward while a raised shield arm turns the guard across the chest.
     * @param seconds frame duration, already consumed by the composer
     */
    @Override protected void controlUpdate(float seconds) {
        if (right.item == null && left.item == null) return;
        rig.update();
        var chest = right.upper.getParent().getModelTransform().getRotation();
        var swing = chest.inverse().mult(right.reach());
        float lift = swing.y + .5f;
        float guard = chest.inverse().mult(left.reach()).y + .5f;
        if (left.item != null) {
            var normal = chest.mult(new Vector3f(.8f - guard, 0, .6f + guard));
            var direction = new Quaternion().lookAt(normal, Vector3f.UNIT_Y);
            if (left.item.getName().equals("dagger")) {
                direction.multLocal(new Quaternion().fromAngleAxis(-FastMath.HALF_PI, Vector3f.UNIT_X));
            }
            left.orient(direction);
        }
        if (right.item == null) return;
        var axis = chest.mult(new Vector3f(-.35f + .5f * swing.x - guard,
                .72f - .8f * lift, .65f + .65f * lift)).normalizeLocal();
        var front = chest.mult(Vector3f.UNIT_X).crossLocal(axis).normalizeLocal();
        var orientation = right.item.getName().equals("bow")
                ? new Quaternion().lookAt(chest.mult(new Vector3f(1, 0, -.25f)), chest.mult(Vector3f.UNIT_Y))
                : new Quaternion().fromAxes(axis.cross(front), axis, front);
        if (secondary != null) {
            // Centre the grip in front of the torso, retaining the sampled swing and lift.
            var centre = right.shoulder().add(left.shoulder()).multLocal(.5f);
            var lead = centre.add(chest.mult(new Vector3f(-.025f + .13f * swing.x,
                    -.17f + .53f * lift + .18f * guard, .32f + .1f * swing.z)));
            // jME scales a child's offset before rotating it. Invert the width
            // when mapping that offset back into the unscaled skeleton.
            var scale = model.getWorldScale();
            var support = lead.add(orientation.mult(secondary).multLocal(scale.y).divideLocal(scale));
            right.bend(lead, chest.mult(new Vector3f(-1, -1, 0)));
            left.bend(support, chest.mult(new Vector3f(1, -1, 0)));
        }
        right.orient(orientation);
    }

    /** {@inheritDoc} */
    @Override protected void controlRender(RenderManager manager, ViewPort view) {
        // Both rigid and skinned geometry already share the same logical frame.
    }

    /** Two linked segments with the wrist and hand held in their sampled relative pose. */
    private static final class Arm {
        /** Shoulder pivot. */
        private final Joint upper;
        /** Elbow pivot. */
        private final Joint lower;
        /** Anchor inside the glove. */
        private final Joint grip;
        /** Rigid props bypass skinning through the engine's attachment node. */
        private final Node socket;
        /** Independent prop currently held, or null. */
        private Spatial item;
        /** Shoulder pose to restore if the clip stops or the weapon changes. */
        private Quaternion sampledUpper;
        /** Matching elbow pose. */
        private Quaternion sampledLower;

        /**
         * Resolve the arm chain back from the palm.
         * @param skin owner of the moving socket
         * @param side anatomical suffix
         * @throws IllegalArgumentException for a missing socket or an incompatible arm
         */
        Arm(SkinningControl skin, String side) {
            socket = skin.getAttachmentsNode("grip" + side);
            grip = skin.getArmature().getJoint("grip" + side);
            var hand = parent(grip, "hand" + side);
            lower = parent(hand, "forearm" + side);
            upper = parent(lower, "arm" + side);
            parent(upper, "chest");
        }

        /**
         * Validate one link of the imported arm.
         * @param child known joint
         * @param name required parent
         * @return the parent joint
         * @throws IllegalArgumentException when the chain is incomplete
         */
        private static Joint parent(Joint child, String name) {
            var parent = child.getParent();
            if (parent == null || !name.equals(parent.getName())) {
                throw new IllegalArgumentException("Ungültiger Arm: " + name);
            }
            return parent;
        }

        /**
         * Release the previous prop and its pose before attaching a replacement.
         * @param next prop, or null to leave the hand empty
         */
        void replace(Spatial next) {
            restore();
            if (item != null) item.removeFromParent();
            item = next;
            if (item != null) socket.attachChild(item);
        }

        /** Remove the last correction, including when the animation has been paused. */
        void restore() {
            if (sampledUpper == null) return;
            upper.setLocalRotation(sampledUpper);
            lower.setLocalRotation(sampledLower);
            sampledUpper = null;
            sampledLower = null;
        }

        /**
         * Locate the shoulder in the model.
         * @return joint position, read only
         */
        Vector3f shoulder() {
            return upper.getModelTransform().getTranslation();
        }

        /**
         * Measure the current animated reach.
         * @return shoulder-to-grip vector in model axes
         */
        Vector3f reach() {
            return grip.getModelTransform().getTranslation().subtract(shoulder());
        }

        /**
         * Keep the grip anchored while compensating for the palm's current rotation.
         * @param rotation desired orientation in model space
         */
        void orient(Quaternion rotation) {
            item.setLocalRotation(grip.getModelTransform().getRotation().inverse().mult(rotation));
        }

        /**
         * Use the cosine rule to place the elbow on the intersection of two spheres.
         * Rotate both segments in model space, then express each in its parent's axes.
         * Neither the hand offset nor any segment length is overwritten.
         * @param target desired palm position inside the arm's reach
         * @param pole preferred elbow direction, down and away from the torso
         */
        void bend(Vector3f target, Vector3f pole) {
            sampledUpper = upper.getLocalRotation().clone();
            sampledLower = lower.getLocalRotation().clone();
            var arm = lower.getModelTransform().getTranslation().subtract(shoulder());
            var forearm = reach().subtractLocal(arm);
            var toHand = target.subtract(shoulder());
            float distance = toHand.length();
            var line = toHand.divide(distance);
            float along = (distance * distance + arm.lengthSquared() - forearm.lengthSquared()) / (2 * distance);
            float height = FastMath.sqrt(Math.max(0, arm.lengthSquared() - along * along));
            var outward = pole.subtract(line.mult(line.dot(pole))).normalizeLocal();
            var elbow = line.mult(along).addLocal(outward.mult(height));
            var shoulderTurn = turn(arm, elbow).mult(upper.getModelTransform().getRotation());
            var elbowTurn = turn(forearm, toHand.subtract(elbow)).mult(lower.getModelTransform().getRotation());
            upper.setLocalRotation(upper.getParent().getModelTransform().getRotation().inverse().mult(shoulderTurn));
            lower.setLocalRotation(shoulderTurn.inverse().mult(elbowTurn));
            upper.update();
        }

        /**
         * Rotate along the shorter arc between two non-opposite segment directions.
         * @param from animated segment
         * @param to corrected segment
         * @return unit rotation
         */
        private static Quaternion turn(Vector3f from, Vector3f to) {
            var axis = from.cross(to);
            float w = from.length() * to.length() + from.dot(to);
            return new Quaternion(axis.x, axis.y, axis.z, w).normalizeLocal();
        }
    }
}
