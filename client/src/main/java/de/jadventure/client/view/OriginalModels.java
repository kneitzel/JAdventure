package de.jadventure.client.view;

import com.jme3.anim.AnimComposer;
import com.jme3.anim.ArmatureMask;
import com.jme3.anim.SkinningControl;
import com.jme3.anim.tween.action.ClipAction;
import com.jme3.asset.AssetLoadException;
import com.jme3.asset.AssetManager;
import com.jme3.asset.AssetNotFoundException;
import com.jme3.light.AmbientLight;
import com.jme3.light.DirectionalLight;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Transform;
import com.jme3.math.Vector3f;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisualEquipment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Load original actor and gear exports and sample them on the personal scene timeline.
 *
 * <p>This type assembles the bundled rigs, attached cosmetic equipment and ground
 * representations. Pose selection follows the released actor phase, its elapsed
 * time and the separate combat gesture. An asset that cannot supply a supported
 * appearance can be replaced by the procedural model chosen by {@link FigureModel}.
 * Invoke these methods on the render thread for the owning scene. Scene authority
 * and the identity used to retain an animation across frames belong to
 * {@link PersonalViewState} and {@link PersonalViewScene}.</p>
 */
final class OriginalModels {
    /** Resource prefix in the standalone client archive. */
    static final String ROOT = "original/";
    /** Layer restricted to the humanoid torso, arms and head. */
    private static final String UPPER = "upper";
    /** V2 world scale for the original metre-based humanoid and dragon art. */
    private static final float FIGURE_SCALE = .43f;
    /** Original animal models whose entire clip set is mandatory. */
    private static final Set<String> ANIMALS = Set.of("hare", "rat", "wolf", "alpha");
    /** Permanent class marks present in the original exports. */
    private static final Set<String> CLASSES = Set.of("warrior", "mage", "priest", "rogue", "paladin");

    /** Utility for packaged resources. */
    private OriginalModels() { }

    /**
     * Load a packaged GLB and leave the caller's base rendering available on failure.
     * @param assets local classpath assets
     * @param path closed catalogue path below the original resource root
     * @return detached instance, or null when the GLB could not load
     */
    static Spatial load(AssetManager assets, String path) {
        try {
            return assets.loadModel(ROOT + path + ".glb");
        } catch (AssetNotFoundException | AssetLoadException unavailable) {
            return null;
        }
    }

    /**
     * Add the lights needed by the physically based original materials.
     * @param stage isolated preview or personal-scene root
     */
    static void illuminate(Node stage) {
        stage.addLight(new AmbientLight(ColorRGBA.White.mult(.8f)));
        stage.addLight(new DirectionalLight(new Vector3f(.55f, -1, -.65f).normalizeLocal(), ColorRGBA.White.mult(2.4f)));
        stage.addLight(new DirectionalLight(new Vector3f(-.73f, .34f, -.7f).normalizeLocal(), ColorRGBA.White.mult(1.2f)));
    }

    /**
     * Load one allowed body and permanent class ornament.
     * @param assets local assets
     * @param race released race
     * @param body released body
     * @param vocation released class
     * @param detailed whether to use the full export
     * @param equipment confirmed visual equipment
     * @param preview whether to set an independent preview loop
     * @return original articulated model, or null for the procedural fallback
     */
    static Node human(AssetManager assets, String race, String body, String vocation, boolean detailed,
                      List<VisualEquipment> equipment, boolean preview) {
        boolean female = "female".equalsIgnoreCase(body);
        String model = "orc".equalsIgnoreCase(race) ? (female ? "orc-female" : "orc-male")
                : female ? "human-female" : "wardrobe";
        var rig = rig(assets, "human/" + model + (detailed ? "" : "-simple"),
                List.of("idle", "walk", "run", "attack", "block"));
        if (rig == null) {
            return null;
        }
        var original = model(rig, "humanoid", FIGURE_SCALE, 0);
        var armature = rig.skin().getArmature();
        var upper = new ArmatureMask();
        upper.addFromJoint(armature, "chest");
        rig.clock().makeLayer(UPPER, upper);
        String mark = vocation.toLowerCase(Locale.ROOT);
        String look = Set.of("warrior", "paladin").contains(mark) ? "knight"
                : race.equalsIgnoreCase("orc") || "rogue".equals(mark) ? "ranger" : "base";
        var grip = new Grip(rig.spatial(), rig.clock(), rig.skin());
        Node main = null;
        Node off = null;
        boolean twoHanded = false;
        var worn = new ArrayList<String>();
        for (var piece : equipment) {
            String name = gearName(piece.getKind(), piece.getModelForm());
            if (name == null) {
                continue;
            }
            if (piece.getSlotsList().contains("MAIN") || piece.getSlotsList().contains("OFF")) {
                var held = gear(assets, name, piece.getGrade(), false);
                if (held != null) {
                    held.setUserData("piece-id", piece.getId().isEmpty() ? null : piece.getId());
                    if (piece.getSlotsList().contains("MAIN")) {
                        main = held;
                        twoHanded = piece.getSlotsList().contains("OFF");
                    } else {
                        off = held;
                    }
                }
            } else if (name.equals("chest") || name.equals("legs")) {
                worn.add(name);
            } else if (wear(assets, rig, name, piece.getGrade())) {
                worn.add(name);
            }
        }
        grip.equip(main, off, twoHanded);
        rig.spatial().depthFirstTraversal(part -> {
            if (!(part instanceof Geometry shape) || shape.getMaterial() == null) {
                return;
            }
            String name = shape.getMaterial().getName();
            if (name == null) {
                return;
            }
            boolean style = name.startsWith("base_") || name.startsWith("ranger_") || name.startsWith("knight_");
            if (style) {
                boolean covered = worn.contains("boots") && name.contains("_boots_")
                        || (worn.contains("robe") || worn.contains("chest")) && name.contains("_chest_")
                        || worn.contains("legs") && name.contains("_legs_");
                shape.setCullHint(!covered && name.startsWith(look + "_") ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
            } else if (name.startsWith("armor_") || name.startsWith("armour_")) {
                boolean visible = worn.contains("chest") && name.contains("chest")
                        || worn.contains("legs") && name.contains("legs");
                shape.setCullHint(visible ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
            }
        });
        if (CLASSES.contains(mark)) {
            var ornament = named(load(assets, "human/class-marks"), mark);
            if (ornament != null) {
                bind(rig.skin(), "chest", ornament);
            }
        }
        rig.clock().setCurrentAction("idle");
        if (!preview) {
            rig.clock().setGlobalSpeed(0);
        }
        return original;
    }

    /**
     * Attach a skinned garment with the same V1 skeleton and optional original quality relief.
     * @param assets packaged catalogue
     * @param body rig whose animation drives the garment
     * @param name item shape
     * @param grade confirmed grade
     * @return whether the garment was installed
     */
    private static boolean wear(AssetManager assets, Rig body, String name, int grade) {
        String prefix = name.replace('-', '_') + "_";
        if (!Set.of("boots", "travel-coat", "robe").contains(name)) {
            return false;
        }
        var garment = load(assets, "human/wearables");
        if (garment == null) {
            return false;
        }
        var geometry = new ArrayList<Geometry>();
        garment.depthFirstTraversal(part -> {
            if (part instanceof Geometry shape && shape.getMaterial() != null
                    && shape.getMaterial().getName() != null && shape.getMaterial().getName().startsWith(prefix)) {
                geometry.add(shape);
            }
        });
        if (body.skin().getSpatial() instanceof Node holder) {
            geometry.forEach(holder::attachChild);
        }
        if ("robe".equals(name)) {
            var detail = detail(assets, "robe_worn", grade);
            if (detail != null) {
                bind(body.skin(), "chest", detail);
            }
        }
        return !geometry.isEmpty();
    }

    /**
     * Place an object authored in the rig's bind pose on a moving joint.
     * @param skin original skinning control
     * @param joint attachment name
     * @param detail object authored in bind coordinates
     */
    private static void bind(SkinningControl skin, String joint, Spatial detail) {
        var rest = skin.getArmature().getJoint(joint).getInverseModelBindMatrix();
        detail.setLocalTransform(new Transform(rest.toTranslationVector(), rest.toRotationQuat(), rest.toScaleVector()));
        skin.getAttachmentsNode(joint).attachChild(detail);
    }

    /**
     * Build the original dragon or animal rig for a granted species.
     * @param assets packaged catalogue
     * @param species allowed public appearance
     * @param detailed whether to install the full dragon export
     * @return original animated figure or null for a fallback
     */
    static Node animal(AssetManager assets, String species, boolean detailed) {
        boolean dragon = "dragon".equals(species);
        if (!dragon && !ANIMALS.contains(species)) {
            return null;
        }
        var rig = dragon ? rig(assets, "dragon/hatchling" + (detailed ? "" : "-simple"),
                List.of("idle", "walk", "run", "fly", "land", "fire"))
                : rig(assets, "animals/" + species, List.of("idle", "walk", "run", "attack", "hit", "death", "dead"));
        if (rig == null) {
            return null;
        }
        var model = model(rig, species, dragon ? FIGURE_SCALE : .8f, dragon ? 0 : FastMath.PI);
        rig.clock().setGlobalSpeed(0);
        if (dragon) {
            model.breath = new Breath(assets, rig.skin().getAttachmentsNode("breath"));
        }
        return model;
    }

    /**
     * Load the model and discover the controls attached to its skinned node.
     * @param assets local catalogue
     * @param path validated resource basename
     * @param clips required clip names
     * @return complete model or null if a required control or clip is missing
     */
    private static Rig rig(AssetManager assets, String path, List<String> clips) {
        var art = load(assets, path);
        if (art == null) {
            return null;
        }
        var controls = new ArrayList<Rig>();
        art.depthFirstTraversal(part -> {
            var animation = part.getControl(AnimComposer.class);
            var skin = part.getControl(SkinningControl.class);
            if (animation != null && skin != null) {
                controls.add(new Rig(art, animation, skin));
            }
        });
        if (controls.size() != 1 || clips.stream().anyMatch(clip -> !controls.getFirst().clock().hasAnimClip(clip))) {
            return null;
        }
        return controls.getFirst();
    }

    /**
     * Attach a prepared rig at the world scale and preserve the wrapper's actor identity.
     * @param rig detached original model
     * @param name public presentation kind
     * @param scale model scale
     * @param heading correction for the original forward axis
     * @return independent actor geometry
     */
    private static OriginalActor model(Rig rig, String name, float scale, float heading) {
        var model = new OriginalActor(name, rig);
        rig.spatial().setName("original-rig");
        rig.spatial().setLocalScale(scale);
        rig.spatial().rotate(0, heading, 0);
        model.attachChild(rig.spatial());
        return model;
    }

    /**
     * Sample one original pose at the confirmed age.
     * @param model figure wrapper
     * @param actor currently granted animation and optional upper-body action
     * @param age motion age in seconds
     * @param combatAge upper-body phase age in seconds
     * @param preview local presentation-only gesture progress
     * @return true if an original animation was sampled
     */
    static boolean pose(Node model, VisibleActor actor, double age, double combatAge, float preview) {
        if (!(model instanceof OriginalActor original)) {
            return false;
        }
        var clock = original.rig.clock();
        boolean dragon = "dragon".equals(model.getName());
        String motion = actor.getAnimation();
        String clip = actorClip(motion, dragon);
        if (!clock.hasAnimClip(clip)) {
            clip = "idle";
        }
        sample(clock, AnimComposer.DEFAULT_LAYER, clip, age, actor.getAnimationDuration());
        if (dragon) {
            double land = actor.getAnimationDuration() > 0 ? Math.min(1, age / actor.getAnimationDuration()) : 1;
            original.rig.spatial().setLocalTranslation(0, "FLYING".equals(motion) ? .65f : "LANDING".equals(motion) ? (float) (.65 * (1 - land)) : 0, 0);
            double duration = actor.getAnimationDuration();
            original.breath.show("FIRE".equals(motion) && duration > 0 ? 3 * age / duration : -1,
                    "BITE".equals(motion) && age < duration);
        }
        if (clock.getLayerNames().contains(UPPER)) {
            var action = actor.getGesture();
            if (actor.hasGesture() && combatAge < action.getDuration()) {
                sample(clock, UPPER, action.getKind() == ActorGesture.Kind.BLOCK ? "block" : "attack",
                        combatAge, action.getDuration());
            } else if (!actor.hasGesture() && preview > 0 && preview < 1) {
                sample(clock, UPPER, "attack", preview, 1);
            } else {
                clock.removeCurrentAction(UPPER);
            }
        }
        return true;
    }

    /**
     * Check that a selected phase has its own clip on the ordinary original actor.
     * @param model original articulated animal instance
     * @param phase stable phase released by the server
     * @return whether the exact clip is present without presentation fallback
     */
    static boolean hasAnimalPhase(Node model, String phase) {
        return model instanceof OriginalActor original
                && original.rig.clock().hasAnimClip(actorClip(phase, "dragon".equals(model.getName())));
    }

    /**
     * Select the original clip used by ordinary released movement or impact.
     * @param phase stable visible-actor phase
     * @param dragon whether this is the original dragon rig
     * @return matching through the ordinary animation mapping
     */
    private static String actorClip(String phase, boolean dragon) {
        return switch (phase) {
            case "PATROL", "WALK", "RETURNING" -> "walk";
            case "RUN", "CHASING" -> "run";
            case "FLYING" -> "fly";
            case "LANDING" -> "land";
            case "FIRE" -> "fire";
            case "BITE" -> dragon ? "fire" : "attack";
            case "HIT" -> "hit";
            case "DEATH" -> "death";
            case "DEAD" -> "dead";
            default -> "idle";
        };
    }

    /**
     * Seek without blending from an unrelated old appearance or looping through the end of a one-shot clip.
     * @param clock model animation controller
     * @param layer independent playback layer
     * @param clip original animation name
     * @param age confirmed time
     * @param duration confirmed duration, zero for locomotion loops
     */
    private static void sample(AnimComposer clock, String layer, String clip, double age, double duration) {
        var action = (ClipAction) clock.action(clip);
        action.setTransitionLength(0);
        if (clock.getCurrentAction(layer) != action) {
            clock.setCurrentAction(clip, layer);
        }
        double length = action.getLength();
        double time = duration > 0 ? Math.min(Math.nextDown(length), age / duration * length) : age % length;
        clock.setTime(layer, time);
    }

    /**
     * Resolve existing wire forms and legacy generic item types into the original catalogue.
     * @param kind confirmed item kind
     * @param form approved form
     * @return V1 item node, or null for a generic V2 item
     */
    private static String gearName(String kind, String form) {
        return switch (form) {
            case "DAGGER" -> "dagger";
            case "MACE" -> "mace";
            case "SHORTBOW" -> "bow";
            case "STAFF" -> "staff";
            case "WAND" -> "wand";
            case "PLAIN_KEY" -> "plain-key";
            case "ORNATE_KEY" -> "ornate-key";
            case "BOOTS" -> "boots";
            case "CLOAK" -> "travel-coat";
            case "ROBE" -> "robe";
            case "CHEST_ARMOR" -> "chest";
            case "LEG_ARMOR" -> "legs";
            default -> switch (kind) {
                case "SHIELD" -> "shield";
                case "SWORD", "OFF_HAND_BLADE" -> "sword";
                case "TWO_HANDED" -> "greatsword";
                default -> null;
            };
        };
    }

    /**
     * Load an original floor item assembled as one instance.
     * @param assets packaged catalogue
     * @param kind confirmed item kind
     * @param form approved detail family
     * @param grade confirmed grade
     * @return detached original item, or null for the existing basic shapes
     */
    static Node ground(AssetManager assets, String kind, String form, int grade) {
        String name = gearName(kind, form);
        var piece = name == null ? null : gear(assets, name, grade, true);
        if (piece == null) {
            return null;
        }
        var display = new Node("piece");
        display.attachChild(piece);
        piece.setLocalScale(.36f);
        piece.rotate(FastMath.HALF_PI, 0, .35f);
        return display;
    }

    /**
     * Extract the original model and its matching visible relief.
     * @param assets packaged catalogue
     * @param name exact node name
     * @param grade confirmed grade or zero
     * @param floor whether to add the folded robe detail
     * @return detached original item or null
     */
    private static Node gear(AssetManager assets, String name, int grade, boolean floor) {
        boolean basic = Set.of("chest", "legs", "sword", "greatsword", "shield").contains(name);
        Spatial part = named(load(assets, "human/" + (basic ? "gear" : "gear-expansion")), name);
        if (part == null) {
            return null;
        }
        var piece = part instanceof Node node ? node : new Node(name);
        if (part != piece) {
            piece.attachChild(part);
        }
        String location = name.equals("dagger") ? name : name.equals("robe") && floor ? "robe_folded" : "";
        var detail = detail(assets, location, grade);
        if (detail != null) {
            piece.attachChild(detail);
        }
        return piece;
    }

    /**
     * Fetch an original grade-specific detail.
     * @param assets packaged catalogue
     * @param location matching detail region or empty
     * @param grade confirmed quality
     * @return independent decorative relief or null
     */
    private static Spatial detail(AssetManager assets, String location, int grade) {
        if (location.isEmpty() || grade < 1 || grade > 6) {
            return null;
        }
        return named(load(assets, "human/quality-details"), location + "_grade_" + grade);
    }

    /**
     * Select one child from an original GLB library.
     * @param art detached library
     * @param name exported object name
     * @return detached selected object or null
     */
    private static Spatial named(Spatial art, String name) {
        Spatial part = art == null ? null : name.equals(art.getName()) ? art : art instanceof Node node ? node.getChild(name) : null;
        if (part != null) {
            part.removeFromParent();
        }
        return part;
    }

    /** Holds the independent compositor without traversing the mesh on every rendered frame. */
    private static final class OriginalActor extends Node {
        /** Imported and validated actor controls. */
        private final Rig rig;
        /** Original breath and bite display, present only for the dragon. */
        private Breath breath;

        /**
         * Store an already detached rig for one actor.
         * @param name wrapper name
         * @param rig independent imported controls and geometry
         */
        private OriginalActor(String name, Rig rig) {
            super(name);
            this.rig = rig;
        }
    }

    /**
     * Parts of a verified original animated export.
     * @param spatial imported root
     * @param clock animation controller
     * @param skin matching skeleton controller
     */
    private record Rig(Spatial spatial, AnimComposer clock, SkinningControl skin) { }
}
