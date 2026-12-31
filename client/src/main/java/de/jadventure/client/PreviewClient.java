package de.jadventure.client;

import com.google.protobuf.InvalidProtocolBufferException;
import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.AppSettings;
import com.jme3.system.lwjgl.LwjglWindow;
import org.lwjgl.sdl.SDL_Event;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_TEXT_INPUT;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_BUTTON_DOWN;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_BUTTON_UP;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_MOTION;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_WHEEL;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_LOST;
import static org.lwjgl.sdl.SDLEvents.SDL_PushEvent;
import static org.lwjgl.sdl.SDLKeycode.SDLK_A;
import static org.lwjgl.sdl.SDLKeycode.SDLK_E;
import static org.lwjgl.sdl.SDLKeycode.SDLK_ESCAPE;
import static org.lwjgl.sdl.SDLKeycode.SDLK_HOME;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_RIGHT;
import static org.lwjgl.sdl.SDLMouse.SDL_MOUSEWHEEL_FLIPPED;
import static org.lwjgl.sdl.SDLVideo.SDL_GetCurrentVideoDriver;
import static org.lwjgl.sdl.SDLVideo.SDL_SetWindowTitle;

/**
 * Launch the jMonkeyEngine desktop using the adapted V1 window and input route.
 *
 * <p>Invoke {@link #main(String[])} to run the selected preview mode. Native input can
 * arrive outside the render thread, so the client queues SDL events and consumes
 * them on the render path. In a native account visit, {@link NativeDesktop} owns
 * panels and {@link AccountDesktopView} owns the personal scene. The lightweight
 * local demo uses {@link MeadowSession} and a separate projection.</p>
 */
public final class PreviewClient extends SimpleApplication {
    /** V1 north-up camera, controlled by SDL while the preview is open. */
    private final CameraRig camera = new CameraRig();
    /** Process result of a normal window close or a fatal jME error. */
    private final CompletableFuture<Integer> exit = new CompletableFuture<>();
    /** Whether jME is closing after a fatal renderer or display error. */
    private volatile boolean failed;
    /** Whether to drive the native SDL queue and exit after an observed response. */
    private final boolean check;
    /** Server and profile configuration for the optional playable demo. */
    private final MeadowSession.Options meadowOptions;
    /** Native window harness, present only in packaged acceptance runs. */
    private final MeadowProbe meadowProbe;
    /** Optional accepted account connection passed by the interactive launcher. */
    private final AccountLink account;
    /** Explicit local port for the native account workflow, or zero. */
    private final int accountPort;
    /** Fixed protected account endpoint supplied by the portable launcher, if selected. */
    private final TlsAccountEndpoint accountTls;
    /** Local desktop presentation preferences, outside runtime working files. */
    private final Path desktopPreferences;
    /** Native account and tool overlay when the launcher requested it. */
    private NativeDesktop nativeDesktop;
    /** Active account scene and input binding, initialized on the render thread. */
    private AccountDesktopView personal;
    /** Current live demo state, initialized on the render thread. */
    private MeadowSession meadow;
    /** Last live connection title applied to the native window. */
    private String meadowTitle;
    /** Borrowed application window during the render loop. */
    private LwjglWindow desktop;
    /** Procedural V1 scene rendered by jME. */
    private MeadowScene scene;
    /** Whether the right mouse button currently pans the view. */
    private boolean dragging;
    /** Whether a native secondary press moved far enough to pan instead of opening target choices. */
    private boolean rightMoved;
    /** Horizontal framebuffer motion accumulated before a secondary click becomes a drag. */
    private float rightDx;
    /** Vertical framebuffer motion accumulated before a secondary click becomes a drag. */
    private float rightDy;
    /** Unmodified frustum recorded when the check dispatches its native wheel event. */
    private Float initialFrustum;
    /** Initial protocol position used to verify a drag before the first update. */
    private CameraRig.Point initialCentre;

    /**
     * Initialize a single window without audio or profile files.
     * @param check whether to run the automated window check
     * @param meadowOptions optional explicit local demo
     * @param meadowProbe optional packaged acceptance instrumentation
     * @param account optional accepted personal account connection
     * @param accountPort explicit native workflow endpoint, or zero
     * @param desktopPreferences exact native desktop preference path
     */
    private PreviewClient(boolean check, MeadowSession.Options meadowOptions, MeadowProbe meadowProbe, AccountLink account,
                          int accountPort, Path desktopPreferences) {
        this(check, meadowOptions, meadowProbe, account, accountPort, null, desktopPreferences);
    }

    /**
     * Configure the ordinary native modes with optional scoped account TLS.
     * @param check whether the automated preview is requested
     * @param meadowOptions optional explicit local demo
     * @param meadowProbe optional packaged acceptance instrumentation
     * @param account optional previously accepted personal connection
     * @param accountPort selected local account port, or zero when absent
     * @param accountTls exact fixed TLS scope for the account mode, if selected
     * @param desktopPreferences exact native preference path
     */
    private PreviewClient(boolean check, MeadowSession.Options meadowOptions, MeadowProbe meadowProbe, AccountLink account,
                          int accountPort, TlsAccountEndpoint accountTls, Path desktopPreferences) {
        super(new AppState[0]);
        this.check = check;
        this.meadowOptions = meadowOptions;
        this.meadowProbe = meadowProbe;
        this.account = account;
        this.accountPort = accountPort;
        this.accountTls = accountTls;
        this.desktopPreferences = desktopPreferences;
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle(meadowOptions == null ? "JAdventure V2" : "JAdventure V2 - " + meadowOptions.profile());
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setDisplayScaleMode(AppSettings.DISPLAY_SCALE_DPI_AWARE);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        config.setGammaCorrection(false);
        config.setFrameRate(60);
        config.setResolution(960, 600);
        config.setResizable(true);
        setSettings(config);
    }

    /**
     * Start the local game window and report a native display or renderer failure to the launcher.
     * @param args preview, check, meadow, account, or protected account with its selected certificate
     * @throws java.io.IOException if the selected private certificate cannot be loaded
     */
    public static void main(String[] args) throws java.io.IOException {
        if (System.getProperty("os.name").startsWith("Linux") && !linuxDisplayAvailable()) {
            System.exit(2);
        }
        boolean check = args.length == 1 && "--check".equals(args[0]);
        PreviewClient application;
        if (args.length == 3 && "--account".equals(args[0])) {
            int port = DesktopPreferences.port(args[1]);
            if (port == 0) {
                throw new IllegalArgumentException("Expected a valid local account port");
            }
            application = new PreviewClient(false, null, null, null, port, Path.of(args[2]));
        } else if (args.length == 5 && "--account-tls".equals(args[0])) {
            var endpoint = TlsAccountEndpoint.open(args[1], Integer.parseInt(args[2]), Path.of(args[3]));
            application = new PreviewClient(false, null, null, null, endpoint.port(), endpoint, Path.of(args[4]));
        } else if ((args.length == 3 || args.length == 4) && "--meadow".equals(args[0])) {
            var options = new MeadowSession.Options(args[1], Integer.parseInt(args[2]));
            var probe = args.length == 4 ? new MeadowProbe(Path.of(args[3])) : null;
            application = new PreviewClient(false, options, probe, null, 0, null);
        } else if (args.length == 0 || check) {
            application = new PreviewClient(check, null, null, null, 0, null);
        } else {
            throw new IllegalArgumentException("Use --check, --meadow, --account or --account-tls HOST PORT CERT PROFILE");
        }
        application.start();
        int status = application.exit.join();
        if (status != 0) {
            System.exit(status);
        }
    }

    /**
     * Check the selected SDL video backend before jME creates its native event loop.
     * @return whether the process can use an X11 or Wayland display
     */
    private static boolean linuxDisplayAvailable() {
        if (!org.lwjgl.sdl.SDLInit.SDL_InitSubSystem(org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO)) {
            System.err.println("Cannot open an X11 or Wayland display: " + org.lwjgl.sdl.SDLError.SDL_GetError());
            return false;
        }
        try {
            String driver = SDL_GetCurrentVideoDriver();
            if ("x11".equals(driver) || "wayland".equals(driver)) {
                return true;
            }
            System.err.println("Cannot open an X11 or Wayland display. SDL selected " + driver + ".");
            return false;
        } finally {
            org.lwjgl.sdl.SDLInit.SDL_QuitSubSystem(org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO);
        }
    }

    /**
     * Open the V1-derived window around an already admitted personal account connection.
     * @param account authorized connection reserved for this window
     */
    static void openPersonal(AccountLink account) {
        new PreviewClient(false, null, null, account, 0, null).start();
    }

    /**
     * Register the scene and the single SDL event route once the context is ready.
     */
    @Override
    public void simpleInitApp() {
        desktop = (LwjglWindow) context;
        if (accountPort > 0) {
            setDisplayFps(false);
            setDisplayStatView(false);
            viewPort.setBackgroundColor(new ColorRGBA(.066f, .10f, .105f, 1));
            nativeDesktop = new NativeDesktop(assetManager, guiNode, rootNode, renderManager, camera,
                    desktop.getWindowHandle(), accountPort, accountTls, desktopPreferences);
            nativeDesktop.update(0, cam);
            desktop.registerSdlEventListener(this::receive);
            return;
        }
        if (account != null) {
            viewPort.setBackgroundColor(new ColorRGBA(.075f, .09f, .11f, 1));
            personal = new AccountDesktopView(account, rootNode, assetManager, camera);
            updateCamera();
            desktop.registerSdlEventListener(this::receive);
            return;
        }
        viewPort.setBackgroundColor(new ColorRGBA(.42f, .62f, .74f, 1));
        if (meadowOptions != null) {
            meadow = new MeadowSession(meadowOptions, rootNode, assetManager, camera);
            updateCamera();
            desktop.registerSdlEventListener(this::receive);
            return;
        }
        try {
            PreviewFrame.apply(PreviewFrame.example(), camera);
        } catch (InvalidProtocolBufferException invalid) {
            throw new IllegalStateException("Cannot decode the packaged preview", invalid);
        }
        var landscape = new Node("Drachenwiese");
        scene = new MeadowScene(landscape, assetManager);
        landscape.setLocalTranslation((float) camera.centre().x(), 0, (float) -camera.centre().y());
        rootNode.attachChild(landscape);
        updateCamera();
        desktop.registerSdlEventListener(this::receive);
        if (check) {
            initialCentre = camera.centre();
            enqueueDrag();
        }
    }

    /**
     * Advance the scene and apply the camera to the current viewport.
     * @param seconds elapsed time in seconds
     */
    @Override
    public void simpleUpdate(float seconds) {
        if (nativeDesktop != null) {
            nativeDesktop.update(seconds, cam);
            dragging = dragging && nativeDesktop.allowsCameraDrag();
            return;
        }
        if (personal != null) {
            title(personal.update(System.nanoTime()));
            personal.animate(seconds);
            updateCamera();
            return;
        }
        if (meadow != null) {
            title(meadow.update());
            if (meadowProbe != null) {
                meadowProbe.input(this::meadowInput);
            }
            updateCamera();
            if (meadow.done()) {
                if (meadowProbe != null) {
                    meadowProbe.observe(meadow.observation());
                }
                stop();
            }
            return;
        }
        if (check && initialFrustum == null && camera.centre().x() >= initialCentre.x()) {
            throw new IllegalStateException("SDL startup drag did not move the camera before the first update");
        }
        updateCamera();
        scene.update(seconds);
    }

    /**
     * Update the title only when its confirmed status changed.
     * @param title public status text
     */
    private void title(String title) {
        if (!title.equals(meadowTitle)) {
            SDL_SetWindowTitle(desktop.getWindowHandle(), title);
            meadowTitle = title;
        }
    }

    /** Keep the projection ready for pointer input from the moment the window opens. */
    private void updateCamera() {
        int width = cam.getWidth();
        int height = cam.getHeight();
        camera.layout(width, height, new CameraRig.Viewport(0, 0, width, height));
        camera.apply(cam, width, height);
    }

    /** Enqueue a right-button drag before the first update can lay out the camera. */
    private void enqueueDrag() {
        try (var event = SDL_Event.calloc()) {
            event.type(SDL_EVENT_MOUSE_BUTTON_DOWN);
            event.button().windowID(desktop.getWindowId()).button((byte) SDL_BUTTON_RIGHT).down(true);
            enqueue(event);
            event.type(SDL_EVENT_MOUSE_MOTION);
            event.motion().windowID(desktop.getWindowId()).xrel(40);
            enqueue(event);
            event.type(SDL_EVENT_MOUSE_BUTTON_UP);
            event.button().windowID(desktop.getWindowId()).button((byte) SDL_BUTTON_RIGHT).down(false);
            enqueue(event);
        }
    }

    /**
     * Deliver a probe event to the native SDL queue.
     * @param event probe input
     * @throws IllegalStateException if SDL rejects the input
     */
    private static void enqueue(SDL_Event event) {
        if (!SDL_PushEvent(event)) {
            throw new IllegalStateException("SDL rejected the preview check input");
        }
    }

    /**
     * During the smoke test enqueue a real SDL input event and verify its projection change.
     * @param renderManager current render manager
     */
    @Override
    public void simpleRender(RenderManager renderManager) {
        if (meadowProbe != null) {
            meadowProbe.observe(meadow.observation());
        }
        if (!check) {
            return;
        }
        if (initialFrustum == null) {
            initialFrustum = cam.getFrustumRight();
            try (var event = SDL_Event.calloc()) {
                event.type(SDL_EVENT_MOUSE_WHEEL);
                event.wheel().windowID(desktop.getWindowId()).y(1);
                enqueue(event);
            }
        } else if (camera.percent() == 110 && cam.getFrustumRight() < initialFrustum) {
            System.out.printf("CLIENT_WINDOW_OK %dx%d zoom=%d%n", cam.getWidth(), cam.getHeight(), camera.percent());
            stop();
        }
    }

    /**
     * Use the V1 input conventions for camera controls.
     * @param event borrowed SDL input event
     */
    private void receive(SDL_Event event) {
        switch (event.type()) {
            case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                if (nativeDesktop != null) {
                    var scale = desktop.getMouseInputScale(null);
                    boolean left = event.button().button() == SDL_BUTTON_LEFT;
                    float x = event.button().x() * scale.x;
                    float y = event.button().y() * scale.y;
                    boolean consumed = event.type() == SDL_EVENT_MOUSE_BUTTON_DOWN
                            ? nativeDesktop.press(x, y, left) : left && nativeDesktop.releaseTool(x, y);
                    if (consumed) {
                        dragging = false;
                        return;
                    }
                }
                if (event.button().button() == SDL_BUTTON_RIGHT) {
                    if (event.type() == SDL_EVENT_MOUSE_BUTTON_DOWN) {
                        dragging = true;
                        rightMoved = false;
                        rightDx = 0;
                        rightDy = 0;
                    } else {
                        if (nativeDesktop != null && dragging && !rightMoved) {
                            var scale = desktop.getMouseInputScale(null);
                            nativeDesktop.secondaryTap(event.button().x() * scale.x, event.button().y() * scale.y);
                        }
                        dragging = false;
                    }
                } else if ((personal != null || meadow != null) && event.button().button() == SDL_BUTTON_LEFT
                        && event.type() == SDL_EVENT_MOUSE_BUTTON_DOWN) {
                    var scale = desktop.getMouseInputScale(null);
                    if (personal != null) {
                        personal.click(event.button().x() * scale.x, event.button().y() * scale.y);
                    } else {
                        meadow.click(event.button().x() * scale.x, event.button().y() * scale.y);
                    }
                    if (meadowProbe != null) {
                        meadowProbe.dispatched("click");
                    }
                }
            }
            case SDL_EVENT_WINDOW_FOCUS_LOST -> {
                dragging = false;
                if (nativeDesktop != null) {
                    nativeDesktop.blur();
                }
            }
            case SDL_EVENT_TEXT_INPUT -> {
                if (nativeDesktop != null) {
                    nativeDesktop.input(event.text().textString());
                }
            }
            case SDL_EVENT_MOUSE_MOTION -> {
                if (nativeDesktop != null || dragging) {
                    var scale = desktop.getMouseInputScale(null);
                    if (nativeDesktop != null
                            && nativeDesktop.dragTool(event.motion().x() * scale.x, event.motion().y() * scale.y)) {
                        dragging = false;
                    } else if (dragging) {
                        panCamera(event.motion().xrel() * scale.x, event.motion().yrel() * scale.y);
                    }
                }
            }
            case SDL_EVENT_MOUSE_WHEEL -> {
                if (!dragging) {
                    var wheel = event.wheel();
                    var scale = desktop.getMouseInputScale(null);
                    double delta = wheel.direction() == SDL_MOUSEWHEEL_FLIPPED ? -wheel.y() : wheel.y();
                    float x = wheel.mouse_x() * scale.x;
                    float y = wheel.mouse_y() * scale.y;
                    if (nativeDesktop == null || !nativeDesktop.wheel(x, y, delta)) {
                        camera.zoom(delta, x, y);
                    }
                }
            }
            case SDL_EVENT_KEY_DOWN -> {
                if (nativeDesktop != null && nativeDesktop.key(event.key().key(), event.key().repeat())) {
                    dragging = dragging && nativeDesktop.allowsCameraDrag();
                    return;
                }
                if (event.key().key() == SDLK_HOME) {
                    camera.centrePlayer();
                } else if (event.key().key() == SDLK_ESCAPE) {
                    if (meadow == null || meadow.exit()) {
                        stop();
                    }
                } else if (personal != null && event.key().key() == SDLK_A && !event.key().repeat()) {
                    personal.approach();
                } else if (meadow != null && event.key().key() == SDLK_E && !event.key().repeat()) {
                    meadow.equip();
                }
            }
            default -> { }
        }
    }

    /**
     * Keep small native pointer jitter a tap, while preserving all movement once a drag begins.
     * @param dx relative horizontal motion in framebuffer pixels
     * @param dy relative vertical motion in framebuffer pixels
     */
    private void panCamera(float dx, float dy) {
        if (nativeDesktop == null || rightMoved) {
            camera.drag(dx, dy);
        } else {
            rightDx += dx;
            rightDy += dy;
            if (Math.hypot(rightDx, rightDy) >= 3) {
                rightMoved = true;
                camera.drag(rightDx, rightDy);
            }
        }
    }

    /**
     * Translate a packaged acceptance command to the same native events as pointer and keyboard input.
     * @param command click with world coordinates, equip, or leave
     */
    private void meadowInput(String[] command) {
        try (var event = SDL_Event.calloc()) {
            switch (command[0]) {
                case "click" -> {
                    var point = camera.screen(Double.parseDouble(command[1]), Double.parseDouble(command[2]), 0);
                    var scale = desktop.getMouseInputScale(null);
                    event.type(SDL_EVENT_MOUSE_BUTTON_DOWN);
                    event.button().windowID(desktop.getWindowId()).button((byte) SDL_BUTTON_LEFT).down(true)
                            .x((float) (point.x() / scale.x)).y((float) (point.y() / scale.y));
                }
                case "equip", "leave" -> {
                    event.type(SDL_EVENT_KEY_DOWN);
                    event.key().windowID(desktop.getWindowId()).down(true)
                            .key("equip".equals(command[0]) ? SDLK_E : SDLK_ESCAPE);
                }
                default -> throw new IllegalArgumentException("Unknown meadow probe command");
            }
            enqueue(event);
        }
    }

    /**
     * Preserve the jME diagnostic and report failure even if native initialization could not open a window.
     * @param message engine diagnostic at the point of failure
     * @param cause original failure when one is available
     */
    @Override
    public void handleError(String message, Throwable cause) {
        failed = true;
        try {
            super.handleError(message, cause);
        } finally {
            exit.complete(2);
        }
    }

    /** Release the network connection and report the result of closing the native window. */
    @Override
    public void destroy() {
        try {
            if (nativeDesktop != null) {
                nativeDesktop.close();
            }
            if (personal != null) {
                personal.close();
            }
            if (meadow != null) {
                meadow.close();
            }
            super.destroy();
        } finally {
            exit.complete(failed ? 2 : 0);
        }
    }

    /**
     * Default GUI font is unnecessary for the preview.
     * @return no font
     */
    @Override
    protected BitmapFont loadGuiFont() {
        return null;
    }
}
