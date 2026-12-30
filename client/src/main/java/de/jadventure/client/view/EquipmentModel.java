package de.jadventure.client.view;

import com.jme3.asset.AssetLoadException;
import com.jme3.asset.AssetManager;
import com.jme3.asset.AssetNotFoundException;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;

import static de.jadventure.client.view.FigureModel.ball;
import static de.jadventure.client.view.FigureModel.block;

/**
 * Build fallback cosmetic equipment meshes from released appearance data.
 *
 * <p>The selection uses kind, form, material grade and the context in which the
 * appearance is shown. It supplies named subgeometry for rendering and pose
 * controls. Use {@link FigureModel} for actor or ground appearances, which selects
 * the bundled original models when available and owns the fallback route.</p>
 */
final class EquipmentModel {
    /** Wrapper for the two visible string spans of a short bow. */
    static final String BOW_STRING = "bow-string";
    /** Depth of the unpulled bowstring behind the handle in model coordinates. */
    private static final float BOW_STRING_REST = .109f;
    /** Height of each string tie above or below the handle. */
    private static final float BOW_TIE_HEIGHT = .213f;
    /** Warm timber for grips, frames and shaft cores. */
    private static final ColorRGBA WOOD = new ColorRGBA(.57f, .36f, .22f, 1);
    /** Iron and steel on the ordinary weapon surfaces. */
    private static final ColorRGBA STEEL = new ColorRGBA(.70f, .75f, .77f, 1);
    /** Dark leather used for grips and straps. */
    private static final ColorRGBA LEATHER = new ColorRGBA(.24f, .15f, .10f, 1);
    /** Brass on ornamental fittings. */
    private static final ColorRGBA BRASS = new ColorRGBA(.85f, .64f, .26f, 1);
    /** Deep blue fabric for the original robe. */
    private static final ColorRGBA ROBE = new ColorRGBA(.26f, .31f, .54f, 1);
    /** Green wool for the original travel cloak. */
    private static final ColorRGBA CLOAK = new ColorRGBA(.28f, .46f, .36f, 1);
    /** Canvas on the generic, unidentified item bundle. */
    private static final ColorRGBA CANVAS = new ColorRGBA(.57f, .43f, .28f, 1);

    /** Catalogue contains no mutable item state. */
    private EquipmentModel() { }

    /**
     * Build the base shape and optional authorized decor at the same origin.
     * @param assets packaged jME material definitions
     * @param kind confirmed item category used as the safe base
     * @param form approved cosmetic shape or empty when absent
     * @param grade confirmed grade in the range one through six, or zero when absent
     * @param worn whether the garment is already aligned to its attachment point
     * @return detached procedural model, using its intact base if optional materials fail to load
     */
    static Node create(AssetManager assets, String kind, String form, int grade, boolean worn) {
        Shape shape = Shape.from(kind, form);
        var root = new Node("piece");
        switch (shape) {
            case SHIELD -> {
                ball(assets, root, "shield", 0, 0, .032f, .101f, .143f, .028f, WOOD);
                ball(assets, root, "boss", 0, 0, .06f, .034f, .040f, .014f, STEEL);
            }
            case SWORD -> blade(assets, root, .124f, .028f, "blade");
            case TWO_HANDED -> blade(assets, root, .184f, .031f, "blade");
            case DAGGER -> blade(assets, root, .058f, .021f, "dagger-blade");
            case MACE -> {
                shaft(assets, root, "mace-shaft", .155f, .019f);
                ball(assets, root, "mace-head", 0, .282f, 0, .060f, .056f, .061f, STEEL);
                for (int side : new int[]{-1, 1}) {
                    block(assets, root, "mace-ridge", side * .046f, .283f, 0, .014f, .043f, .041f, BRASS);
                }
            }
            case SHORTBOW -> bow(assets, root);
            case STAFF -> {
                shaft(assets, root, "staff-shaft", .260f, .017f);
                block(assets, root, "staff-band", 0, .411f, 0, .022f, .018f, .022f, BRASS);
                ball(assets, root, "staff-tip", 0, .456f, 0, .035f, .052f, .035f, STEEL);
            }
            case WAND -> {
                shaft(assets, root, "wand-shaft", .102f, .012f);
                block(assets, root, "wand-bead", 0, .187f, 0, .020f, .030f, .019f, BRASS)
                        .rotate(0, .65f, .16f);
            }
            case PLAIN_KEY, ORNATE_KEY -> key(assets, root, shape == Shape.ORNATE_KEY);
            case BOOTS -> {
                if (worn) {
                    boot(assets, root, 0);
                } else {
                    boot(assets, root, -.065f);
                    boot(assets, root, .065f);
                }
            }
            case CLOAK -> cloak(assets, root);
            case ROBE -> robe(assets, root);
            case BUNDLE -> {
                block(assets, root, "bundle", 0, 0, 0, .073f, .083f, .066f, CANVAS);
                block(assets, root, "bundle-strap", 0, 0, 0, .012f, .089f, .073f, LEATHER);
            }
        }
        if ((shape == Shape.DAGGER || shape == Shape.ROBE) && grade >= 1 && grade <= 6) {
            try {
                root.attachChild(detail(assets, shape, grade));
            } catch (AssetNotFoundException | AssetLoadException unavailable) {
                // The optional assembly stays detached. The complete base piece is already usable.
            }
        }
        return root;
    }

    /**
     * Make a reusable metal blade and recognizable crossguard at the palm origin.
     * @param assets packaged material definitions
     * @param root piece model
     * @param edge blade half length
     * @param width blade half width
     * @param name shape-specific visible blade label
     */
    private static void blade(AssetManager assets, Node root, float edge, float width, String name) {
        block(assets, root, "grip", 0, 0, 0, .023f, .061f, .019f, LEATHER);
        block(assets, root, "hilt", 0, .065f, 0, width + .026f, .012f, .019f, BRASS);
        block(assets, root, name, 0, .077f + edge, 0, width, edge, .013f, STEEL);
        block(assets, root, "blade-point", 0, .077f + edge * 2, 0, width * .67f, width * .67f, .013f, STEEL)
                .rotate(0, 0, .785f);
    }

    /**
     * Add the handle and core of a pole-like weapon.
     * @param assets packaged material definitions
     * @param root piece model
     * @param name geometry name
     * @param length shaft half length
     * @param width shaft half width and depth
     */
    private static void shaft(AssetManager assets, Node root, String name, float length, float width) {
        block(assets, root, name, 0, length * .78f, 0, width, length, width, WOOD);
        block(assets, root, "grip", 0, 0, 0, width * 1.24f, .060f, width * 1.24f, LEATHER);
    }

    /**
     * Build an arched short bow with a contrasting visible string.
     * @param assets packaged material definitions
     * @param root piece model aligned to its handle
     */
    private static void bow(AssetManager assets, Node root) {
        block(assets, root, "bow-grip", 0, 0, 0, .024f, .060f, .022f, LEATHER);
        var string = new Node(BOW_STRING);
        root.attachChild(string);
        for (int side : new int[]{-1, 1}) {
            String end = side < 0 ? "lower" : "upper";
            block(assets, root, "bow-limb", -.031f, side * .108f, 0, .015f, .075f, .015f, WOOD)
                    .rotate(0, 0, side * .48f);
            block(assets, root, "bow-tip", -.084f, side * .183f, 0, .013f, .045f, .013f, BRASS)
                    .rotate(0, 0, side * .68f);
            ball(assets, root, "bow-tie-" + end, -BOW_STRING_REST, side * BOW_TIE_HEIGHT, 0,
                    .011f, .011f, .011f, CANVAS);
            block(assets, string, "bow-span-" + end, 0, 0, 0, .004f, .5f, .004f, CANVAS);
        }
        drawBowString(string, BOW_STRING_REST);
    }

    /**
     * Connect both actual bow ties to the same support point using the existing string geometry.
     * @param string wrapper at the bow handle containing the two span meshes
     * @param draw palm separation, measured back from the handle along the bow's local negative x axis
     */
    static void drawBowString(Node string, float draw) {
        var pull = new Vector3f(-draw, 0, 0);
        for (int side : new int[]{-1, 1}) {
            var tie = new Vector3f(-BOW_STRING_REST, side * BOW_TIE_HEIGHT, 0);
            var span = string.getChild(side < 0 ? "bow-span-lower" : "bow-span-upper");
            Vector3f direction = pull.subtract(tie);
            span.setLocalTranslation(tie.add(pull).multLocal(.5f));
            span.setLocalRotation(new Quaternion().fromAngleNormalAxis(FastMath.atan2(-direction.x, direction.y),
                    Vector3f.UNIT_Z));
            span.setLocalScale(1, direction.length(), 1);
        }
    }

    /**
     * Build one plain iron key or a distinct brass key with an ornamental bow.
     * @param assets packaged material definitions
     * @param root piece model
     * @param ornate whether the selected form is ornamental
     */
    private static void key(AssetManager assets, Node root, boolean ornate) {
        var metal = ornate ? BRASS : STEEL;
        block(assets, root, "key-stem", 0, -.036f, 0, .016f, .092f, .011f, metal);
        block(assets, root, "key-bit", .022f, -.111f, 0, .035f, .017f, .014f, metal);
        if (ornate) {
            block(assets, root, "key-second-bit", .021f, -.080f, 0, .025f, .010f, .013f, metal);
            block(assets, root, "ornate-key-bow", 0, .102f, 0, .043f, .043f, .017f, metal).rotate(0, 0, .785f);
            ball(assets, root, "key-inlay", 0, .104f, .02f, .022f, .022f, .006f, CLOAK);
        } else {
            block(assets, root, "plain-key-bow", 0, .096f, 0, .048f, .034f, .018f, metal);
        }
    }

    /**
     * Make one outer boot with its visible sole and buckle.
     * @param assets packaged material definitions
     * @param root ground pair or one equipped foot
     * @param x off-center placement in the pair
     */
    private static void boot(AssetManager assets, Node root, float x) {
        block(assets, root, "boot-cuff", x, .046f, 0, .060f, .046f, .064f, LEATHER);
        block(assets, root, "boot-upper", x, -.015f, .030f, .063f, .046f, .092f, WOOD);
        block(assets, root, "boot-sole", x, -.059f, .033f, .065f, .013f, .100f, LEATHER);
        block(assets, root, "boot-buckle", x, .050f, .070f, .027f, .017f, .008f, BRASS);
    }

    /**
     * Model a back garment with overlapping hems and a visible contrasting seam.
     * @param assets packaged material definitions
     * @param root piece model aligned at the shoulders
     */
    private static void cloak(AssetManager assets, Node root) {
        block(assets, root, "travel-cloak", 0, -.120f, 0, .155f, .153f, .016f, CLOAK);
        block(assets, root, "cloak-yoke", 0, .046f, .008f, .167f, .038f, .019f, CLOAK);
        block(assets, root, "cloak-hem", 0, -.237f, -.009f, .146f, .025f, .015f, CANVAS);
        block(assets, root, "cloak-seam", 0, -.135f, -.020f, .010f, .103f, .006f, LEATHER);
    }

    /**
     * Make a chest robe with a front panel, overlapping lower wrap and fixed seam.
     * @param assets packaged material definitions
     * @param root piece model aligned to the chest
     */
    private static void robe(AssetManager assets, Node root) {
        block(assets, root, "robe", 0, -.024f, 0, .133f, .111f, .025f, ROBE);
        block(assets, root, "robe-skirt", 0, -.156f, -.008f, .130f, .088f, .035f, ROBE);
        block(assets, root, "robe-seam", 0, -.085f, .034f, .013f, .136f, .007f, STEEL);
    }

    /**
     * Apply original local detail pieces to the dagger grip or front of the robe.
     * @param assets packaged material definitions
     * @param shape exact supported detail family
     * @param grade confirmed nonzero grade in the range one through six
     * @return removable, independent decoration at the base model's origin
     */
    private static Node detail(AssetManager assets, Shape shape, int grade) {
        var root = new Node("quality-detail");
        ColorRGBA color = switch (grade) {
            case 1 -> ColorRGBA.Gray;
            case 2 -> ColorRGBA.White;
            case 3 -> new ColorRGBA(.34f, .75f, .39f, 1);
            case 4 -> new ColorRGBA(.33f, .55f, .93f, 1);
            case 5 -> STEEL;
            case 6 -> BRASS;
            default -> throw new IllegalArgumentException("Unreleased model grade");
        };
        for (int i = 0; i < grade; i++) {
            if (shape == Shape.DAGGER) {
                block(assets, root, "grip-wrap", 0, -.050f + i * .018f, 0, .028f, .006f, .023f, color)
                        .rotate(0, 0, (i % 2 == 0 ? 1 : -1) * .17f);
            } else {
                float x = i % 2 == 0 ? -.044f : .044f;
                block(assets, root, "robe-stitch", x, .035f - (i / 2) * .061f, .030f, .020f, .019f, .006f, color)
                        .rotate(0, 0, .785f);
            }
        }
        return root;
    }

    /** Finite catalogue, with generic shapes retained for unknown optional metadata. */
    private enum Shape {
        /** Round wooden shield. */
        SHIELD,
        /** One-handed generic blade. */
        SWORD,
        /** Generic two-handed blade. */
        TWO_HANDED,
        /** Short individual blade. */
        DAGGER,
        /** Ridged one-handed club. */
        MACE,
        /** Short arched bow. */
        SHORTBOW,
        /** Sturdy long pole with rounded tip. */
        STAFF,
        /** Thin short wand with bead. */
        WAND,
        /** Straight iron key. */
        PLAIN_KEY,
        /** Ornamental brass key. */
        ORNATE_KEY,
        /** Footwear or a ground pair. */
        BOOTS,
        /** Folded cloth back garment. */
        CLOAK,
        /** Wrapped fitted chest garment. */
        ROBE,
        /** Unspecified loose piece. */
        BUNDLE;

        /**
         * Resolve a released optional family only if it matches its known base kind.
         * @param kind confirmed equipment or ordinary loose item category
         * @param form approved detail family, empty or unknown for a fallback
         * @return allowed procedural family
         */
        private static Shape from(String kind, String form) {
            return switch (kind) {
                case "SHIELD" -> SHIELD;
                case "SWORD", "OFF_HAND_BLADE" -> switch (form) {
                    case "DAGGER" -> DAGGER;
                    case "MACE" -> MACE;
                    case "WAND" -> WAND;
                    default -> SWORD;
                };
                case "TWO_HANDED" -> switch (form) {
                    case "SHORTBOW" -> SHORTBOW;
                    case "STAFF" -> STAFF;
                    default -> TWO_HANDED;
                };
                case "MATERIAL" -> switch (form) {
                    case "PLAIN_KEY" -> PLAIN_KEY;
                    case "ORNATE_KEY" -> ORNATE_KEY;
                    case "BOOTS" -> BOOTS;
                    case "CLOAK" -> CLOAK;
                    case "ROBE" -> ROBE;
                    default -> BUNDLE;
                };
                default -> BUNDLE;
            };
        }
    }
}
