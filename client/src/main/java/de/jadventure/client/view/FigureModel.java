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
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Original procedural catalogue for cosmetic previews and personally released appearances. */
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
        return person(assets, race, body, vocation, false);
    }

    /**
     * Draw a released actor at its exact confirmed position.
     * @param assets packaged jME unshaded material loader
     * @param actor authorized appearance
     * @return geometry hierarchy with visible category, phase and equipment
     */
    public static Node observed(AssetManager assets, VisibleActor actor) {
        Node model;
        if ("outline".equals(actor.getForm())) {
            model = new Node("outline");
            ball(assets, model, "silhouette", 0, .28f, 0, .19f, .28f, .15f, ColorRGBA.Gray);
        } else if (actor.hasAnimal()) {
            model = animal(assets, actor.getAnimal());
            if ("FIRE".equals(actor.getAnimation()) && "dragon".equals(actor.getAnimal())) {
                ball(assets, model, "fire", 0, .30f, .36f, .048f, .054f, .13f, ColorRGBA.Orange);
            }
        } else {
            boolean identified = actor.getReference() > 0;
            model = person(assets, actor.getRace(), actor.getBody(), identified ? actor.getVocation() : "",
                    "npc".equals(actor.getForm()));
            if (identified) {
                dress(assets, model, actor);
            }
        }
        float elevation = "FLYING".equals(actor.getAnimation()) ? .65f : 0;
        model.setLocalTranslation((float) actor.getX(), elevation, (float) -actor.getY());
        model.rotate(0, (float) actor.getHeading(), 0);
        if ("DEFEATED".equals(actor.getAnimation())) {
            model.rotate(0, 0, FastMath.HALF_PI);
        }
        return model;
    }

    /**
     * Make a visible loose piece using its released public kind.
     * @param assets material loader
     * @param type visible kind
     * @return rotatable piece model
     */
    public static Node piece(AssetManager assets, String type) {
        return floor(EquipmentModel.create(assets, type, "", 0, false));
    }

    /**
     * Draw a loose piece using its current optional released family and grade.
     * @param assets material loader
     * @param item exact released ground projection
     * @return detached geometry independent of the ground target's identifying handle
     */
    public static Node piece(AssetManager assets, VisibleItem item) {
        return floor(EquipmentModel.create(assets, item.getType(), item.getModelForm(), item.getGroundGrade(), false));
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
     * Advance a periodic visual pose on a model derived from a confirmed actor phase.
     * @param model corresponding observed world model
     * @param phase confirmed server phase
     * @param time local scene time
     * @param gesture local presentation-only gesture progress, or zero
     */
    public static void animate(Node model, String phase, float time, float gesture) {
        float speed = switch (phase) {
            case "PATROL", "WALK", "RETURNING" -> 5f;
            case "RUN", "CHASING" -> 9f;
            default -> 0;
        };
        float stride = speed == 0 ? 0 : FastMath.sin(time * speed) * .28f;
        turn(model, "left-leg", stride, 0, 0);
        turn(model, "right-leg", -stride, 0, 0);
        float rightSwing = gesture > 0 ? -FastMath.sin(gesture * FastMath.PI) * 1.15f : stride;
        if (model.getChild(PAIRED_ITEM) instanceof Node paired) {
            posePair(model, paired, stride, rightSwing);
        } else {
            turn(model, "left-arm", -stride, 0, 0);
            turn(model, "right-arm", rightSwing, 0, 0);
        }
        float wings = "FLYING".equals(phase) ? FastMath.sin(time * 8) * .5f : 0;
        turn(model, "left-wing", 0, 0, wings);
        turn(model, "right-wing", 0, 0, -wings);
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
     * @param stride local locomotion swing
     * @param rightSwing local gesture or locomotion swing
     */
    private static void posePair(Node model, Node piece, float stride, float rightSwing) {
        turn(model, "left-arm", -.98f - stride * .24f, 0, .72f);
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
     * @return articulated animal figure
     */
    private static Node animal(AssetManager assets, String kind) {
        var model = new Node(kind);
        boolean dragon = "dragon".equals(kind);
        boolean hare = "hare".equals(kind);
        float size = hare ? .62f : dragon ? 1.38f : "alpha".equals(kind) ? 1.15f : 1f;
        var coat = dragon ? ORC : hare ? WOOD : new ColorRGBA(.51f, .52f, .49f, 1);
        ball(assets, model, "body", 0, .24f, 0, .12f, .13f, .23f, coat);
        ball(assets, model, "head", 0, .31f, .21f, .082f, .083f, .103f, coat);
        ball(assets, model, "tail", 0, .25f, -.25f, .043f, .045f, hare ? .045f : .14f, coat);
        for (int side : new int[]{-1, 1}) {
            float x = side * .075f;
            ball(assets, model, "ear", x * .73f, .419f, .17f, .021f, hare ? .105f : .043f, .018f, coat);
            String label = side < 0 ? "left" : "right";
            var legs = joint(model, label + "-leg", x, .18f, 0);
            block(assets, legs, "front-paw", 0, -.09f, .132f, .032f, .084f, .035f, coat);
            block(assets, legs, "rear-paw", 0, -.09f, -.13f, .041f, .088f, .041f, coat);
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
