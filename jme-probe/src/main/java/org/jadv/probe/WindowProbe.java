package org.jadv.probe;

import com.jme3.anim.AnimComposer;
import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.asset.plugins.FileLocator;
import com.jme3.font.BitmapFont;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.system.AppSettings;
import com.jme3.system.lwjgl.LwjglWindow;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.function.BooleanSupplier;

import static org.lwjgl.sdl.SDLError.SDL_GetError;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyboardFocus;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F13;
import static org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_F13;
import static org.lwjgl.sdl.SDLVideo.*;

/** Exercises a single SDL event pump, separate cameras and continuous animation for JADV-44 and JADV-59. */
public final class WindowProbe extends SimpleApplication {
    /**
     * Wait for a native response across successive frames before performing the next operation.
     * @param description diagnostic on delay
     * @param ready condition evaluated on the render thread
     * @param advance action to perform once
     */
    private record Step(String description, BooleanSupplier ready, Runnable advance) {}

    /** Separate 2D surface, no second jME context. */
    private final MapWindow map = new MapWindow();
    /** Scripted interactions in event order. */
    private final Queue<Step> steps = new ArrayDeque<>();
    /** jME primary window. */
    private LwjglWindow world;
    /** Imported strip animation. */
    private AnimComposer clip;
    /** SDL window currently holding the test key, zero if released. */
    private int held;
    /** Accepted presses for the world. */
    private int moves;
    /** Accepted presses for the map. */
    private int pans;
    /** Number of rejected key events for inactive or retired windows. */
    private int rejected;
    /** Previous map identity retained only for a late notification test. */
    private int retired;
    /** Frame count in the current step. */
    private int age;
    /** Frames elapsed while animating with the map in focus, negative until started. */
    private int animation = -1;
    /** Normalized position of the rendered strip at rest. */
    private float rest;

    /**
     * Use one receiver for SDL input and keep swapping frames when the other window is active.
     * @throws IllegalStateException if SDL rejects the surface configuration
     */
    private WindowProbe() {
        super(new AppState[0]);
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · World");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        config.setWindowSize(420, 320);
        config.setCenterWindow(false);
        config.setWindowXPosition(40);
        config.setWindowYPosition(80);
        config.setDisplayScaleMode(AppSettings.DISPLAY_SCALE_DPI_AWARE);
        config.setResizable(true);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        config.setFrameRate(60);
        setSettings(config);
    }

    /**
     * Start the test from a temporary profile.
     * @param args no arguments
     * @throws IllegalStateException if SDL rejects the surface configuration
     */
    public static void main(String[] args) {
        new WindowProbe().start();
    }

    /**
     * Avoid loading the default font in this geometric test.
     * @return no font
     */
    @Override
    protected BitmapFont loadGuiFont() {
        return null;
    }

    /**
     * Prepare the same GLB as the single-window test with animation controlled by the test steps.
     * @throws IllegalStateException if initialization or a native command fails
     */
    @Override
    public void simpleInitApp() {
        world = (LwjglWindow) context;
        world.registerSdlEventListener(this::receive);
        assetManager.registerLocator(".", FileLocator.class);
        var model = assetManager.loadModel("strip.glb");
        model.depthFirstTraversal(part -> {
            var control = part.getControl(AnimComposer.class);
            if (control != null) {
                clip = control;
            }
        });
        require(clip != null, "animation");
        clip.setCurrentAction("bend");
        clip.setGlobalSpeed(0);
        var green = new Material(assetManager, "Common/MatDefs/Misc/Unshaded.j3md");
        green.setColor("Color", ColorRGBA.Green);
        model.setMaterial(green);
        rootNode.attachChild(model);
        cam.setLocation(new Vector3f(0, 0, 3));
        cam.lookAt(Vector3f.ZERO, Vector3f.UNIT_Y);
        viewPort.setBackgroundColor(ColorRGBA.Black);
        require(SDL_RaiseWindow(world.getWindowHandle()), "activate world");
        scenario();
    }

    /**
     * Clear a held key only for its owner.
     * @param windowId SDL identity losing the key
     */
    private void release(int windowId) {
        if (held == windowId) {
            held = 0;
        }
    }

    /**
     * Dispatch the probe key once using the live SDL identity. Ignore late events.
     * @param event borrowed event, consumed synchronously
     * @throws IllegalStateException if closing the map cannot restore the world context
     */
    private void receive(SDL_Event event) {
        switch (event.type()) {
            case SDL_EVENT_WINDOW_FOCUS_LOST -> release(event.window().windowID());
            case SDL_EVENT_WINDOW_CLOSE_REQUESTED -> {
                if (map.id() != 0 && event.window().windowID() == map.id()) {
                    release(map.id());
                    map.close();
                }
            }
            case SDL_EVENT_KEY_DOWN, SDL_EVENT_KEY_UP -> {
                var key = event.key();
                if (key.scancode() != SDL_SCANCODE_F13 || key.repeat()) {
                    return;
                }
                int id = key.windowID();
                if (id == 0 || SDL_GetWindowFromID(id) != SDL_GetKeyboardFocus()
                        || (id != world.getWindowId() && id != map.id())) {
                    rejected++;
                } else if (!key.down()) {
                    release(id);
                } else if (held == 0) {
                    held = id;
                    if (id == world.getWindowId()) {
                        moves++;
                        cam.setLocation(new Vector3f(0.1f * moves, 0, 3));
                    } else {
                        pans++;
                        map.pan();
                    }
                }
            }
            default -> { }
        }
    }

    /** Specify positive and negative checks independently of how long the OS takes to focus a window. */
    private void scenario() {
        long game = world.getWindowHandle();
        int id = world.getWindowId();
        steps.add(new Step("world focus", () -> focused(game), () -> key(id, true)));
        steps.add(new Step("held in world", () -> held == id, map::open));
        steps.add(new Step("map focus", () -> focused(map.handle()), () -> {
            require(held == 0 && moves == 1 && pans == 0 && map.render() == 2, "world key leaked");
            rest = stripPosition();
            animation = 0;
            key(id, true);
            key(map.id(), true);
        }));
        steps.add(new Step("animated map focus", () -> animation >= 36, () -> {
            float shift = stripPosition() - rest;
            System.out.printf("map focus frames=%d world shift=%.3f%n", animation, shift);
            require(shift > 0.1f && map.render() == 1 && cam.getLocation().x == 0.1f, "camera interference");
            require(held == map.id() && moves == 1 && pans == 1 && rejected == 1, "wrong receiver");
            animation = -1;
            moveAndResize(game, 50, 140, 450, 340);
            moveAndResize(map.handle(), 570, 160, 360, 260);
            require(SDL_RaiseWindow(game), "return to world");
        }));
        steps.add(new Step("return focus", () -> focused(game), () -> {
            require(held == 0, "stuck map key");
            require(map.render() == 1, "map camera lost after resize");
            retired = map.id();
            closeMap(retired);
        }));
        steps.add(new Step("map closed", () -> map.id() == 0 && SDL_GetWindowFromID(retired) == 0, () -> {
            key(id, true);
            key(id, false);
        }));
        steps.add(new Step("world alive", () -> moves == 2 && held == 0, map::open));
        steps.add(new Step("map reopened", () -> focused(map.handle()), () -> {
            require(map.id() != retired && map.render() == 2 && cam.getLocation().x == 0.2f, "stale camera");
            key(retired, true);
            closeMap(retired);
            key(map.id(), true);
            key(map.id(), false);
        }));
        steps.add(new Step("retired input rejected", () -> rejected == 2, () -> {
            require(map.id() != 0 && map.render() == 1 && held == 0 && moves == 2 && pans == 2, "late input");
            System.out.printf("WINDOWS_OK moves=%d pans=%d rejected=%d held=%d%n", moves, pans, rejected, held);
            stop();
        }));
    }

    /**
     * Test actual keyboard ownership after SDL has processed asynchronous focus changes.
     * @param handle expected owner
     * @return true after a short settling interval with the expected owner
     */
    private boolean focused(long handle) {
        return age >= 5 && SDL_GetKeyboardFocus() == handle;
    }

    /**
     * Change and verify native bounds before continuing.
     * @param window SDL handle
     * @param x target left position
     * @param y target top position
     * @param width target width
     * @param height target height
     * @throws IllegalStateException if SDL rejects or ignores a change
     */
    private static void moveAndResize(long window, int x, int y, int width, int height) {
        try (var stack = MemoryStack.stackPush()) {
            var left = stack.mallocInt(1);
            var top = stack.mallocInt(1);
            var w = stack.mallocInt(1);
            var h = stack.mallocInt(1);
            require(SDL_GetWindowPosition(window, left, top) && SDL_GetWindowSize(window, w, h), "bounds");
            int oldX = left.get(0);
            int oldY = top.get(0);
            int oldWidth = w.get(0);
            require(SDL_SetWindowPosition(window, x, y) && SDL_SetWindowSize(window, width, height)
                    && SDL_SyncWindow(window), "change bounds");
            require(SDL_GetWindowPosition(window, left, top) && SDL_GetWindowSize(window, w, h), "new bounds");
            System.out.printf("window=%d moved=%d,%d to=%d,%d size=%dx%d%n",
                    SDL_GetWindowID(window), oldX, oldY, left.get(0), top.get(0), w.get(0), h.get(0));
            require((oldX != left.get(0) || oldY != top.get(0)) && oldWidth != w.get(0)
                    && w.get(0) == width && h.get(0) == height, "unchanged bounds");
        }
    }

    /**
     * Insert a key into the real SDL queue without affecting the system keyboard.
     * @param id destination window
     * @param down true for key down
     * @throws IllegalStateException if SDL rejects the event
     */
    private static void key(int id, boolean down) {
        try (var event = SDL_Event.calloc()) {
            event.key().windowID(id).type(down ? SDL_EVENT_KEY_DOWN : SDL_EVENT_KEY_UP)
                    .key(SDLK_F13).scancode(SDL_SCANCODE_F13).down(down);
            require(SDL_PushEvent(event), "inject key");
        }
    }

    /**
     * Simulate the native close button.
     * @param id map identity, possibly from the previous window
     * @throws IllegalStateException if SDL rejects the request
     */
    private static void closeMap(int id) {
        try (var event = SDL_Event.calloc()) {
            event.window().windowID(id).type(SDL_EVENT_WINDOW_CLOSE_REQUESTED);
            require(SDL_PushEvent(event), "close request");
        }
    }

    /**
     * Sample one row of the game while the map owns the keyboard.
     * @return normalized horizontal centre of the green strip
     * @throws IllegalStateException if the strip is missing
     */
    private float stripPosition() {
        int w = context.getFramebufferWidth();
        int h = context.getFramebufferHeight();
        var pixels = ByteBuffer.allocateDirect(w * h * 4);
        renderer.readFrameBuffer(null, pixels);
        return Strip.centre(pixels, w, h * 3 / 4);
    }

    /**
     * Animate only while checking real map focus.
     * @param tpf ignored frame duration
     * @throws IllegalStateException if focus changes during the measured interval
     */
    @Override
    public void simpleUpdate(float tpf) {
        if (animation >= 0) {
            require(SDL_GetKeyboardFocus() == map.handle(), "map focus interrupted");
            clip.setTime(++animation / 36.0);
        }
    }

    /**
     * Observe the scene after rendering and run one ready operation.
     * @param manager active renderer
     * @throws IllegalStateException if the native context or a test invariant fails
     */
    @Override
    public void simpleRender(RenderManager manager) {
        if (map.id() != 0) {
            map.render();
        }
        require(SDL_GL_GetCurrentWindow() == world.getWindowHandle(), "world GL context lost");
        var step = steps.element();
        require(++age < 300, "timeout at " + step.description());
        if (step.ready().getAsBoolean()) {
            System.out.println(step.description());
            steps.remove();
            step.advance().run();
            age = 0;
        }
    }

    /**
     * Fail the standalone check.
     * @param success observed result
     * @param description diagnostic message
     * @throws IllegalStateException when the result is false
     */
    private static void require(boolean success, String description) {
        if (!success) {
            throw new IllegalStateException(description + " (last SDL diagnostic: " + SDL_GetError() + ")");
        }
    }

    /**
     * Release the map first, then the world.
     * @throws IllegalStateException if closing the map cannot restore the world context
     */
    @Override
    public void destroy() {
        map.close();
        super.destroy();
        System.out.println("WINDOWS_CLOSED");
    }

    /** Avoid a blocking dialog on a test host.
     * @param message engine diagnostic
     * @param cause original cause
     */
    @Override
    public void handleError(String message, Throwable cause) {
        System.err.println(message);
        cause.printStackTrace();
        System.exit(4);
    }
}
