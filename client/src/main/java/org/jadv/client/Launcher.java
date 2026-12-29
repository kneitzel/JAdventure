package org.jadv.client;

import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.RenderManager;
import com.jme3.system.AppSettings;
import com.jme3.system.lwjgl.LwjglWindow;
import java.nio.file.Path;
import org.jadv.client.account.AccountView;
import org.jadv.client.account.HumanPreview;
import org.jadv.client.account.PreviewAccount;
import org.jadv.client.meadow.MeadowPanel;
import org.jadv.client.menu.MenuView;
import org.jadv.client.menu.Overlay;
import org.jadv.client.menu.PromptView;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.render.asset.ModelNotice;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.quality.AdaptiveGraphics;
import org.jadv.client.render.quality.AnimationQuality;
import org.jadv.client.render.quality.GpuFrames;
import org.jadv.client.render.quality.GraphicsSamples;
import org.jadv.client.render.quality.ModelQuality;
import org.jadv.client.render.scene.MeadowScene;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.window.GameWindow;
import org.jadv.client.window.LayoutPrompt;
import org.jadv.client.wizard.WizardWindow;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.DeskView;
import org.jadv.client.workspace.tools.Tools;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.Platform;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyboardFocus;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Single entry point for the desktop game. The SDL listener owns all menu input. */
public final class Launcher extends SimpleApplication {
    /** General desktop failure exposed by the package. */
    static final int WINDOW_ERROR = 4;
    /** Distinguish a missing native display in the private game subprocess. */
    static final int DISPLAY_UNAVAILABLE = 5;
    /** Lets the owning package process handle the missing-display diagnosis. */
    static final String PACKAGE_CHILD = "jadventure.package.child";
    /** Localised terminal and package-log diagnosis for the SDL display failure. */
    static final String DISPLAY_MESSAGE = "Keine grafische Sitzung erreichbar. JAdventure benötigt eine aktive "
            + "X11- oder Wayland-Anzeige (DISPLAY / WAYLAND_DISPLAY).";
    /** Initial selection and window policy. */
    private final StartMenu.Options options;
    private final PreviewAccount editorPreview;
    private AccountSession editorSession;
    /** Local navigation state. */
    private final StartMenu menu;
    /** Active SDL window identifier. */
    private int window;
    /** Background outside the meadow geometry. */
    private static final ColorRGBA SKY = new ColorRGBA(.42f, .77f, .87f, 1);
    /** No unobserved ground behind translucent tools during a visit. */
    private static final ColorRGBA DARK = ColorRGBA.fromRGBA255(15, 32, 42, 255);
    /** Introductory scene. */
    private MeadowScene scene;
    /** Window preferences, distinct from tool placement. */
    private final GameWindow display;
    /** Separate read-only inspection on the active game connection. */
    private final WizardWindow wizard;
    /** Saved limits and independent runtime quality for this window. */
    private final AdaptiveGraphics graphics = new AdaptiveGraphics(ModelQuality.read(ModelQuality.preference()),
            AnimationQuality.read(AnimationQuality.preference()), AdaptiveGraphics.read(AdaptiveGraphics.preference()));
    /** Functional timing windows, separate from gameplay and from native presentation. */
    private final GraphicsSamples graphicsSamples = new GraphicsSamples();
    /** Pool for asynchronous renderer timing queries, allocated for the active GL context. */
    private GpuFrames gpuFrames;
    /** Frame wall clock before CPU update and outside the previous frame's swap or cap wait. */
    private long frameStarted;
    /** Whether this frame represents eligible focused gameplay. */
    private boolean measureFrame;
    /** Desktop whose visible scene owns the current timing sequence. */
    private Desk graphicsDesk;
    /** Last graphics eligibility reason to show when there is no complete sample. */
    private String graphicsPause = "Laden oder Menü";
    /** Monotonic last time to repaint the diagnostic panel. */
    private long nextGraphicsReport;
    /** Number of prepared models at the last render. */
    private long modelLoads;
    /** Last observed hardware skinning mode for the optional dock. */
    private String skinning = "unbekannt";
    /** Drawn control surface. */
    private Overlay overlay;
    /** Present only while a profile is active. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private Desk desk;
    /** One initial direct entry after the first frame and any layout question. */
    private boolean direct;
    /** Account screen owns the input route while open. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private AccountView account;
    /** No local configuration or notice in ordinary game sessions. */
    private ModelNotice notice;
    /** Last model status, kept only while this process runs. */
    private java.util.List<String> modelStatus = java.util.List.of();
    /** Local character scene without world control. */
    private HumanPreview preview;
    /** Personal account view, withdrawn before any session transition. */
    private PersonalScene world;
    /** Local settings, owning input while visible. */
    private PromptView modal;
    /** Startup checks wait for the first complete frame. */
    private boolean ready;
    /** Only a coordinated pair can show an automatic question. */
    private boolean automatic;
    /** Current menu overlay. */
    private MenuView view;
    /** Only present during an explicit isolated startup check. */
    private StartCheck check;
    /** Last logical width. */
    private int width;
    /** Last logical height. */
    private int height;
    /** Last camera width. */
    private int pixelsX;
    /** Last camera height. */
    private int pixelsY;
    /** Row under the last left press, cleared on focus or page changes. */
    private int pressed = -1;
    /** The currently painted page. */
    private StartMenu.Page painted;
    /** The currently painted selection. */
    private int row;

    /** Prepare a desktop context without the engine's default shortcuts.
     * @param options validated launcher arguments
     */
    Launcher(StartMenu.Options options) {
        this(options,null);
    }

    private Launcher(StartMenu.Options options,PreviewAccount editorPreview) {
        super(new AppState[0]);
        this.options = options;
        this.editorPreview=editorPreview;
        menu = new StartMenu(options);
        direct = options.direct() && !options.check();
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle(editorPreview!=null?"JAdventure · Weltprobe":
                options.pair()?"JAdventure · "+menu.player():"JAdventure");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        display = new GameWindow(options.pair(), options.profile());
        wizard = new WizardWindow(display);
        display.configure(config);
        config.setDisplayScaleMode(AppSettings.DISPLAY_SCALE_DPI_AWARE);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        config.setGammaCorrection(false);
        config.setFrameRate(AdaptiveGraphics.TARGET);
        setSettings(config);
    }

    /** Validate all options before opening a window.
     * @param args named options from the desktop launcher
     */
    public static void main(String[] args) {
        if (PreviewAccount.requested(args)) {
            try {
                var preview=PreviewAccount.read(args);
                new Launcher(preview.options(),preview).start();
            } catch (java.io.IOException | IllegalArgumentException error) {
                System.err.println("WORLD_PREVIEW_ERROR "+error.getMessage());
                System.exit(2);
            }
            return;
        }
        StartMenu.Options request;
        try {
            request = StartMenu.Options.parse(args);
            if (request.check() && !System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
                throw new IllegalArgumentException("Startprüfung nur im isolierten Profil ausführen.");
            }
        } catch (IllegalArgumentException ex) {
            System.err.println(ex.getMessage());
            System.exit(2);
            return;
        }
        new Launcher(request).start();
    }

    /** @return no default media */
    @Override
    protected BitmapFont loadGuiFont() {
        return null;
    }

    /** Attach the scene and register the sole input route. */
    @Override
    public void simpleInitApp() {
        var desktop = (LwjglWindow) context;
        window = desktop.getWindowId();
        display.opened(desktop.getWindowHandle());
        gpuFrames = new GpuFrames(renderManager.getRenderer());
        viewPort.setBackgroundColor(SKY);
        scene = new MeadowScene(rootNode, assetManager);
        overlay = new Overlay(assetManager);
        replaceModels(options.models());
        view = new MenuView(overlay);
        String group = System.getProperty("jadventure.pair.directory");
        automatic = !options.pair() || group != null && !group.isBlank();
        modal = new PromptView(new LayoutPrompt(Path.of(System.getProperty("user.home")),
                options.pair() && automatic ? Path.of(group) : null));
        guiNode.attachChild(overlay.getPanel());
        if (options.models() != null) {
            notice = new ModelNotice(assetManager, guiNode);
            notice.display(modelStatus);
        }
        if (options.check()) check = new StartCheck(window, options);
        desktop.registerSdlEventListener(this::receive);
    }

    /** Replace only render resources. The current connection and confirmed world stay with their owners.
     * @param folder explicit selection, null for the packaged models
     */
    private void replaceModels(Path folder) {
        var models = Models.open(assetManager, folder);
        preview = preview == null ? new HumanPreview(models, renderManager) : preview.replace(models);
        if (world != null) world.close();
        world = new PersonalScene(models, renderManager);
        world.quality(graphics.model());
        world.animationQuality(graphics.animation());
        pauseGraphics("Laden oder Menü");
        modelStatus = models.notices();
        if (notice != null) notice.display(modelStatus);
    }

    /** Local controls are available only in the explicitly enabled window.
     * @param event borrowed SDL input
     * @return whether the event belonged to the local model controls
     */
    private boolean models(SDL_Event event) {
        if (event.type() == SDL_EVENT_MOUSE_BUTTON_DOWN) {
            return notice.dismiss(event.button().x(), event.button().y());
        }
        if (event.type() != SDL_EVENT_KEY_DOWN
                || (event.key().mod() & (SDL_KMOD_CTRL | SDL_KMOD_SHIFT | SDL_KMOD_ALT | SDL_KMOD_GUI)) != 0) return false;
        int key = event.key().key();
        if (key != SDLK_F6 && key != SDLK_F7 && key != SDLK_F8) return false;
        if (!event.key().repeat()) {
            if (key == SDLK_F6) notice.toggle(modelStatus);
            else replaceModels(key == SDLK_F7 ? null : options.models());
        }
        return true;
    }

    /** Route a complete click or a non-repeating key press.
     * @param event borrowed SDL event
     */
    private void receive(SDL_Event event) {
        if (wizard.owns(event.window().windowID())) {
            wizard.receive(event, account);
            return;
        }
        if (event.window().windowID() != window || (check != null && !check.owns(event))) return;
        if (event.type() == SDL_EVENT_WINDOW_FOCUS_LOST || event.type() == SDL_EVENT_WINDOW_MINIMIZED
                || event.type() == SDL_EVENT_WINDOW_OCCLUDED || event.type() == SDL_EVENT_WINDOW_HIDDEN) {
            pauseGraphics("Fenster im Hintergrund");
        }
        if (!ready) return;
        if ((account == null || !account.editing()) && event.type() == SDL_EVENT_KEY_DOWN && event.key().key() == SDLK_RETURN
                && (event.key().mod() & SDL_KMOD_ALT) != 0) {
            if (!event.key().repeat()) toggle();
            return;
        }
        if (modal.getPrompt().active()) {
            dialog(event);
            return;
        }
        if (direct) return;
        if (notice != null && (account == null || !account.composing() && !account.editing()) && models(event)) return;
        if (account != null) {
            if (account.getDesk() != null) {
                if (!account.editing() && event.type() == SDL_EVENT_KEY_DOWN && event.key().key() == SDLK_F10
                        && SDL_GetKeyboardFocus() == ((LwjglWindow) context).getWindowHandle()
                        && (event.key().mod() & (SDL_KMOD_SHIFT | SDL_KMOD_CTRL | SDL_KMOD_ALT | SDL_KMOD_GUI)) == 0) {
                    if (!event.key().repeat()) wizard.toggle(account);
                } else workspace(event);
            } else if (account.receive(event)) {
                world.hide();
                preview.hide();
                account.close();
                account = null;
                menu.back();
                painted = null;
                resize();
            }
            return;
        }
        if (desk != null) {
            workspace(event);
            return;
        }
        switch (event.type()) {
            case SDL_EVENT_WINDOW_FOCUS_LOST -> pressed = -1;
            case SDL_EVENT_KEY_DOWN -> {
                if (event.key().repeat()) return;
                pressed = -1;
                switch (event.key().key()) {
                    case SDLK_UP -> menu.move(-1);
                    case SDLK_DOWN -> menu.move(1);
                    case SDLK_TAB -> menu.move((event.key().mod() & SDL_KMOD_SHIFT) == 0 ? 1 : -1);
                    case SDLK_RETURN, SDLK_KP_ENTER -> openChoice();
                    case SDLK_ESCAPE -> menu.back();
                    default -> { }
                }
            }
            case SDL_EVENT_MOUSE_MOTION -> {
                var motion = event.motion();
                menu.hover(view.hit(motion.x(), motion.y(), menu.getPage().getChoices().size()));
            }
            case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                var button = event.button();
                if (button.button() != 1) return;
                int hit = view.hit(button.x(), button.y(), menu.getPage().getChoices().size());
                if (event.type() == SDL_EVENT_MOUSE_BUTTON_DOWN) {
                    pressed = hit;
                    menu.hover(hit);
                } else {
                    if (hit >= 0 && hit == pressed) {
                        menu.hover(hit);
                        openChoice();
                    }
                    pressed = -1;
                }
            }
            default -> { }
        }
        navigate();
    }

    /** Apply a completed menu selection, including an explicit profile on launch. */
    private void navigate() {
        direct = false;
        if (menu.getPage() == StartMenu.Page.ACCOUNT) {
            account = new AccountView(((LwjglWindow) context).getWindowHandle(), new AccountSession(options.certificate()), options);
            resize();
        } else if (menu.getPage() == StartMenu.Page.MEADOW) {
            desk = new Desk(Tools.local(menu.player()), menu.player());
            if (!options.check() || Boolean.getBoolean("jadventure.check.liveLocal"))
                desk.showMeadow(new MeadowPanel(menu.player(), options));
            resize();
        } else if (menu.getPage() == StartMenu.Page.EXIT) {
            if (check != null) check.finish();
            stop();
        }
    }

    /** Open the selected start page or the local settings dialog. */
    private void openChoice() {
        if (menu.enter()) settings();
    }

    /** Display local settings above the current screen. */
    private void settings() {
        if (account != null) account.cancel();
        if (desk != null) desk.cancel();
        modal.getPrompt().settings();
        resize();
    }

    /** Consume dialog events before any menu or world command.
     * @param event borrowed SDL input
     */
    private void dialog(SDL_Event event) {
        switch (event.type()) {
            case SDL_EVENT_WINDOW_FOCUS_LOST -> modal.cancel();
            case SDL_EVENT_KEY_DOWN -> {
                if (!event.key().repeat()) modal.key(event.key().key(), event.key().mod());
            }
            case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                var button = event.button();
                if (button.button() == 1) modal.pointer(button.x(), button.y(), button.down());
            }
            default -> { }
        }
        if (!modal.getPrompt().active()) {
            painted = null;
            resize();
        }
    }

    /** Change mode only after cancelling all pointer capture. */
    private void toggle() {
        pressed = -1;
        modal.cancel();
        if (account != null) account.cancel();
        if (desk != null) desk.cancel();
        if (wizard.requestClose()) display.toggle();
    }

    /** Dispatch only to the current view.
     * @param event borrowed SDL input
     */
    private void workspace(SDL_Event event) {
        Tools.Action action = account == null ? desk.getInput().receive(event, width, height) : account.workspace(event);
        switch (action) {
            case LEAVE -> {
                leave();
                menu.back();
                resize();
            }
            case FULLSCREEN -> toggle();
            case WIZARD -> {
                if (account != null) wizard.toggle(account);
            }
            case LEGACY -> settings();
            case MODEL_QUALITY -> modelQuality();
            case ANIMATION_QUALITY -> animationQuality();
            case GRAPHICS_AUTO -> graphicsAuto();
            case SMALLER, LARGER -> {
                display.scale(Math.clamp(display.scale() + (action == Tools.Action.LARGER ? 25 : -25), 75, 200));
                resize();
            }
            default -> { }
        }
    }

    /** Apply and save the next manual model ceiling. */
    private void modelQuality() {
        var next = graphics.modelLimit().next();
        graphics.select(next, graphics.animationLimit(), graphics.automatic());
        pauseGraphics("Aufwärmen");
        try {
            next.save(ModelQuality.preference());
        } catch (java.io.IOException failure) {
            System.err.println("Modellqualität konnte nicht gespeichert werden.");
        }
    }

    /** Apply and save the next manual animation ceiling. */
    private void animationQuality() {
        var next = graphics.animationLimit().next();
        graphics.select(graphics.modelLimit(), next, graphics.automatic());
        pauseGraphics("Aufwärmen");
        try {
            next.save(AnimationQuality.preference());
        } catch (java.io.IOException failure) {
            System.err.println("Animationsqualität konnte nicht gespeichert werden.");
        }
    }

    /** Persist only a deliberate toggle and restore the selected fixed tiers immediately. */
    private void graphicsAuto() {
        var enabled = !graphics.automatic();
        graphics.select(graphics.modelLimit(), graphics.animationLimit(), enabled);
        pauseGraphics("Aufwärmen");
        try {
            AdaptiveGraphics.save(AdaptiveGraphics.preference(), enabled);
        } catch (java.io.IOException failure) {
            System.err.println("Grafikautomatik konnte nicht gespeichert werden.");
        }
    }

    /** Start a clean measurement interval when the usable render scope changes.
     * @param reason neutral diagnostic message
     */
    private void pauseGraphics(String reason) {
        graphics.pause(reason);
        graphicsSamples.reset();
        if (gpuFrames != null) gpuFrames.reset();
        graphicsPause = reason;
        skinning = "unbekannt";
        nextGraphicsReport = 0;
    }

    /** Decide eligibility after loading and drawing the current authorised scene.
     * @param activeDesk current world tools or null in menus
     * @param eligible whether tracking or diagnostics is enabled for this desk
     */
    private void measureGraphics(Desk activeDesk, boolean eligible) {
        if (graphicsDesk != activeDesk) {
            graphicsDesk = activeDesk;
            pauseGraphics("Laden oder Menü");
        }
        boolean loading = modelLoads != world.loads();
        modelLoads = world.loads();
        String pause = !eligible ? "Manuell" : !display.foreground() ? "Fenster im Hintergrund"
                : loading || !world.visible() || modal.getPrompt().active() ? "Laden, Menü oder Netzpause" : "";
        if (!graphicsPause.equals(pause)) {
            pauseGraphics(pause.isEmpty() ? "Aufwärmen" : pause);
            graphicsPause = pause;
        }
        if (!pause.isEmpty()) return;
        measureFrame = true;
        if (!gpuFrames.start(System.nanoTime(), graphicsSamples)) graphics.pause("GPU-Messung neu begonnen");
    }

    /** Use only completed render-thread callbacks. Window swap and display times are unavailable. */
    private void completeGraphics() {
        gpuFrames.end();
        if (!measureFrame) return;
        long now = System.nanoTime();
        var times = graphicsSamples.render(now, now - frameStarted, world.poseNanos());
        if (times != null) {
            graphics.accept(times);
            if (graphicsDesk != null && graphicsDesk.active(Tools.Tool.GRAPHICS)) skinning = world.skinning();
        }
    }

    /** Close all tools together without carrying pending gestures into a different session. */
    private void leave() {
        if (desk == null) return;
        desk.cancel();
        if (!desk.getTools().save()) System.err.println("Anordnung konnte nicht gespeichert werden.");
        if (desk.meadow() != null) {
            desk.meadow().close();
            world.hide();
        }
        desk = null;
        painted = null;
    }

    /** Reposition the GUI without changing the camera scale or target. */
    private void resize() {
        if (width <= 0 || height <= 0) return;
        var gui = guiViewPort.getCamera();
        if (modal.getPrompt().active()) {
            modal.resize(overlay, width, height, gui.getWidth(), gui.getHeight());
        } else if (account != null) {
            account.resize(overlay, width, height, gui.getWidth(), gui.getHeight(), display.scale());
        } else if (desk == null) {
            view.resize(width, height, gui.getWidth(), gui.getHeight());
            MeadowScene.frame(cam, 0, 1, 0, 1);
        } else {
            desk.layout(width, height, display.scale());
            overlay.getPanel().setLocalScale(gui.getWidth(), gui.getHeight(), 1);
            overlay.getPanel().setLocalTranslation(0, 0, 0);
        }
    }

    /** Recompute the world rectangle only when the toolbox changes. */
    private void drawWorkspace() {
        if (desk.meadow() != null) {
            desk.meadow().display(desk, world, pixelsX, pixelsY);
            world.update();
        }
        if (!desk.dirty()) return;
        var box = desk.getTools().world();
        float w = desk.width();
        float h = desk.height() + Desk.BAR;
        MeadowScene.frame(cam, box.x() / w, (box.x() + box.width()) / w,
                1 - (Desk.BAR + box.y() + box.height()) / h, 1 - (Desk.BAR + box.y()) / h);
        overlay.draw(desk.width(), desk.height() + Desk.BAR, new DeskView(desk)::draw);
        desk.painted();
    }

    /** Redraw labels only when the selection changes. Reframe on logical or pixel resizes.
     * @param tpf frame time in seconds
     */
    @Override
    public void simpleUpdate(float tpf) {
        frameStarted = System.nanoTime();
        measureFrame = false;
        display.update();
        if (ready && direct && !modal.getPrompt().active()) {
            menu.enter();
            menu.enter();
            navigate();
        }
        if (account != null) account.tick();
        if (editorPreview!=null && ready) {
            if (editorSession==null) {
                editorSession=new AccountSession();
                account=new AccountView(((LwjglWindow)context).getWindowHandle(),editorSession,options);
                resize();
            }
            try {
                editorPreview.advance(editorSession);
            } catch (java.io.IOException error) {
                System.err.println("WORLD_PREVIEW_ERROR "+error.getMessage());
                stop();
                return;
            }
        }
        var activeDesk = account == null ? desk : account.getDesk();
        if (activeDesk != null) {
            activeDesk.modelQuality(graphics.modelLimit());
            activeDesk.animationQuality(graphics.animationLimit());
            activeDesk.graphicsAuto(graphics.automatic());
        }
        boolean diagnosis = activeDesk != null && activeDesk.active(Tools.Tool.GRAPHICS);
        boolean eligible = activeDesk != null && (graphics.automatic() || diagnosis);
        if (diagnosis && (nextGraphicsReport == 0 || frameStarted - nextGraphicsReport >= 0)) {
            activeDesk.diagnostics(graphics.report(skinning));
            nextGraphicsReport = frameStarted + 250_000_000;
        }
        world.quality(graphics.model());
        world.animationQuality(graphics.animation());
        world.measure(eligible, diagnosis);
        wizard.update(account, System.nanoTime());
        if (desk != null && desk.meadow() != null) desk.meadow().tick();
        var current = context.getSettings();
        int w = current.getWindowWidth();
        int h = current.getWindowHeight();
        if (w <= 0 || h <= 0 || cam.getWidth() <= 0 || cam.getHeight() <= 0) {
            world.hide();
            preview.hide();
            overlay.getPanel().setCullHint(com.jme3.scene.Spatial.CullHint.Always);
            measureGraphics(activeDesk, eligible);
            return;
        }
        overlay.getPanel().setCullHint(com.jme3.scene.Spatial.CullHint.Inherit);
        if (width != w || height != h || pixelsX != cam.getWidth() || pixelsY != cam.getHeight()) {
            width = w;
            height = h;
            pixelsX = cam.getWidth();
            pixelsY = cam.getHeight();
            pressed = -1;
            resize();
            pauseGraphics("Fenster verändert");
        }
        if (notice != null) notice.place(width, height, pixelsX, pixelsY, modal.getPrompt().active());
        boolean visiting = account != null && account.getDesk() != null || desk != null && desk.meadow() != null;
        rootNode.setCullHint(visiting ? com.jme3.scene.Spatial.CullHint.Always : com.jme3.scene.Spatial.CullHint.Inherit);
        viewPort.setBackgroundColor(visiting ? DARK : SKY);
        if (modal.getPrompt().active()) {
            world.hide();
            preview.hide();
            modal.display(overlay);
        }
        else if (account != null) {
            account.display(overlay, preview, world);
            world.update();
            preview.update(tpf);
        }
        else if (desk != null) drawWorkspace();
        else if (painted != menu.getPage() || row != menu.getSelection()) {
            view.draw(menu);
            painted = menu.getPage();
            row = menu.getSelection();
        }
        scene.update(tpf);
        measureGraphics(activeDesk, eligible);
    }

    /** Exercise the live menu when requested.
     * @param manager current render manager
     */
    @Override
    public void simpleRender(RenderManager manager) {
        world.rendered();
        completeGraphics();
        wizard.render(account);
        if (!ready && painted != null) {
            ready = true;
            if (automatic && editorPreview==null) modal.getPrompt().started();
            if (modal.getPrompt().active()) resize();
            return;
        }
        if (check != null && modal.getPrompt().active()) {
            if (!modal.dirty()) check.question(modal.getPrompt());
            return;
        }
        if (check != null && menu.getPage() != StartMenu.Page.EXIT) {
            check.frame(menu, width, height, desk, display, account);
        }
    }

    /** Keep failures visible to the launcher, without opening a second GUI.
     * @param message engine diagnostic
     * @param cause original cause
     */
    @Override
    public void handleError(String message, Throwable cause) {
        boolean unavailable = displayUnavailable(Platform.get() == Platform.LINUX, message, cause);
        boolean reportInPackage = unavailable && Boolean.getBoolean(PACKAGE_CHILD);
        if (!reportInPackage)
            System.err.println(unavailable ? DISPLAY_MESSAGE : "JAdventure konnte das Spielfenster nicht ausführen.");
        if (options.check() && cause != null) cause.printStackTrace();
        System.exit(reportInPackage ? DISPLAY_UNAVAILABLE : WINDOW_ERROR);
    }

    /** Diagnose the SDL initialisation failure reported during native display creation.
     * @param linux whether this is the Linux launcher
     * @param message engine failure stage
     * @param cause original SDL initialisation error, if any
     * @return whether SDL failed to initialise the configured display backends
     */
    static boolean displayUnavailable(boolean linux, String message, Throwable cause) {
        return linux && "Failed to create display".equals(message) && cause instanceof IllegalStateException
                && cause.getMessage() != null && cause.getMessage().startsWith("Unable to initialize SDL video subsystem:");
    }

    /** Confirm shutdown only after engine cleanup. */
    @Override
    public void destroy() {
        wizard.close();
        if (account != null) account.close();
        leave();
        if (world != null) world.close();
        if (preview != null) preview.close();
        if (modal != null) modal.getPrompt().dismiss();
        display.close();
        super.destroy();
        if (check != null) System.out.println("START_CLOSED");
    }
}
