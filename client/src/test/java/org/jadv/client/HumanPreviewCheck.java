package org.jadv.client;

import com.jme3.anim.SkinningControl;
import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.RenderManager;
import com.jme3.system.AppSettings;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import org.jadv.client.account.CharacterPicker;
import org.jadv.client.account.HumanPreview;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.render.equipment.Outfit;
import org.jadv.client.render.scene.MeadowScene;

/** Standalone framebuffer check against the private game JAR, without a login or server. */
public final class HumanPreviewCheck extends SimpleApplication {
    /** Actual game preview. */
    private HumanPreview preview;
    /** Fixed time step index. */
    private int frame;
    /** Meadow before opening the preview. */
    private BufferedImage meadow;
    /** Last sampled frame. */
    private BufferedImage previous;

    /** Match the game's OpenGL and colour settings. */
    private HumanPreviewCheck() {
        super(new AppState[0]);
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · Vorschauprüfung");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        config.setWindowSize(800, 600);
        config.setGammaCorrection(false);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        config.setFrameRate(60);
        setSettings(config);
    }

    /**
     * Run only with an explicitly isolated home.
     * @param args unused
     * @throws IllegalStateException if the test profile guard is absent
     */
    public static void main(String[] args) {
        if (!System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
            throw new IllegalStateException("Isoliertes Prüfprofil fehlt");
        }
        new HumanPreviewCheck().start();
    }

    /** @return no default media */
    @Override protected BitmapFont loadGuiFont() {
        return null;
    }

    /** Freeze the meadow to make pixel comparisons deterministic. */
    @Override public void simpleInitApp() {
        viewPort.setBackgroundColor(new ColorRGBA(.42f, .77f, .87f, 1));
        new MeadowScene(rootNode, assetManager);
        MeadowScene.frame(cam, 0, 1, 0, 1);
        preview = new HumanPreview(assetManager, renderManager);
    }

    /**
     * Walk, change appearance and pose, then leave.
     * @param tpf ignored frame duration
     */
    @Override public void simpleUpdate(float tpf) {
        if (frame < 5 || frame >= 50) preview.hide();
        else {
            int variant = frame < 30 ? 0 : 1;
            var outfit = variant == 0
                    ? new Outfit(Map.of(Outfit.Region.HEAD, Outfit.Style.RANGER), Set.of(Gear.Type.SHIELD, Gear.Type.SWORD))
                    : new Outfit(Map.of(Outfit.Region.HEAD, Outfit.Style.KNIGHT), Set.of(Gear.Type.GREATSWORD, Gear.Type.CHEST, Gear.Type.LEGS));
            preview.show(cam.getWidth(), cam.getHeight(), .5f, 1, .05f, .95f,
                    new CharacterPicker.Look(variant, variant, variant == 0 ? "walk" : "attack", outfit));
        }
        preview.update(1f / 60);
    }

    /**
     * Compare the moving mesh and the stationary background after rendering.
     * @param manager active renderer
     * @throws IllegalStateException if the model stalls or the preview leaks outside its viewport
     */
    @Override public void simpleRender(RenderManager manager) {
        if (frame == 4 || frame == 7 || frame == 25 || frame == 46 || frame == 51) {
            var image = capture();
            if (frame == 4) meadow = image;
            else {
                int changes = 0;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        int rgb = image.getRGB(x, y);
                        if (rgb != previous.getRGB(x, y)) changes++;
                        if ((x < image.getWidth() / 2 || frame == 51) && rgb != meadow.getRGB(x, y)) {
                            throw new IllegalStateException("Meadow changed at " + x + "/" + y);
                        }
                    }
                }
                if (changes < image.getWidth() * image.getHeight() / 200) {
                    throw new IllegalStateException("Stationary image at frame " + frame);
                }
                System.out.printf("frame=%d changed=%d%n", frame, changes);
            }
            previous = image;
        }
        if (frame++ == 51) {
            manager.getMainView("Figurenvorschau").getScenes().getFirst().depthFirstTraversal(node -> {
                var skin = node.getControl(SkinningControl.class);
                if (skin != null) System.out.println("shaderSkinning=" + skin.isHardwareSkinningUsed());
            });
            preview.close();
            System.out.println("PREVIEW_OK");
            stop();
        }
    }

    /**
     * Read the game window only.
     * @return correctly oriented framebuffer image
     * @throws UncheckedIOException if the isolated snapshot cannot be written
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
            ImageIO.write(image, "png", Path.of(System.getProperty("user.home"), "preview-" + frame + ".png").toFile());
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
