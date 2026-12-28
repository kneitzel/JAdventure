package org.jadv.probe;

import com.jme3.anim.AnimComposer;
import com.jme3.anim.SkinningControl;
import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.asset.plugins.FileLocator;
import com.jme3.font.BitmapFont;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Spatial;
import com.jme3.system.AppSettings;
import com.jme3.system.lwjgl.LwjglWindow;
import org.lwjgl.opengl.GL11;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLKeyboard;
import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.sdl.SDLVersion;
import org.lwjgl.sdl.SDLVideo;

import java.nio.ByteBuffer;

/** Exercises GLB deformation and an SDL resize independently of JADV-18, JADV-19 and JADV-44. */
public final class RuntimeProbe extends SimpleApplication {
    /** Rendered frame index, including five warm-up frames. */
    private int frame;
    /** Imported animation. */
    private AnimComposer composer;
    /** Actual hardware or software skinning path. */
    private SkinningControl skin;
    /** Width of the first frame in device pixels. */
    private int originalWidth;
    /** Signed horizontal offset between the bottom and top in the initial pose. */
    private float rest;

    /** Run without debug camera, statistics, audio or an extra settings window. */
    private RuntimeProbe() {
        super(new AppState[0]);
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · GLB");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        // Explicit X11 also selects GLX on Linux. The default forces EGL even under Xvfb.
        config.setX11PlatformPreferred(true);
        config.setWindowSize(480, 360);
        config.setDisplayScaleMode(AppSettings.DISPLAY_SCALE_DPI_AWARE);
        config.setResizable(true);
        config.setAudioRenderer(null);
        config.setFrameRate(60);
        setSettings(config);
    }

    /**
     * Start from the launcher thread and expose native loading failures separately.
     * @param args no arguments, use the generated strip.glb in a disposable directory
     */
    public static void main(String[] args) {
        try {
            System.out.println("SDL " + SDLVersion.SDL_GetRevision());
        } catch (LinkageError error) {
            System.err.println("NATIVE_ERROR " + error);
            System.exit(2);
        }
        new RuntimeProbe().start();
    }

    /** @return no font, the scene has no text */
    @Override
    protected BitmapFont loadGuiFont() {
        return null;
    }

    /** Load only the generated mesh. Set a constant colour for pixel checks independent of lighting.
     * @throws IllegalStateException if macOS uses a different thread or the two-joint animation is missing
     */
    @Override
    public void simpleInitApp() {
        System.out.printf("video=%s mainThread=%s keyboard=%s mouse=%s renderer=%s version=%s%n",
                SDLVideo.SDL_GetCurrentVideoDriver(), SDLInit.SDL_IsMainThread(),
                SDLKeyboard.SDL_HasKeyboard(), SDLMouse.SDL_HasMouse(),
                GL11.glGetString(GL11.GL_RENDERER), GL11.glGetString(GL11.GL_VERSION));
        if (System.getProperty("os.name").startsWith("Mac") && !SDLInit.SDL_IsMainThread()) {
            throw new IllegalStateException("Start with -XstartOnFirstThread");
        }
        assetManager.registerLocator(".", FileLocator.class);
        Spatial strip;
        try {
            strip = assetManager.loadModel("strip.glb");
        } catch (RuntimeException error) {
            System.err.println("MODEL_ERROR " + error);
            error.printStackTrace();
            stop();
            return;
        }
        strip.depthFirstTraversal(spatial -> {
            if (spatial.getControl(AnimComposer.class) != null) {
                composer = spatial.getControl(AnimComposer.class);
            }
            if (spatial.getControl(SkinningControl.class) != null) {
                skin = spatial.getControl(SkinningControl.class);
            }
        });
        if (skin == null || skin.getArmature().getJointCount() != 2 || composer == null) {
            throw new IllegalStateException("Missing two-joint animation");
        }
        composer.setCurrentAction("bend");
        composer.setGlobalSpeed(0);
        var material = new Material(assetManager, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", ColorRGBA.Green);
        strip.setMaterial(material);
        rootNode.attachChild(strip);
        cam.setLocation(new Vector3f(0, 0, 3));
        cam.lookAt(Vector3f.ZERO, Vector3f.UNIT_Y);
        viewPort.setBackgroundColor(ColorRGBA.Black);
    }

    /** Advance deterministically through the first half of the clip.
     * @param tpf ignored elapsed time in seconds
     */
    @Override
    public void simpleUpdate(float tpf) {
        if (composer != null) {
            composer.setTime(Math.clamp((frame - 5) / 45.0, 0, 1));
        }
    }

    /** Read actual rendered pixels before swap, then request a resize and wait for the new surface.
     * @param manager active renderer
     * @throws IllegalStateException if the shape, initial pose or requested window size is not observed
     */
    @Override
    public void simpleRender(RenderManager manager) {
        if (skin == null) {
            return;
        }
        int width = context.getFramebufferWidth();
        int height = context.getFramebufferHeight();
        if (frame == 4) {
            originalWidth = width;
            rest = bend(width, height);
            if (Math.abs(rest) > 0.01f) {
                throw new IllegalStateException("Strip not upright at rest");
            }
        } else if (frame == 51) {
            checkBent(width, height);
            if (!SDLVideo.SDL_SetWindowSize(((LwjglWindow) context).getWindowHandle(), 600, 400)) {
                throw new IllegalStateException("SDL resize failed");
            }
        } else if (frame > 55 && width != originalWidth && context.getSettings().getWindowWidth() == 600
                && context.getSettings().getWindowHeight() == 400) {
            checkBent(width, height);
            System.out.println("PROBE_OK");
            stop();
        }
        if (frame++ > 500) {
            throw new IllegalStateException("SDL resize not observed");
        }
    }

    /** Require a substantial bend to the right.
     * @param width framebuffer width
     * @param height framebuffer height
     * @throws IllegalStateException if either scanline misses the strip or the top fails to move far enough right
     */
    private void checkBent(int width, int height) {
        if (bend(width, height) - rest < 0.10f) {
            throw new IllegalStateException("Rendered mesh has not bent to the right");
        }
    }

    /** Compare horizontal centres along two scanlines to rule out rigid translation.
     * @param width framebuffer width
     * @param height framebuffer height
     * @return signed displacement as a fraction of framebuffer width
     * @throws IllegalStateException if either scanline misses the strip
     */
    private float bend(int width, int height) {
        var pixels = ByteBuffer.allocateDirect(width * height * 4);
        renderer.readFrameBuffer(null, pixels);
        float bottom = Strip.centre(pixels, width, height / 4);
        float top = Strip.centre(pixels, width, height * 3 / 4);
        System.out.printf("frame=%d camera=%dx%d pixels=%dx%d bottom=%.3f top=%.3f shaderSkinning=%s%n",
                frame, cam.getWidth(), cam.getHeight(), width, height, bottom, top, skin.isHardwareSkinningUsed());
        return top - bottom;
    }

    /** Report failures on stderr without opening a blocking dialog.
     * @param message engine diagnostic
     * @param cause original cause
     */
    @Override
    public void handleError(String message, Throwable cause) {
        System.err.println("DISPLAY_ERROR " + message);
        cause.printStackTrace();
        System.exit(4);
    }

    /** Mark normal engine shutdown independently of the last rendered frame. */
    @Override
    public void destroy() {
        super.destroy();
        System.out.println("PROBE_CLOSED");
    }
}
