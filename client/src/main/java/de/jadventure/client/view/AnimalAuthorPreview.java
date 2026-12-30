package de.jadventure.client.view;

import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.asset.AssetManager;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.font.BitmapText;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.shape.Box;
import com.jme3.scene.shape.Line;
import com.jme3.system.AppSettings;
import de.jadventure.facade.game.client.protocol.VisibleActor;

import java.util.Set;

/**
 * Render one authored animal phase from the released V2 art in a standalone window.
 *
 * <p>Use {@link OriginalModels} for both clip checking and exact sampling.
 * The ground outline shows the detached actor's server-calculated one-cell
 * occupancy. The hit marker denotes the selected confirmed-impact presentation.
 * The scene keeps no account state and opens no network connection.</p>
 */
public final class AnimalAuthorPreview extends SimpleApplication {
    /** Server presentation names exposed by the offline phase selector. */
    private static final Set<String> PHASES = Set.of("IDLE", "PATROL", "CHASING", "BITE", "HIT",
            "DEATH", "DEAD", "FLYING", "LANDING", "FIRE");
    /** Exact original artwork key. */
    private final String species;
    /** Selected ordinary released phase. */
    private final String phase;
    /** Fraction of the selected clip. */
    private final double progress;
    /** Whether the server sample occupies its ground cell for other players. */
    private final boolean blocks;

    /**
     * Configure one display-only native client instance.
     * @param species allowed original appearance key
     * @param phase stable server animation phase
     * @param progress normalized phase fraction
     * @param blocks authoritative ground collision in this phase
     */
    private AnimalAuthorPreview(String species, String phase, double progress, boolean blocks) {
        super(new AppState[0]);
        this.species = species;
        this.phase = phase;
        this.progress = progress;
        this.blocks = blocks;
        setShowSettings(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure V2 · Animal phase");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setAudioRenderer(null);
        config.setUseInput(false);
        config.setFrameRate(30);
        config.setResolution(810, 570);
        setSettings(config);
    }

    /**
     * Open an isolated graphical asset diagnostic for one exact sample.
     * @param args species, phase name, whole-number percentage and checked collision flag
     * @throws IllegalArgumentException if the local sample has invalid values
     */
    public static void main(String[] args) {
        if (args.length != 4 || !PHASES.contains(args[1]) || !Set.of("true", "false").contains(args[3])) {
            throw new IllegalArgumentException("Expected species, visible animal phase, percent and collision flag");
        }
        int percent = Integer.parseInt(args[2]);
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("Phase percentage must be 0–100");
        }
        verifiedAnimal(new DesktopAssetManager(true), args[0], args[1]);
        new AnimalAuthorPreview(args[0], args[1], percent / 100.0, Boolean.parseBoolean(args[3])).start();
    }

    /**
     * Render the ordinary original animation, world scale ground and contact indicators.
     * @throws IllegalArgumentException if the exact mapping cannot be rendered
     */
    @Override
    public void simpleInitApp() {
        var figure = verifiedAnimal(assetManager, species, phase);
        viewPort.setBackgroundColor(new ColorRGBA(.085f, .103f, .122f, 1));
        cam.setLocation(new Vector3f(2.2f, 1.52f, 2.45f));
        cam.lookAt(new Vector3f(0, .35f, 0), Vector3f.UNIT_Y);
        OriginalModels.illuminate(rootNode);
        var ground = new Geometry("ground", new Box(1.34f, .015f, 1.34f));
        ground.setLocalTranslation(0, -.015f, 0);
        ground.setMaterial(color(new ColorRGBA(.20f, .27f, .26f, 1)));
        rootNode.attachChild(ground);
        var edge = new ColorRGBA(.85f, .88f, .70f, 1);
        line(-1.34f, 0, 0, 1.34f, 0, 0, edge);
        float extent = .5f;
        var outline = blocks ? new ColorRGBA(1, .34f, .28f, 1) : new ColorRGBA(.30f, .87f, .74f, 1);
        for (float side : new float[]{-extent, extent}) {
            line(-extent, .018f, side, extent, .018f, side, outline);
            line(side, .018f, -extent, side, .018f, extent, outline);
        }
        if ("HIT".equals(phase)) {
            line(-.22f, 1.02f, 0, .22f, 1.02f, 0, outline);
            line(0, .80f, 0, 0, 1.24f, 0, outline);
        }
        rootNode.attachChild(figure);
        OriginalModels.pose(figure, VisibleActor.newBuilder().setAnimation(phase).setAnimationDuration(1).build(),
                progress, 0, 0);
        var caption = new BitmapText(guiFont);
        caption.setSize(17);
        caption.setText(species + "  /  " + phase + "  /  " + Math.round(progress * 100) + "%\nGround line · "
                + (blocks ? "occupied" : "unoccupied") + " cell" + ("HIT".equals(phase) ? " · confirmed-impact pose" : ""));
        caption.setLocalTranslation(22, cam.getHeight() - 24, 0);
        guiNode.attachChild(caption);
        System.out.printf("ANIMAL_PHASE_READY %s %s %.2f blocks=%s%n", species, phase, progress, blocks);
    }

    /**
     * Restore the actual original rig and require an exact phase mapping.
     * @param assets local packaged client resources
     * @param species candidate's original animal key
     * @param phase stable visible-actor phase
     * @return detached articulated model ready for the normal renderer
     * @throws IllegalArgumentException if the rig or selected clip is missing
     */
    static Node verifiedAnimal(AssetManager assets, String species, String phase) {
        var figure = OriginalModels.animal(assets, species, true);
        if (!OriginalModels.hasAnimalPhase(figure, phase)) {
            throw new IllegalArgumentException("Missing original animal phase mapping: " + species + " / " + phase);
        }
        return figure;
    }

    /**
     * Draw a local contact or phase marker in world coordinates.
     * @param x first east coordinate
     * @param y first height
     * @param z first depth
     * @param toX second east coordinate
     * @param toY second height
     * @param toZ second depth
     * @param paint visible line color
     */
    private void line(float x, float y, float z, float toX, float toY, float toZ, ColorRGBA paint) {
        var segment = new Geometry("preview-marker", new Line(new Vector3f(x, y, z), new Vector3f(toX, toY, toZ)));
        segment.setMaterial(color(paint));
        rootNode.attachChild(segment);
    }

    /**
     * Build an unlit color shared by visual markers on the neutral stage.
     * @param paint color including transparency
     * @return unlit material for one marker or surface
     */
    private Material color(ColorRGBA paint) {
        var material = new Material(assetManager, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", paint);
        return material;
    }
}
