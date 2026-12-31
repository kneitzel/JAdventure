package de.jadventure.client.view;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.shape.Box;
import com.jme3.scene.shape.Sphere;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Create and pose figures and loose item appearances for the desktop.
 *
 * <p>Use {@link #preview(AssetManager, String, String, String)} for a local roster
 * preview, or let {@link PersonalViewScene} build observed actors from the
 * released view. Model choice, equipment attachment and fallback geometry are
 * cosmetic. The server determines identity, phases and equipped or held state.
 * Rendering data must remain on the scene's render thread. The actor timeline
 * is owned by {@link PersonalViewScene}. {@link OriginalModels} handles clip
 * sampling for bundled assets.</p>
 */
public final class FigureModel {
    /** Deep green shown for the orc race. */
    private static final ColorRGBA ORC = new ColorRGBA(.42f, .61f, .39f, 1);
    /** Warm skin tone shown for the human race. */
    private static final ColorRGBA HUMAN = new ColorRGBA(.77f, .56f, .43f, 1);
    /** Cloth used in the account preview and known player models. */
    private static final ColorRGBA CLOTH = new ColorRGBA(.22f, .42f, .54f, 1);
    /** Dark leather boots and grips. */
    private static final ColorRGBA LEATHER = new ColorRGBA(.20f, .16f, .14f, 1);
    /** Brown identifying cloth on humanoid NPCs and fur on hares. */
    private static final ColorRGBA WOOD = new ColorRGBA(.57f, .36f, .22f, 1);
    /** Prefix for each occupied rendering attachment point. */
    private static final String EQUIPMENT = "equipment-";
    /** Name of the single piece that shares both hands in the same model. */
    private static final String PAIRED_ITEM = "equipment-MAIN-OFF";
    /** Geometry marks the contact on the supporting hand. */
    private static final String SUPPORT_GRIP = "support-grip";
    /** Local y coordinate of each palm relative to its shoulder joint. */
    private static final float PALM = -.161f;

    /** No state is needed to draw a model. */
    private FigureModel() { }

    /**
     * Make a three-dimensional roster preview for a selected catalogue combination.
     * @param assets packaged jME unshaded material loader
     * @param race public race key
     * @param body public body form
     * @return movable preview hierarchy
     */
    public static Node preview(AssetManager assets, String race, String body) {
        return preview(assets, race, body, "");
    }

    /**
     * Make a three-dimensional roster preview including a confirmed permanent class.
     * @param assets packaged jME unshaded material loader
     * @param race public race key
     * @param body public body form
     * @param vocation released class key, empty for an unclassed figure
     * @return articulated preview hierarchy
     */
    public static Node preview(AssetManager assets, String race, String body, String vocation) {
        var original = OriginalModels.human(assets, race, body, vocation, true, java.util.List.of(), true);
        return original == null ? person(assets, race, body, vocation, false) : original;
    }

    /**
     * Draw a released actor at its exact confirmed position.
     * @param assets packaged jME unshaded material loader
     * @param actor authorized appearance
     * @return geometry hierarchy with visible category, phase and equipment
     */
    public static Node observed(AssetManager assets, VisibleActor actor) {
        Node model = appearance(assets, actor);
        place(model, actor);
        animate(model, actor, actor.getElapsed(), actor.getGesture().getElapsed(), 0);
        return model;
    }

    /**
     * Build only the released mesh and its joints so it can be replaced inside an existing actor node.
     * @param assets packaged jME unshaded material loader
     * @param actor authorized appearance
     * @return detached articulated geometry
     */
    static Node appearance(AssetManager assets, VisibleActor actor) {
        Node model;
        if ("outline".equals(actor.getForm())) {
            model = new Node("outline");
            ball(assets, model, "silhouette", 0, .28f, 0, .19f, .28f, .15f, ColorRGBA.Gray);
        } else if (actor.hasAnimal() || actor.hasCorpseAnimal()) {
            String species = actor.hasCorpseAnimal() ? actor.getCorpseAnimal() : actor.getAnimal();
            model = OriginalModels.animal(assets, species, actor.getReference() > 0);
            if (model == null) {
                model = animal(assets, species, actor.getReference() > 0);
            }
        } else {
            boolean identified = actor.getReference() > 0;
            model = OriginalModels.human(assets, actor.getRace(), actor.getBody(), identified ? actor.getVocation() : "",
                    identified, actor.getVisualEquipmentList(), false);
            if (model != null) {
                return model;
            }
            model = person(assets, actor.getRace(), actor.getBody(), identified ? actor.getVocation() : "",
                    "npc".equals(actor.getForm()));
            if (identified) {
                dress(assets, model, actor);
            }
        }
        return model;
    }

    /**
     * Check whether an update actually requires replacing the articulated geometry.
     * @param prior appearance currently drawn
     * @param next latest authorized appearance for the same key
     * @return whether the same body, class and equipment can be reused
     */
    static boolean sameAppearance(VisibleActor prior, VisibleActor next) {
        return (prior.getReference() > 0) == (next.getReference() > 0)
                && prior.getForm().equals(next.getForm()) && prior.hasAnimal() == next.hasAnimal()
                && prior.getAnimal().equals(next.getAnimal()) && prior.getCorpseAnimal().equals(next.getCorpseAnimal()) && prior.getRace().equals(next.getRace())
                && prior.getBody().equals(next.getBody()) && prior.getVocation().equals(next.getVocation())
                && prior.getEquipmentList().equals(next.getEquipmentList())
                && prior.getVisualEquipmentList().equals(next.getVisualEquipmentList());
    }

    /**
     * Apply the exact confirmed cell and heading. The body animates in its own local frame.
     * @param model holder for the geometric representation
     * @param actor latest authorized position and orientation
     */
    static void place(Node model, VisibleActor actor) {
        model.setLocalTranslation((float) actor.getX(), 0, (float) -actor.getY());
        model.setLocalRotation(new Quaternion().fromAngles(0, (float) actor.getHeading(), 0));
        if ("DEFEATED".equals(actor.getAnimation())) {
            model.rotate(0, 0, FastMath.HALF_PI);
        }
    }

    /**
     * Make a visible loose piece using its released public kind.
     * @param assets material loader
     * @param type visible kind
     * @return rotatable piece model
     */
    public static Node piece(AssetManager assets, String type) {
        var original = OriginalModels.ground(assets, type, "", 0);
        return original == null ? floor(EquipmentModel.create(assets, type, "", 0, false)) : original;
    }

    /**
     * Draw a loose piece using its current optional released family and grade.
     * @param assets material loader
     * @param item exact released ground projection
     * @return detached geometry independent of the ground target's identifying handle
     */
    public static Node piece(AssetManager assets, VisibleItem item) {
        var original = OriginalModels.ground(assets, item.getType(), item.getModelForm(), item.getGroundGrade());
        return original == null
                ? floor(EquipmentModel.create(assets, item.getType(), item.getModelForm(), item.getGroundGrade(), false)) : original;
    }

    /**
     * Fit a detached item model to its presentation on the ground.
     * @param item procedural original or fallback shape
     * @return model placed flat and scaled to the ground fixture
     */
    private static Node floor(Node item) {
        item.rotate(FastMath.HALF_PI, 0, .35f);
        item.setLocalScale(.6f);
        return item;
    }

    /**
     * Turn the isolated preview on its vertical axis and update spatial transform propagation.
     * @param preview portrait root or display stand
     * @param angle absolute angle in radians
     */
    public static void spinPreview(Node preview, float angle) {
        preview.setLocalRotation(new Quaternion().fromAngles(0, angle, 0));
    }

    /**
     * Light an isolated figure preview containing original glTF materials.
     * @param stage preview scene root
     */
    public static void illuminate(Node stage) {
        OriginalModels.illuminate(stage);
    }

    /**
     * Advance a periodic visual pose on a model derived from a confirmed actor phase.
     * @param model corresponding observed world model
     * @param phase confirmed server phase
     * @param time local scene time
     * @param gesture local presentation-only gesture progress, or zero
     */
    public static void animate(Node model, String phase, float time, float gesture) {
        animate(model, VisibleActor.newBuilder().setAnimation(phase).build(), time, 0, gesture);
    }

    /**
     * Play lower-body motion and any confirmed upper-body release at their own phase ages.
     * @param model corresponding observed appearance
     * @param actor authorized movement, pose and overlay
     * @param elapsed age of the confirmed motion in seconds
     * @param combatAge age of the confirmed combat overlay in seconds
     * @param preview local presentation-only gesture progress, or zero
     */
    static void animate(Node model, VisibleActor actor, double elapsed, double combatAge, float preview) {
        if (OriginalModels.pose(model, actor, elapsed, combatAge, preview)) {
            return;
        }
        if (actor.hasCorpseAnimal()) {
            model.setLocalRotation(new Quaternion().fromAngles(0, 0, FastMath.HALF_PI));
            return;
        }
        String phase = actor.getAnimation();
        float speed = switch (phase) {
            case "PATROL", "WALK", "RETURNING" -> 5f;
            case "RUN", "CHASING" -> 9f;
            default -> 0;
        };
        float stride = speed == 0 ? 0 : (float) Math.sin(elapsed * speed) * (speed == 5f ? .28f : .45f);
        turn(model, "left-leg", stride, 0, 0);
        turn(model, "right-leg", -stride, 0, 0);
        if ("dragon".equals(model.getName())) {
            poseDragon(model, phase, elapsed, actor.getAnimationDuration(), actor.getAnimationStartStep(), stride);
            return;
        }
        var action = actor.getGesture();
        float pulse = pulse(combatAge, action.getDuration());
        float leftSwing = -stride;
        float rightSwing = actor.hasGesture() || preview <= 0 ? stride : -FastMath.sin(preview * FastMath.PI) * 1.15f;
        if (action.getKind() == ActorGesture.Kind.ATTACK) {
            rightSwing = FastMath.interpolateLinear(pulse, stride, -1.35f);
        } else if (action.getKind() == ActorGesture.Kind.BLOCK) {
            leftSwing = FastMath.interpolateLinear(pulse, -stride, -1.12f);
            rightSwing = FastMath.interpolateLinear(pulse, stride, -.66f);
        }
        if (model.getChild(PAIRED_ITEM) instanceof Node paired) {
            posePair(model, paired, leftSwing, rightSwing);
        } else {
            turn(model, "left-arm", leftSwing, 0, 0);
            turn(model, "right-arm", rightSwing, 0, 0);
        }
    }

    /**
     * Blend a one-shot gesture in and out without changing the gait clip.
     * @param elapsed age of the overlay in seconds
     * @param duration confirmed total overlay duration in seconds
     * @return blend strength between zero and one
     */
    private static float pulse(double elapsed, double duration) {
        return elapsed > 0 && elapsed < duration ? (float) Math.sin(Math.PI * elapsed / duration) : 0;
    }

    /**
     * Pose the four legs, wings and head independently of the confirmed horizontal position.
     * @param model articulated dragon
     * @param phase confirmed server phase
     * @param elapsed age of the current phase in seconds
     * @param duration confirmed clip duration in seconds, with a legacy one-shot default
     * @param startStep confirmed 50 ms area step when the phase started
     * @param stride current alternating front leg rotation
     */
    private static void poseDragon(Node model, String phase, double elapsed, double duration, long startStep, float stride) {
        turn(model, "left-hind-leg", -stride, 0, 0);
        turn(model, "right-hind-leg", stride, 0, 0);
        double progress = FastMath.clamp((float) (elapsed / (duration > 0 ? duration : .2)), 0, 1);
        double flying = switch (phase) {
            case "FLYING" -> 1;
            case "LANDING" -> 1 - progress * progress * (3 - 2 * progress);
            default -> 0;
        };
        // One flap spans sixteen 50 ms server steps. Keep its absolute cycle across the landing transition.
        double wingStep = Long.remainderUnsigned(startStep, 16) + elapsed * 20;
        float wing = (float) (flying * Math.sin(wingStep * Math.PI / 8) * .59);
        turn(model, "left-wing", 0, 0, wing);
        turn(model, "right-wing", 0, 0, -wing);
        var position = model.getLocalTranslation();
        model.setLocalTranslation(position.x, (float) (flying * .65), position.z);

        var muzzle = model.getChild("dragon-muzzle");
        float bite = "BITE".equals(phase) ? pulse(elapsed, duration > 0 ? duration : .2) : 0;
        boolean fire = "FIRE".equals(phase) && (duration <= 0 || elapsed < duration);
        muzzle.setLocalTranslation(0, .31f - .04f * bite, .21f + .12f * bite);
        turn((Node) muzzle, "dragon-jaw", fire ? .38f : bite * .67f, 0, 0);
        var flame = model.getChild("fire");
        flame.setCullHint(fire ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
    }

    /**
     * Apply one joint pose if the model has that presentation feature.
     * @param model model hierarchy
     * @param name named joint
     * @param x rotation about x
     * @param y rotation about y
     * @param z rotation about z
     */
    private static void turn(Node model, String name, float x, float y, float z) {
        var joint = model.getChild(name);
        if (joint != null) {
            joint.setLocalRotation(new Quaternion().fromAngles(x, y, z));
        }
    }

    /**
     * Make original layered 3D geometry with body proportions, face and visible equipment.
     * @param assets material loader
     * @param race released race
     * @param form released body form
     * @param vocation permanently confirmed class key
     * @param npc resident rather than playable skin
     * @return complete articulated model
     */
    private static Node person(AssetManager assets, String race, String form, String vocation, boolean npc) {
        var model = new Node("humanoid");
        boolean orc = "orc".equals(race);
        boolean female = "female".equals(form);
        float width = orc ? .175f : .145f;
        if (female) {
            width *= .88f;
        }
        float head = orc ? .119f : .097f;
        ColorRGBA skin = orc ? ORC : HUMAN;
        ColorRGBA outfit = npc ? WOOD : CLOTH;
        block(assets, model, "torso", 0, .40f, 0, width, .15f, .095f, outfit);
        block(assets, model, "belt", 0, .30f, .004f, width, .027f, .101f, LEATHER);
        ball(assets, model, "head", 0, .66f, .01f, head, .115f, .095f, skin);
        block(assets, model, "hair", 0, .73f, -.024f, head * .87f, .035f, .07f, LEATHER);
        if (female) {
            var braid = ball(assets, model, "braid", 0, .556f, -.095f, .029f, .13f, .031f, LEATHER);
            braid.rotate(.18f, 0, -.18f);
        }
        for (int side : new int[]{-1, 1}) {
            float eye = side * head * .40f;
            block(assets, model, "eye", eye, .674f, .099f, .012f, .012f, .007f, LEATHER);
            if (orc) {
                block(assets, model, "tusk", eye, .600f, .097f, .010f, .028f, .012f, ColorRGBA.White);
            }
            String label = side < 0 ? "left" : "right";
            Node arm = joint(model, label + "-arm", side * (width + .042f), .49f, 0);
            block(assets, arm, "sleeve", 0, -.065f, 0, .043f, .087f, .043f, outfit);
            ball(assets, arm, "hand", 0, PALM, 0, .039f, .045f, .039f, skin);
            Node leg = joint(model, label + "-leg", side * width * .50f, .267f, 0);
            block(assets, leg, "boot", 0, -.135f, .014f, .056f, .131f, .063f, LEATHER);
        }
        markClass(assets, model, vocation, width);
        return model;
    }

    /**
     * Add permanent class geometry above the ordinary cloth and removable equipment.
     * @param assets packaged material definitions
     * @param model articulated humanoid
     * @param vocation released class key or empty
     * @param width body half-width for the selected form
     */
    private static void markClass(AssetManager assets, Node model, String vocation, float width) {
        switch (vocation.toUpperCase(Locale.ROOT)) {
            case "WARRIOR" -> {
                var plate = new ColorRGBA(.51f, .58f, .65f, 1);
                for (int side : new int[]{-1, 1}) {
                    var shoulder = (Node) model.getChild(side < 0 ? "left-arm" : "right-arm");
                    block(assets, shoulder, "warrior-shoulder", side * .012f, .015f, .01f, .063f, .035f, .062f, plate)
                            .rotate(0, 0, side * -.16f);
                }
            }
            case "MAGE" -> {
                var fleece = new ColorRGBA(.61f, .38f, .75f, 1);
                for (int side : new int[]{-1, 1}) {
                    block(assets, model, "mage-collar", side * .065f, .552f, .105f, .024f, .050f, .022f, fleece)
                            .rotate(0, 0, side * -.37f);
                }
            }
            case "PRIEST" -> {
                var linen = new ColorRGBA(.89f, .83f, .66f, 1);
                for (int side : new int[]{-1, 1}) {
                    block(assets, model, "priest-stole", side * .063f, .430f, .148f, .020f, .096f, .010f, linen)
                            .rotate(0, 0, side * .10f);
                }
            }
            case "ROGUE" -> {
                var suede = new ColorRGBA(.67f, .33f, .19f, 1);
                block(assets, model, "rogue-sash", -.008f, .444f, .145f, width * .80f, .029f, .013f, suede)
                        .rotate(0, 0, -.65f);
            }
            case "PALADIN" -> {
                var brass = new ColorRGBA(.94f, .74f, .29f, 1);
                ball(assets, model, "paladin-sun", 0, .447f, .149f, .033f, .035f, .010f, brass);
                for (int i = 0; i < 6; i++) {
                    float angle = i * FastMath.TWO_PI / 6;
                    block(assets, model, "paladin-ray", FastMath.sin(angle) * .047f, .447f + FastMath.cos(angle) * .047f,
                            .149f, .007f, .016f, .007f, brass).rotate(0, 0, -angle);
                }
            }
            default -> { }
        }
    }

    /**
     * Attach one geometry per released piece except the two boots of a single feet entry.
     * The old category list remains usable on frames without the exact slot projection.
     * @param assets packaged material definitions
     * @param model articulated humanoid to outfit
     * @param actor currently identified actor
     */
    private static void dress(AssetManager assets, Node model, VisibleActor actor) {
        if (actor.getVisualEquipmentCount() == 0) {
            for (String kind : actor.getEquipmentList()) {
                var slots = switch (kind) {
                    case "SHIELD", "OFF_HAND_BLADE" -> Set.of("OFF");
                    case "TWO_HANDED" -> Set.of("MAIN", "OFF");
                    default -> Set.of("MAIN");
                };
                attach(assets, model, kind, "", 0, "", slots);
            }
            return;
        }
        var occupied = new HashSet<String>();
        for (var item : actor.getVisualEquipmentList()) {
            var slots = new HashSet<>(item.getSlotsList());
            if (slots.size() == item.getSlotsCount() && slots.stream().noneMatch(occupied::contains)
                    && attach(assets, model, item.getKind(), item.getModelForm(), item.getGrade(),
                    actor.getOwn() ? item.getId() : "", slots)) {
                occupied.addAll(slots);
            }
        }
    }

    /**
     * Choose the actual body attachment without assigning any local ownership or gameplay state.
     * @param assets packaged material definitions
     * @param model articulated humanoid
     * @param kind confirmed base kind
     * @param form optional approved cosmetic form
     * @param grade confirmed grade or zero
     * @param id authorized owner-only piece UUID or empty
     * @param slots confirmed body attachment positions
     * @return whether the reported slots accepted the model
     */
    private static boolean attach(AssetManager assets, Node model, String kind, String form, int grade, String id,
                                  Set<String> slots) {
        if (slots.equals(Set.of("MAIN", "OFF")) && "TWO_HANDED".equals(kind)) {
            var piece = EquipmentModel.create(assets, kind, form, grade, true);
            piece.setName(PAIRED_ITEM);
            ownerId(piece, id);
            if (piece.getChild(EquipmentModel.BOW_STRING) == null) {
                var support = new ColorRGBA(.31f, .24f, .18f, 1);
                block(assets, piece, SUPPORT_GRIP, 0, .18f, 0, .024f, .026f, .024f, support);
            }
            model.attachChild(piece);
            posePair(model, piece, 0, 0);
            return true;
        }
        if (slots.size() != 1) {
            return false;
        }
        String slot = slots.iterator().next();
        switch (slot) {
            case "MAIN", "OFF" -> place(assets, (Node) model.getChild("MAIN".equals(slot) ? "right-arm" : "left-arm"),
                    slot, kind, form, grade, id, PALM, .030f);
            case "FEET" -> {
                place(assets, (Node) model.getChild("left-leg"), slot, kind, form, grade, "", -.195f, .017f);
                place(assets, (Node) model.getChild("right-leg"), slot, kind, form, grade, id, -.195f, .017f);
            }
            case "CHEST" -> place(assets, model, slot, kind, form, grade, id, .405f, .108f);
            case "BACK" -> place(assets, model, slot, kind, form, grade, id, .485f, -.115f);
            default -> {
                return false;
            }
        }
        return true;
    }

    /**
     * Attach the item to one local body joint using its unchanged released identity.
     * @param assets packaged material definitions
     * @param joint actual attachment frame
     * @param slot released position name
     * @param kind confirmed base kind
     * @param form optional approved cosmetic form
     * @param grade confirmed grade or zero
     * @param id owner-only piece UUID or empty
     * @param y vertical offset in the attachment frame
     * @param z depth offset in the attachment frame
     */
    private static void place(AssetManager assets, Node joint, String slot, String kind, String form, int grade,
                              String id, float y, float z) {
        var gear = EquipmentModel.create(assets, kind, form, grade, true);
        gear.setName(EQUIPMENT + slot);
        ownerId(gear, id);
        joint.attachChild(gear);
        gear.setLocalTranslation(0, y, z);
    }

    /**
     * Associate owner geometry with the authorized piece already used by the inventory.
     * @param gear renderer-owned appearance node
     * @param id released private UUID or empty for a visual-only observation
     */
    private static void ownerId(Node gear, String id) {
        if (!id.isEmpty()) {
            gear.setUserData("piece-id", id);
        }
    }

    /**
     * Keep the shared item grip and its second contact on both animated palms.
     * @param model articulated humanoid
     * @param piece one observed item occupying both hands
     * @param leftSwing local locomotion or confirmed block swing of the support arm
     * @param rightSwing local gesture or locomotion swing
     */
    private static void posePair(Node model, Node piece, float leftSwing, float rightSwing) {
        turn(model, "left-arm", -.98f + leftSwing * .24f, 0, .72f);
        turn(model, "right-arm", -.62f + rightSwing * .28f, 0, -.72f);
        Vector3f main = palm(model.getChild("right-arm"));
        Vector3f off = palm(model.getChild("left-arm"));
        Vector3f line = off.subtract(main);
        float distance = line.length();
        var direction = line.divideLocal(distance);
        piece.setLocalTranslation(main);
        if (piece.getChild(EquipmentModel.BOW_STRING) instanceof Node string) {
            Vector3f axisX = direction.negate();
            Vector3f axisY = Vector3f.UNIT_Z.cross(axisX).normalizeLocal();
            piece.setLocalRotation(new Quaternion().fromAxes(axisX, axisY, axisX.cross(axisY)));
            EquipmentModel.drawBowString(string, distance);
        } else {
            Vector3f axisX = direction.cross(Vector3f.UNIT_Z).normalizeLocal();
            piece.setLocalRotation(new Quaternion().fromAxes(axisX, direction, axisX.cross(direction)));
            piece.getChild(SUPPORT_GRIP).setLocalTranslation(0, distance, 0);
        }
    }

    /**
     * Get one posed hand's position in figure coordinates.
     * @param arm current shoulder joint
     * @return palm point in the containing humanoid frame
     */
    private static Vector3f palm(Spatial arm) {
        return arm.getLocalRotation().mult(new Vector3f(0, PALM, 0)).addLocal(arm.getLocalTranslation());
    }

    /**
     * Make a quadruped or a winged model with the public habitat appearance.
     * @param assets material loader
     * @param kind public animal kind
     * @param detailed whether the species appearance is also personally identified
     * @return articulated animal figure
     */
    private static Node animal(AssetManager assets, String kind, boolean detailed) {
        var model = new Node(kind);
        boolean dragon = "dragon".equals(kind);
        boolean hare = "hare".equals(kind);
        float size = hare ? .62f : dragon ? 1.38f : "alpha".equals(kind) ? 1.15f : 1f;
        var coat = dragon ? ORC : hare ? WOOD : new ColorRGBA(.51f, .52f, .49f, 1);
        ball(assets, model, "body", 0, .24f, 0, .12f, .13f, .23f, coat);
        if (dragon) {
            var muzzle = joint(model, "dragon-muzzle", 0, .31f, .21f);
            ball(assets, muzzle, "head", 0, 0, 0, .082f, .083f, .103f, coat);
            var jaw = joint(muzzle, "dragon-jaw", 0, -.033f, .044f);
            block(assets, jaw, "jaw", 0, -.011f, .039f, .061f, .019f, .065f, coat);
            if (detailed) {
                ball(assets, muzzle, "dragon-crest", 0, .074f, -.024f, .022f, .038f, .042f, LEATHER);
            }
            var flame = ball(assets, muzzle, "fire", 0, -.036f, .20f, .048f, .054f, .13f, ColorRGBA.Orange);
            flame.setCullHint(Spatial.CullHint.Always);
        } else {
            ball(assets, model, "head", 0, .31f, .21f, .082f, .083f, .103f, coat);
        }
        ball(assets, model, "tail", 0, .25f, -.25f, .043f, .045f, hare ? .045f : .14f, coat);
        for (int side : new int[]{-1, 1}) {
            float x = side * .075f;
            ball(assets, model, "ear", x * .73f, .419f, .17f, .021f, hare ? .105f : .043f, .018f, coat);
            String label = side < 0 ? "left" : "right";
            var legs = joint(model, label + "-leg", x, .18f, 0);
            block(assets, legs, "front-paw", 0, -.09f, .132f, .032f, .084f, .035f, coat);
            var rear = dragon ? joint(model, label + "-hind-leg", x, .18f, 0) : legs;
            block(assets, rear, "rear-paw", 0, -.09f, -.13f, .041f, .088f, .041f, coat);
            if (dragon) {
                Node wing = joint(model, label + "-wing", side * .09f, .30f, -.015f);
                var membrane = ball(assets, wing, "wing", side * .17f, 0, 0, .22f, .020f, .127f, CLOTH);
                membrane.rotate(0, side * .43f, 0);
            }
        }
        model.setLocalScale(size);
        return model;
    }

    /**
     * Add an articulated local frame.
     * @param parent containing model
     * @param name stable joint name
     * @param x east offset
     * @param y vertical offset
     * @param z depth offset
     * @return new joint
     */
    private static Node joint(Node parent, String name, float x, float y, float z) {
        var node = new Node(name);
        node.setLocalTranslation(x, y, z);
        parent.attachChild(node);
        return node;
    }

    /**
     * Attach a low-poly ellipsoid.
     * @param assets material loader
     * @param parent containing geometry root
     * @param name visible part
     * @param x east offset
     * @param y vertical offset
     * @param z depth offset
     * @param w half width
     * @param h half height
     * @param d half depth
     * @param paint opaque unshaded color
     * @return new figure part
     */
    static Geometry ball(AssetManager assets, Node parent, String name, float x, float y, float z,
                                 float w, float h, float d, ColorRGBA paint) {
        var part = new Geometry(name, new Sphere(8, 10, 1));
        part.setLocalScale(w, h, d);
        return part(assets, parent, part, x, y, z, paint);
    }

    /**
     * Attach a rectangular part.
     * @param assets material loader
     * @param parent containing geometry root
     * @param name visible part
     * @param x east offset
     * @param y vertical offset
     * @param z depth offset
     * @param w half width
     * @param h half height
     * @param d half depth
     * @param paint opaque unshaded color
     * @return geometry attached at the requested offset
     */
    static Geometry block(AssetManager assets, Node parent, String name, float x, float y, float z,
                          float w, float h, float d, ColorRGBA paint) {
        return part(assets, parent, new Geometry(name, new Box(w, h, d)), x, y, z, paint);
    }

    /**
     * Position and paint one geometry.
     * @param assets material loader
     * @param parent containing geometry root
     * @param geometry selected mesh
     * @param x east offset
     * @param y vertical offset
     * @param z depth offset
     * @param paint opaque unshaded color
     * @return the attached geometry
     */
    private static Geometry part(AssetManager assets, Node parent, Geometry geometry, float x, float y, float z,
                                 ColorRGBA paint) {
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", paint.clone());
        geometry.setMaterial(material);
        geometry.setLocalTranslation(x, y, z);
        parent.attachChild(geometry);
        return geometry;
    }
}
