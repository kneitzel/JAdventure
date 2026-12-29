package org.jadv.client;

import com.google.protobuf.ByteString;
import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.system.AppSettings;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.exploration.ExploreMap;
import org.jadv.client.render.scene.MeadowScene;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.session.facade.WorldVisit;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;

/** Standalone framebuffer check using synthetic observations and the private game archive. */
public final class PersonalSceneCheck extends SimpleApplication {
    /** Synthetic admitted character. */
    private final Hero hero = new Hero(UUID.randomUUID(), "Asta", "human");
    /** Real renderer of personal releases. */
    private PersonalScene scene;
    /** Initial terrain with two observations. */
    private Play complete;
    /** Withdrawn observations while the eye stays still. */
    private Play alone;
    /** Replacement with no terrain. */
    private Play dark;
    /** Full-window camera for the synthetic visit. */
    private final CameraRig rig = new CameraRig();
    /** One coloured surface on either side of the player. */
    private static final Surface TILE = new Surface((char) Surface.FIRST, "test", 1, "Rot", "Test",
            "#c85148", "", true, 100, 100, 0);
    /** No network access or texture retrieval in this test. */
    private static final Map<Character, Surface> SURFACES = Map.of(TILE.symbol(), TILE);
    /** Current test step. */
    private int frame;
    /** Original menu image. */
    private int[] menu;
    /** Last sampled image. */
    private int[] prior;

    /** Use the game's OpenGL and display colour settings. */
    private PersonalSceneCheck() {
        super(new AppState[0]);
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · Weltansicht");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        config.setWindowSize(960, 600);
        config.setGammaCorrection(false);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        setSettings(config);
    }

    /**
     * Run only with an explicitly isolated home.
     * @param args unused
     * @throws IllegalStateException without the isolated test profile guard
     */
    public static void main(String[] args) {
        if (!System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
            throw new IllegalStateException("Isoliertes Prüfprofil fehlt");
        }
        new PersonalSceneCheck().start();
    }

    /** @return no default media */
    @Override protected BitmapFont loadGuiFont() {
        return null;
    }

    /** Keep the menu still so its restored image must match exactly. */
    @Override public void simpleInitApp() {
        new MeadowScene(rootNode, assetManager);
        MeadowScene.frame(cam, 0, 1, 0, 1);
        scene = new PersonalScene(assetManager, renderManager);
        String grass = "g".repeat(Patch.SIDE);
        String path = "w".repeat(13) + TILE.symbol() + "w".repeat(7) + TILE.symbol() + "?" + "w".repeat(Patch.SIDE - 23);
        var memory = new java.util.BitSet();
        memory.set(15 * Patch.SIDE + 21);
        var patch = new Patch(0, 0, grass.repeat(15) + path + grass.repeat(16) + "?".repeat(Patch.SIDE * 64),
                ByteString.copyFrom(memory.toByteArray()), 96, 48);
        complete = release(1, patch, true);
        alone = release(2, patch, false);
        dark = release(3, null, false);
    }

    /**
     * Generate a synthetic projection. No account or personal game files are involved.
     * @param sequence approved sequence
     * @param patch visible terrain or null
     * @param markers include an appearance and a ground offer
     * @return complete release
     */
    private Play release(long sequence, Patch patch, boolean markers) {
        var self = new Actor(hero.name(), 17.5, 15, 25, "idle", .1, Set.of(), null);
        var actor = new Actor("Gestalt · 2", 20, 17, 0, "idle", 0, Set.of(), null, 2, 0);
        var hatchling = new Actor("Drache · NPC", 21, 14, 0, "idle", 0, Set.of(), null, 3, 0);
        var data = new Frame(sequence, markers ? List.of(actor, self, hatchling) : List.of(self),
                markers ? Map.of("view-4", new Point(15, 13), "view-5", new Point(19, 13)) : Map.of(),
                markers ? Map.of("view-4", "outline", "view-5", "sword") : Map.of(), Set.of(), "walk", "", "");
        return new Play(null, data, sequence, 0, List.of(), true, true, sequence, null, patch,
                null, null, null, null, null, List.of());
    }

    /**
     * Enter the world, withdraw objects and terrain, then leave.
     * @param tpf frame time
     */
    @Override public void simpleUpdate(float tpf) {
        if (frame < 3 || frame >= 24) scene.hide();
        else {
            var play = frame < 9 ? complete : frame < 18 ? alone : dark;
            rig.layout(960, 600, new Tools.Box(0, 0, 960, 600));
            rig.accept(WorldVisit.self(hero, play), play.patch());
            if (frame == 12) rig.pan(62.5, 30);
            if (frame == 15) rig.centrePlayer();
            boolean select = frame >= 6 && frame < 9;
            Point goal = select || frame >= 21 ? new Point(19.5, 14) : null;
            scene.show(cam.getWidth(), cam.getHeight(), hero, play, rig, play.patch(), SURFACES,
                    play.frame().actors(), goal, select ? "#2" : "");
        }
        scene.update();
    }

    /**
     * Check the actual back buffer before swapping.
     * @param manager renderer
     * @throws IllegalStateException on a missing scene, player, withdrawal or restored menu
     */
    @Override public void simpleRender(RenderManager manager) {
        if (++frame % 3 != 0) return;
        int[] pixels = capture();
        int changed = 0;
        int visible = 0;
        if (prior != null) {
            for (int i = 0; i < pixels.length; i++) {
                if (prior[i] != pixels[i]) changed++;
                if (pixels[i] != pixels[0]) visible++;
            }
        }
        boolean valid = switch (frame) {
            case 3 -> true;
            case 6, 18, 21 -> changed > pixels.length / 2;
            case 9 -> colour(pixels, 0xffcd46) > 100 && colour(pixels, 0x8cffff) > 100
                    && colour(pixels, 0xffd883) > 100 && visibleObjects(manager, true);
            case 12 -> changed > pixels.length / 1000 && changed < pixels.length / 10
                    && colour(pixels, 0xffcd46) == 0 && colour(pixels, 0x8cffff) == 0
                    && visibleObjects(manager, false);
            case 15 -> changed > pixels.length / 2 && visible == 0;
            case 24 -> darkGoal(pixels);
            case 27 -> Arrays.equals(menu, pixels);
            default -> false;
        };
        if (frame == 12 || frame == 15 || frame == 18) compare(pixels, alone.patch());
        if (frame == 21) valid &= visible > pixels.length / 400 && visible < pixels.length / 40;
        if (!valid) throw new IllegalStateException("Frame " + frame + " changed=" + changed + " visible=" + visible);
        if (frame == 3) menu = pixels;
        prior = pixels;
        System.out.printf("frame=%d changed=%d visible=%d%n", frame, changed, visible);
        if (frame == 27) {
            scene.close();
            System.out.println("PERSONAL_SCENE_OK");
            stop();
        }
    }

    /** Check actual dragon and item nodes in the framebuffer's scene and viewport.
     * @param manager current render manager
     * @param expected whether the personal release contains the meshes
     * @return whether the correct nodes are present within the active world view
     */
    private static boolean visibleObjects(RenderManager manager, boolean expected) {
        var view = manager.getMainView("Aufenthalt");
        var stage = (com.jme3.scene.Node) view.getScenes().getFirst();
        for (String id : List.of("#3", "ground:view-5")) {
            var object = stage.getChild(id);
            if (!expected) {
                if (object != null) return false;
            } else {
                if (object == null) return false;
                var camera = view.getCamera();
                var pixel = camera.getScreenCoordinates(object.getWorldTranslation());
                if (pixel.x <= 0 || pixel.x >= camera.getWidth() || pixel.y <= 0 || pixel.y >= camera.getHeight()
                        || pixel.z <= 0 || pixel.z >= 1) return false;
            }
        }
        return true;
    }

    /**
     * Beyond the player's mesh, only the gold ring may light up in darkness.
     * @param pixels captured game framebuffer
     * @return whether the destination is visible with no other terrain or route
     */
    private boolean darkGoal(int[] pixels) {
        var camera = renderManager.getMainView("Aufenthalt").getCamera();
        int right = (int) camera.getScreenCoordinates(new Vector3f(18.5f, 0, -15)).x;
        int marked = 0;
        for (int i = 0; i < pixels.length; i++) {
            if (i % camera.getWidth() < right || pixels[i] == TerrainTile.DARK) continue;
            if (pixels[i] != 0xffcd46) return false;
            marked++;
        }
        return marked > 100;
    }

    /**
     * Count pixels of an unshaded marker in the actual game framebuffer.
     * @param pixels captured RGB values
     * @param rgb expected marker colour
     * @return matching pixels across the entire view
     */
    private static long colour(int[] pixels, int rgb) {
        return Arrays.stream(pixels).filter(value -> value == rgb).count();
    }

    /**
     * Sample the south facets of a current, remembered and unknown field in both projections.
     * The distant view has no released values at any of the three positions.
     * @param pixels captured game framebuffer
     * @param display current approved terrain
     * @throws IllegalStateException on inconsistent colour or retained terrain
     */
    private void compare(int[] pixels, Patch display) {
        var image = new BufferedImage(384, 384, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            ExploreMap.draw(g, new Tools.Box(0, 0, 384, 384), display, new Point(17.5, 15), rig.centre(), SURFACES, null);
        } finally {
            g.dispose();
        }
        var camera = renderManager.getMainView("Aufenthalt").getCamera();
        for (int offset : new int[]{-4, 4, 5}) {
            float x = (float) rig.centre().x() + offset;
            float y = (float) rig.centre().y() + .06f;
            var point = camera.getScreenCoordinates(new Vector3f(x, 0, -y));
            int world = pixels[(camera.getHeight() - 1 - (int) point.y) * camera.getWidth() + (int) point.x];
            int chart = image.getRGB(192 + offset * 6, 191) & 0xffffff;
            int expected = !rig.following() || offset == 5 ? TerrainTile.DARK : offset < 0 ? 0xc85148 : 0x707070;
            if (chart != expected || world != chart) {
                throw new IllegalStateException("Frame %d offset %d scene %06x map %06x expected %06x"
                        .formatted(frame, offset, world, chart, expected));
            }
        }
    }

    /**
     * Save only the game framebuffer to the temporary profile.
     * @return opaque display pixels
     * @throws UncheckedIOException on a failed local snapshot
     */
    private int[] capture() {
        int width = context.getFramebufferWidth();
        int height = context.getFramebufferHeight();
        var pixels = ByteBuffer.allocateDirect(width * height * 4);
        renderer.readFrameBuffer(null, pixels);
        var rgb = new int[width * height];
        for (int y = height - 1; y >= 0; y--) {
            for (int x = 0; x < width; x++) rgb[y * width + x] = pixels.getInt() >>> 8;
        }
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, width, height, rgb, 0, width);
        try {
            ImageIO.write(image, "png", Path.of(System.getProperty("user.home"), "world-" + frame + ".png").toFile());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return rgb;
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
