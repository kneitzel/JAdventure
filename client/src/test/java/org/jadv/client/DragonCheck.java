package org.jadv.client;

import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.AppSettings;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import javax.imageio.ImageIO;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.model.Dragon;
import org.jadv.client.render.model.Models;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;

/** Compare two independent hatchlings in one game framebuffer, without a server or save. */
public final class DragonCheck extends SimpleApplication {
    /**
     * One observation shared by both cameras.
     * @param action confirmed action or hidden for an empty stage
     * @param seconds confirmed time within the action
     */
    private record Sample(String action, double seconds) {}

    /** Seek this pose once while already breathing fire and once on first sight. */
    private static final Sample MID_FIRE = new Sample("fire", 1.50);
    /** Interrupt fire and create fresh models at exactly the same instant. */
    private static final List<Sample> SAMPLES = List.of(
            new Sample("hidden", 0), new Sample("walk", .10), new Sample("run", .10),
            new Sample("fly", .15), new Sample("fly", .45), new Sample("land", .20),
            new Sample("walk", .55), new Sample("fire", .75), MID_FIRE,
            new Sample("hidden", 0), MID_FIRE, new Sample("fire", 3), new Sample("attack", .20));
    /** Left three-quarter view and right profile. */
    private final Node[] stages = {new Node("Front"), new Node("Side")};
    /** Models exist only during uninterrupted visibility. */
    private final Dragon[] dragons = new Dragon[stages.length];
    /** Index of the observation to draw. */
    private int frame;
    /** Empty window before first appearance. */
    private BufferedImage empty;
    /** Previous image for detecting stalled animation. */
    private BufferedImage previous;
    /** Image immediately before visibility was withdrawn. */
    private BufferedImage fire;

    /** Use the game's renderer without default media or input. */
    private DragonCheck() {
        super(new AppState[0]);
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · Drachenprüfung");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        config.setWindowSize(1120, 560);
        config.setGammaCorrection(false);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        setSettings(config);
    }

    /**
     * Run in an isolated profile.
     * @param args unused
     * @throws IllegalStateException if the test profile guard is absent
     */
    public static void main(String[] args) {
        if (!System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
            throw new IllegalStateException("Isoliertes Prüfprofil fehlt");
        }
        new DragonCheck().start();
    }

    /** @return no default media */
    @Override protected BitmapFont loadGuiFont() {
        return null;
    }

    /** Keep the cameras fixed from ground level to the highest wing beat. */
    @Override public void simpleInitApp() {
        viewPort.setBackgroundColor(new ColorRGBA(.10f, .14f, .20f, 1));
        for (int i = 0; i < stages.length; i++) {
            var stage = stages[i];
            Human.illuminate(stage);
            var camera = new Camera(cam.getWidth(), cam.getHeight());
            camera.setViewPort(i * .5f, (i + 1) * .5f, 0, 1);
            camera.setParallelProjection(true);
            camera.setFrustum(.1f, 15, -2.55f, 2.55f, 2.55f, -2.55f);
            camera.setLocation(i == 0 ? new Vector3f(4, 3.9f, 7) : new Vector3f(-7, 2.3f, .45f));
            camera.lookAt(new Vector3f(0, 2.3f, .45f), Vector3f.UNIT_Y);
            var view = renderManager.createMainView(stage.getName(), camera);
            view.setClearFlags(false, true, false);
            view.attachScene(stage);
        }
    }

    /**
     * Sample the confirmed pose without advancing either stage by wall time.
     * @param tpf ignored frame duration
     * @throws UncheckedIOException if the packaged model cannot be loaded
     */
    @Override public void simpleUpdate(float tpf) {
        var sample = SAMPLES.get(frame);
        for (int i = 0; i < stages.length; i++) {
            var stage = stages[i];
            if (sample.action.equals("hidden")) {
                if (dragons[i] != null) dragons[i].model().removeFromParent();
                dragons[i] = null;
            } else {
                if (dragons[i] == null) {
                    try {
                        dragons[i] = Dragon.load(new Models(assetManager));
                    } catch (IOException error) {
                        throw new UncheckedIOException(error);
                    }
                    stage.attachChild(dragons[i].model());
                }
                dragons[i].pose(new Actor(Game.ACCOUNT_DRAGON, 0, 0, 0, sample.action, sample.seconds,
                        Set.of(), null, i + 1, -1));
            }
            stage.updateLogicalState(0);
            stage.updateGeometricState();
        }
    }

    /**
     * Check both views before the next observation.
     * @param manager active renderer
     */
    @Override public void simpleRender(RenderManager manager) {
        var sample = SAMPLES.get(frame);
        var image = capture(sample.action);
        if (frame == 0) empty = image;
        else {
            for (int i = 0; i < stages.length; i++) check(image, i, sample);
            if (sample.equals(MID_FIRE)) fire = image;
        }
        previous = image;
        if (++frame == SAMPLES.size()) {
            System.out.println("DRAGON_OK");
            stop();
        }
    }

    /**
     * Measure silhouette height and motion. In profile only the flame reaches beyond the muzzle.
     * @param image current framebuffer
     * @param side zero for three-quarter, one for profile
     * @param sample expected pose
     * @throws IllegalStateException on a missing, stalled, misplaced or lingering image
     */
    private void check(BufferedImage image, int side, Sample sample) {
        if (dragons[side] != null) {
            boolean hardware = dragons[side].figure().skin().isHardwareSkinningUsed();
            System.out.printf("%s shaderSkinning=%s%n", stages[side].getName(), hardware);
        }
        int width = image.getWidth() / 2;
        int height = image.getHeight();
        boolean returning = sample.equals(MID_FIRE) && fire != null;
        int visible = 0, changed = 0, beyond = 0, warning = 0, mismatch = 0;
        long rows = 0;
        for (int y = 0; y < height; y++) {
            for (int x = side * width; x < (side + 1) * width; x++) {
                int rgb = image.getRGB(x, y);
                if (rgb != previous.getRGB(x, y)) changed++;
                if (returning && rgb != fire.getRGB(x, y)) mismatch++;
                if (rgb != empty.getRGB(x, y)) {
                    visible++;
                    rows += y;
                    // In profile this edge lies 1.57 m ahead of the feet, past the bite warning.
                    if (x > width * 1.72) beyond++;
                    // Allow small differences in the unlit crimson of the bite cue.
                    if ((rgb >> 16 & 255) > 245 && (rgb >> 8 & 255) < 35
                            && (rgb & 255) > 45 && (rgb & 255) < 75) warning++;
                }
            }
        }
        double centre = visible == 0 ? 0 : (double) rows / height / visible;
        int minimum = width * height / 1000;
        boolean position = switch (sample.action) {
            case "hidden" -> visible == 0;
            case "fly" -> centre < .4;
            case "land" -> centre > .4 && centre < .65;
            default -> centre > .65;
        };
        System.out.printf("%s %s visible=%d changed=%d centre=%.3f beyond=%d warning=%d mismatch=%d%n",
                stages[side].getName(), sample, visible, changed, centre, beyond, warning, mismatch);
        boolean plume = sample.action.equals("fire") && sample.seconds < 3;
        boolean flameMatches = side == 0 || (plume ? beyond > minimum : beyond == 0);
        boolean biteMatches = (warning > minimum) == sample.action.equals("attack");
        boolean drawn = sample.action.equals("hidden") || visible >= 10 * minimum;
        if (!position || !drawn || !flameMatches || !biteMatches || changed < minimum || mismatch != 0) {
            throw new IllegalStateException(stages[side].getName() + " " + sample);
        }
    }

    /**
     * Read only this application window.
     * @param action label for the snapshot
     * @return upright RGB image
     * @throws UncheckedIOException if the snapshot cannot be written
     */
    private BufferedImage capture(String action) {
        int width = context.getFramebufferWidth();
        int height = context.getFramebufferHeight();
        var pixels = ByteBuffer.allocateDirect(width * height * 4);
        renderer.readFrameBuffer(null, pixels);
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = height - 1; y >= 0; y--) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, pixels.getInt() >>> 8);
        }
        var file = Path.of(System.getProperty("user.home"), "dragon-%02d-%s.png".formatted(frame, action));
        try {
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return image;
    }

    /**
     * Fail the standalone check without a modal dialog.
     * @param message engine diagnostic
     * @param cause original failure
     */
    @Override public void handleError(String message, Throwable cause) {
        System.err.println(message);
        if (cause != null) cause.printStackTrace();
        System.exit(4);
    }
}
