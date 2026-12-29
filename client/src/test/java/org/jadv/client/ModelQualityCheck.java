package org.jadv.client;

import com.jme3.anim.SkinningControl;
import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.AppSettings;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.equipment.Outfit;
import org.jadv.client.render.model.Dragon;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.quality.ModelQuality;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;

/** Short framebuffer check of both geometry variants through hardware and software skinning. */
public final class ModelQualityCheck extends SimpleApplication {
    /** Use CPU skinning to exercise the separately writable vertex buffers. */
    private final boolean software;
    /** Original human with the same held items at every switch. */
    private Human human;
    /** Original wing rig and effect anchors. */
    private Dragon dragon;
    /** Existing human control retained across both mesh levels. */
    private SkinningControl humanSkin;
    /** Draw both actors with a fixed orthographic camera. */
    private final Node stage = new Node("Detailprüfung");
    /** Play six samples, three for each pair of gestures. */
    private int sample;
    /** Full-detail rendered frame for the current phase. */
    private int[] full;

    /** Prepare a disposable window with the same renderer as the game.
     * @param software whether to force CPU skinning
     */
    private ModelQualityCheck(boolean software) {
        super(new AppState[0]);
        this.software = software;
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · Modellqualität");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        config.setWindowSize(1100, 620);
        config.setGammaCorrection(false);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        setSettings(config);
    }

    /** Exercise both tiers without touching an account or saves.
     * @param args exactly one skinning mode
     * @throws IllegalArgumentException on an invalid mode or missing isolated profile
     */
    public static void main(String[] args) {
        if (!System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))
                || args.length != 1 || !Set.of("software", "hardware").contains(args[0])) {
            throw new IllegalArgumentException("Isoliertes Prüfprofil und Prüfmodus nötig");
        }
        new ModelQualityCheck(args[0].equals("software")).start();
    }

    /** @return no font assets */
    @Override protected BitmapFont loadGuiFont() {
        return null;
    }

    /** Load real game assets and place both bodies separately on-screen.
     * @throws UncheckedIOException if the packaged model cannot be used
     */
    @Override public void simpleInitApp() {
        var models = new Models(assetManager);
        try {
            human = Human.load(models, Gear.load(models));
            dragon = Dragon.load(models);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        human.model().depthFirstTraversal(part -> {
            var control = part.getControl(SkinningControl.class);
            if (control != null) humanSkin = control;
        });
        humanSkin.setHardwareSkinningPreferred(!software);
        dragon.figure().skin().setHardwareSkinningPreferred(!software);
        Human.illuminate(stage);
        human.model().setLocalTranslation(-1.85f, 0, 0);
        dragon.model().setLocalTranslation(1.7f, 0, 0);
        stage.attachChild(human.model());
        stage.attachChild(dragon.model());
        viewPort.attachScene(stage);
        viewPort.setBackgroundColor(new ColorRGBA(.14f, .18f, .25f, 1));
        cam.setParallelProjection(true);
        cam.setFrustum(.1f, 50, -4.7f, 4.7f, 2.65f, -2.65f);
        cam.setLocation(new Vector3f(0, 5f, 12));
        cam.lookAt(new Vector3f(0, 1.75f, 0), Vector3f.UNIT_Y);
    }

    /** Reapply the same confirmed time while going full, simple and full.
     * @param tpf ignored frame duration
     */
    @Override public void simpleUpdate(float tpf) {
        boolean block = sample >= 3;
        boolean reduced = sample % 3 == 1;
        var quality = reduced ? ModelQuality.SIMPLE : ModelQuality.HIGH;
        human.detail().choose(quality, 150, false);
        dragon.figure().detail().choose(quality, 150, false);
        human.clothes().wear(new Outfit(Map.of(), block ? Set.of(Gear.Type.SWORD, Gear.Type.SHIELD)
                : Set.of(Gear.Type.GREATSWORD)));
        human.pose(new Actor("Asta", 0, 0, 0, block ? "block" : "attack", .45, Set.of(), null));
        dragon.pose(new Actor(Game.ACCOUNT_DRAGON, 0, 0, 0, block ? "fire" : "fly", .85, Set.of(), null));
        stage.updateLogicalState(0);
        stage.updateGeometricState();
    }

    /** Both smaller silhouettes must survive, and restoring full must reproduce the frame exactly.
     * @param manager renderer for this framebuffer
     * @throws IllegalStateException for missing shapes or a visually incorrect switch
     */
    @Override public void simpleRender(RenderManager manager) {
        int w = context.getFramebufferWidth(), h = context.getFramebufferHeight();
        var pixels = ByteBuffer.allocateDirect(w * h * 4);
        renderer.readFrameBuffer(null, pixels);
        int[] frame = new int[w * h];
        int background = pixels.getInt(0);
        int left = 0, right = 0;
        for (int i = 0; i < frame.length; i++) {
            frame[i] = pixels.getInt();
            if (frame[i] == background) continue;
            if (i % w < w / 2) left++;
            else right++;
        }
        if (left < frame.length / 900 || right < frame.length / 900) {
            throw new IllegalStateException("Fehlende Silhouette in Schritt " + sample);
        }
        if (sample % 3 == 0) full = frame;
        else if (Arrays.equals(full, frame) != (sample % 3 == 2)) {
            throw new IllegalStateException("Unpassende Modellstufe in Schritt " + sample);
        }
        System.out.printf("DETAIL_FRAME %d %d %d shader=%s/%s%n", sample, left, right,
                humanSkin.isHardwareSkinningUsed(), dragon.figure().skin().isHardwareSkinningUsed());
        if (++sample == 6) {
            System.out.println("DETAIL_OK");
            stop();
        }
    }

    /** Make rendering failures visible to the supervising CLI.
     * @param message engine diagnostic
     * @param cause original failure
     */
    @Override public void handleError(String message, Throwable cause) {
        System.err.println(message);
        if (cause != null) cause.printStackTrace();
        System.exit(4);
    }
}
