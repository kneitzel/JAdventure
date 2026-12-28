package org.jadv.probe;

import com.jme3.anim.AnimComposer;
import com.jme3.anim.SkinningControl;
import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.asset.plugins.FileLocator;
import com.jme3.font.BitmapFont;
import com.jme3.light.AmbientLight;
import com.jme3.light.DirectionalLight;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Transform;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Spatial;
import com.jme3.system.AppSettings;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/** Checks independent poses and tunic colours in the rendered Blender export. */
public final class HumanProbe extends SimpleApplication {
    /** Folder containing the checked GLB. */
    private final String folder;
    /** Exported clip names in game order, beginning with walk. */
    private final List<String> clips;
    /** Imported characters, ordered from left to right. */
    private final List<Figure> figures = new ArrayList<>();
    /** Deterministic animation frame. */
    private int frame;
    /** Joint transforms captured before moving the other character. */
    private List<Transform> frozen;
    /** Reference pixels at the previous inspection point. */
    private BufferedImage previous;

    /**
     * Each character owns a separate animation clock, armature and dye channel.
     * @param clock imported clip player
     * @param skin control driving the mesh
     * @param tunic dyeable garment material
     */
    private record Figure(AnimComposer clock, SkinningControl skin, Material tunic) {}

    /**
     * Configure an isolated, silent desktop window.
     * @param folder directory containing the validated model
     * @param clips state mapping in preview order
     */
    private HumanProbe(String folder, List<String> clips) {
        super(new AppState[0]);
        this.folder = folder;
        this.clips = clips;
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · Rover");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        config.setWindowSize(800, 600);
        config.setGammaCorrection(true);
        config.setAudioRenderer(null);
        config.setFrameRate(60);
        setSettings(config);
    }

    /**
     * Run after validation by human.py.
     * @param args model directory followed by mapped clip names, walk first
     */
    public static void main(String[] args) {
        new HumanProbe(args[0], List.of(args).subList(1, args.length)).start();
    }

    /** @return no default font, the scene is entirely geometric */
    @Override
    protected BitmapFont loadGuiFont() {
        return null;
    }

    /** Attach a template and a deep clone. Only dye the second character.
     * @throws IllegalStateException if the loader shared mutable state or omitted a required component
     */
    @Override
    public void simpleInitApp() {
        assetManager.registerLocator(folder, FileLocator.class);
        Spatial original = assetManager.loadModel("rover.glb");
        Spatial copy = original.deepClone();
        Figure left = addFigure(original, -.72f);
        Figure right = addFigure(copy, .72f);
        ColorRGBA dye = new ColorRGBA(.54f, .117f, .025f, 1);
        ColorRGBA originalColour = left.tunic.getParamValue("BaseColor");
        if (dye.equals(originalColour)) {
            dye = new ColorRGBA(.025f, .117f, .55f, 1);
        }
        right.tunic.setColor("BaseColor", dye);
        if (left.clock == right.clock || left.skin.getArmature() == right.skin.getArmature()
                || left.tunic == right.tunic || !originalColour.equals(left.tunic.getParamValue("BaseColor"))
                || !dye.equals(right.tunic.getParamValue("BaseColor"))) {
            throw new IllegalStateException("Shared pose or tunic");
        }
        rootNode.addLight(new DirectionalLight(new Vector3f(.55f, -1, -.65f).normalizeLocal(),
                ColorRGBA.White.mult(4.5f)));
        rootNode.addLight(new AmbientLight(ColorRGBA.White.mult(.8f)));
        rootNode.addLight(new DirectionalLight(new Vector3f(-.73f, .34f, -.7f).normalizeLocal(),
                new ColorRGBA(1.7f, 1.85f, 2.2f, 1)));
        rootNode.addLight(new DirectionalLight(new Vector3f(-.6f, -.24f, 1).normalizeLocal(),
                new ColorRGBA(4.5f, 3.2f, 2.4f, 1)));
        rootNode.addLight(new DirectionalLight(new Vector3f(-.18f, -.3f, -1).normalizeLocal(),
                new ColorRGBA(1.8f, 1.55f, 1.1f, 1)));
        cam.setLocation(new Vector3f(0, 1.29f, 3.8f));
        cam.lookAt(new Vector3f(0, .94f, 0), Vector3f.UNIT_Y);
        cam.setFrustumPerspective(34, (float) cam.getWidth() / cam.getHeight(), .1f, 10);
        viewPort.setBackgroundColor(new ColorRGBA(.055f, .086f, .135f, 1));
    }

    /** Locate the animated mesh and tunic regardless of node ordering.
     * @param model loaded scene
     * @param x horizontal offset in metres
     * @return the independent controls
     * @throws IllegalStateException for a missing controller, clip or material
     */
    private Figure addFigure(Spatial model, float x) {
        var clocks = new ArrayList<AnimComposer>();
        var skins = new ArrayList<SkinningControl>();
        var tunics = new ArrayList<Material>();
        model.depthFirstTraversal(node -> {
            if (node.getControl(AnimComposer.class) != null) clocks.add(node.getControl(AnimComposer.class));
            if (node.getControl(SkinningControl.class) != null) skins.add(node.getControl(SkinningControl.class));
            if (node instanceof Geometry g && "tunic".equals(g.getMaterial().getName())) tunics.add(g.getMaterial());
        });
        if (clocks.size() != 1 || skins.size() != 1 || tunics.size() != 1) {
            throw new IllegalStateException("Expected one clock, skin and tunic: "
                    + clocks.size() + "/" + skins.size() + "/" + tunics.size());
        }
        var figure = new Figure(clocks.getFirst(), skins.getFirst(), tunics.getFirst());
        for (String action : clips) {
            if (!figure.clock.hasAnimClip(action)) throw new IllegalStateException("Missing " + action);
        }
        figure.clock.setCurrentAction(clips.getFirst());
        figure.clock.setGlobalSpeed(0);
        model.setLocalTranslation(x, 0, 0);
        rootNode.attachChild(model);
        figures.add(figure);
        return figure;
    }

    /** Advance one clock at a time. Disable the held composer to prevent repeated pose blending.
     * @param tpf ignored elapsed time
     */
    @Override
    public void simpleUpdate(float tpf) {
        AnimComposer left = figures.getFirst().clock;
        AnimComposer right = figures.getLast().clock;
        left.setEnabled(frame < 54);
        right.setEnabled(frame < 5 || frame >= 60);
        if (left.isEnabled()) left.setTime(Math.clamp((frame - 8) / 60.0, 0, .75));
        if (right.isEnabled()) right.setTime(.25 + Math.clamp((frame - 60) / 60.0, 0, .5));
    }

    /** Compare each half separately before swapping the framebuffer.
     * @param manager current render manager
     * @throws IllegalStateException if the active side stalls or its neighbour changes
     * @throws UncheckedIOException if the local image cannot be written
     */
    @Override
    public void simpleRender(RenderManager manager) {
        if (frame == 6 || frame == 56 || frame == 83) {
            BufferedImage image = capture();
            if (previous != null) {
                int[] changes = new int[2];
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        if (image.getRGB(x, y) != previous.getRGB(x, y)) changes[2 * x / image.getWidth()]++;
                    }
                }
                int moving = frame == 56 ? 0 : 1;
                System.out.printf("frame=%d left=%d right=%d shaderSkinning=%s/%s%n", frame,
                        changes[0], changes[1], figures.getFirst().skin.isHardwareSkinningUsed(),
                        figures.getLast().skin.isHardwareSkinningUsed());
                if (!frozen.equals(pose(1 - moving))) throw new IllegalStateException("Held pose changed");
                int area = image.getWidth() * image.getHeight();
                if (changes[moving] < area / 100 || changes[1 - moving] != 0) {
                    throw new IllegalStateException("Unexpected change in the two poses");
                }
            }
            frozen = pose(frame == 6 ? 1 : 0);
            previous = image;
        }
        if (frame++ == 90) {
            System.out.println("HUMAN_OK");
            stop();
        }
    }

    /** Capture the actual local transforms independently of rasterization noise.
     * @param index character in screen order
     * @return owned copy of each joint pose
     */
    private List<Transform> pose(int index) {
        return figures.get(index).skin.getArmature().getJointList().stream()
                .map(joint -> joint.getLocalTransform().clone()).toList();
    }

    /** Convert the rendered RGBA rows to a local PNG.
     * @return image oriented from top to bottom
     * @throws UncheckedIOException when writing fails
     */
    private BufferedImage capture() {
        int width = context.getFramebufferWidth();
        int height = context.getFramebufferHeight();
        var pixels = ByteBuffer.allocateDirect(width * height * 4);
        renderer.readFrameBuffer(null, pixels);
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = height - 1; y >= 0; y--) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, pixels.getInt() >>> 8);
        }
        try {
            ImageIO.write(image, "png", new File("rover-" + frame + ".png"));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return image;
    }

    /** Fail the child JVM without displaying a modal error.
     * @param message engine diagnostic
     * @param cause original failure
     */
    @Override
    public void handleError(String message, Throwable cause) {
        System.err.println(message);
        cause.printStackTrace();
        System.exit(4);
    }
}
