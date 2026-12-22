package org.jadv.client.model;

import javafx.scene.Group;
import javafx.scene.transform.Rotate;
import javafx.scene.transform.Scale;
import javafx.scene.transform.Translate;

import java.util.Set;
import java.util.function.BiConsumer;

import static org.jadv.client.model.Shapes.group;

/** Factories for miniature models facing negative Z with their feet on Y = 0. */
public final class Figures {
    /** Articulated figure attached to the game world. */
    private final Group root;
    /** Pose sampler for this skeleton. */
    private final BiConsumer<String,Double> sample;
    /** Selected skeleton definition. */
    private final Asset rig;

    /**
     * Combines a single rig with its JavaFX instance.
     * @param root geometry to attach
     * @param rig source definition
     * @param sample animation sampler
     */
    private Figures(Group root, Asset rig, BiConsumer<String,Double> sample) {
        this.root = root;
        this.rig = rig;
        this.sample = sample;
        pose("idle",0);
    }

    /**
     * Dresses a human with independent garment and grip selections.
     * @param name player profile
     * @param equipped model IDs worn by this figure
     * @return animated human
     */
    public static Figures human(String name, Set<String> equipped) {
        var rig = Asset.load("rigs/human");
        var hero = new Hero(rig,name,equipped);
        return new Figures(hero,rig,hero::pose);
    }

    /**
     * Creates a hatchling with an independent movement clock.
     * @return animated dragon
     */
    public static Figures dragon() {
        var rig = Asset.load("rigs/dragon");
        var dragon = new Dragon(rig);
        return new Figures(dragon,rig,dragon::pose);
    }

    /**
     * Presents a loose item above the meadow, tilted slightly toward the overhead camera.
     * @param id model ID
     * @return centered model with its bottom at ground level
     */
    public static Group item(String id) {
        Asset art = Asset.item(id);
        Group model = switch (id) {
            case "chest" -> art.build("torso");
            case "legs" -> group(0,0,0, leg(art,-12),leg(art,12));
            default -> art.build("held");
        };
        double roll = switch (id) {
            case "greatsword" -> 36;
            case "sword" -> -28;
            default -> 0;
        };
        model.getTransforms().addAll(new Rotate(-27,Rotate.X_AXIS),new Rotate(roll,Rotate.Z_AXIS));
        var b = model.getBoundsInParent();
        double scale = 76 / b.getHeight();
        var result = new Group(model);
        result.getTransforms().addAll(new Scale(scale,scale,scale),
                new Translate(-b.getCenterX(),-b.getMaxY(),-b.getCenterZ()));
        return new Group(result);
    }

    /**
     * Joins greaves and knee without requiring a carrier.
     * @param art armor definition
     * @param x horizontal separation
     * @return one leg of a dropped pair
     */
    private static Group leg(Asset art, double x) {
        return group(x,0,0,group(0,-12,0,art.build("thigh")),art.build("knee"),
                group(0,12,0,art.build("shin")));
    }

    /**
     * Exposes the stable scene node for use by a camera or motion controller.
     * @return root node
     */
    public Group node() {
        return root;
    }

    /**
     * Samples the current gesture or locomotion without advancing the simulation.
     * @param action server-provided clip name
     * @param elapsedSeconds time from the beginning of the action
     */
    public void pose(String action, double elapsedSeconds) {
        sample.accept(rig.motions().contains(action) ? action : "idle",Math.max(0,elapsedSeconds));
    }
}
