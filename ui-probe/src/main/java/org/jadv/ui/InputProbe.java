package org.jadv.ui;

import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.AppSettings;
import com.jme3.system.lwjgl.LwjglWindow;
import com.simsilica.lemur.GuiGlobals;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeyboard.*;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLVideo.*;

/** Real SDL queue and scaled framebuffer probe alongside JADV-37, JADV-83, JADV-86 and JADV-88. */
public final class InputProbe extends SimpleApplication {
    /** Number of rendered assertion groups before the inventory sequence. */
    private static final int FIELD_STEPS = 11;
    /** One candidate per JVM. */
    private final String candidate;
    /** Explicitly enabled physical keyboard test. */
    private final boolean manual;
    /** Content in logical UI units. */
    private final Node surface = new Node("test");
    /** Shared input route for automated and manual runs. */
    private Surface ui;
    /** Process-local synthetic event source. */
    private Events events;
    /** SDL window pointer. */
    private long handle;
    /** Current width in window units. */
    private int width;
    /** Current height in window units. */
    private int height;
    /** Wait several frames between groups of events. */
    private int frames;
    /** Current assertion group. */
    private int step;

    /** Use the desktop OpenGL path without game controls or profile loading.
     * @param candidate Lemur or Nifty
     * @param manual accept physical test input
     */
    private InputProbe(String candidate, boolean manual) {
        super(new AppState[0]);
        this.candidate = candidate;
        this.manual = manual;
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · " + candidate);
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        config.setWindowSize(520, 320);
        config.setDisplayScaleMode(AppSettings.DISPLAY_SCALE_DPI_AWARE);
        config.setResizable(true);
        // The SDL listener owns Escape. jME's default mapping would close the application.
        config.setUseInput(false);
        config.setAudioRenderer(null);
        config.setFrameRate(60);
        setSettings(config);
    }

    /** Start a single isolated window.
     * @param args candidate name, optionally followed by --manual
     */
    public static void main(String[] args) {
        new InputProbe(args[0], args.length == 2 && args[1].equals("--manual")).start();
    }

    /** @return no default media */
    @Override
    protected BitmapFont loadGuiFont() {
        return null;
    }

    /** Attach the SDL listener as the only input route with jME input disabled. */
    @Override
    public void simpleInitApp() {
        var window = (LwjglWindow) context;
        handle = window.getWindowHandle();
        SDL_SetWindowMinimumSize(handle, 520, 320);
        System.out.printf("%s driver=%s renderer=%s%n", candidate, SDL_GetCurrentVideoDriver(),
                GL11.glGetString(GL11.GL_RENDERER));
        if (candidate.equals("Lemur")) {
            GuiGlobals.setInstance(new Field.Styles(this));
        }
        guiNode.attachChild(surface);
        events = new Events(window.getWindowId());
        ui = new Surface(surface, assetManager, candidate.equals("Lemur"), window, manual);
        window.registerSdlEventListener(ui::accept);
    }

    /** Keep drawing and pointer coordinates aligned across pixel densities.
     * @param tpf frame time in seconds
     */
    @Override
    public void simpleUpdate(float tpf) {
        int w = context.getSettings().getWindowWidth();
        int h = context.getSettings().getWindowHeight();
        if (w != width || h != height) {
            width = w;
            height = h;
            ui.inventory.resize(width / 2, height / 2);
            System.out.printf("window=%dx%d pixels=%dx%d scale=200%%%n", width, height,
                    context.getFramebufferWidth(), context.getFramebufferHeight());
        }
        var camera = guiViewPort.getCamera();
        surface.setLocalTranslation(0, camera.getHeight(), 0);
        surface.setLocalScale(2f * camera.getWidth() / width, 2f * camera.getHeight() / height, 1);
        if (manual) {
            String[] names = {"Name", "Kennwort", "Chat", "Inventar", "Welt"};
            SDL_SetWindowTitle(handle, candidate + " · " + names[ui.owner] + " · Chat " + ui.submitted
                    + " · Bewegung " + ui.movements + " · Platz " + (ui.inventory.confirmed + 1));
        }
    }

    /** Assert against the real view and send the next input group after rendering.
     * @param manager active renderer
     * @throws AssertionError on an unexpected event count, step or result
     * @throws IllegalStateException if SDL rejects a test event
     */
    @Override
    public void simpleRender(RenderManager manager) {
        if (manual || ++frames % 5 != 0) {
            return;
        }
        require(events.sent == ui.received, "SDL event count");
        if (step < FIELD_STEPS) {
            fields();
        } else {
            inventory();
        }
        step++;
    }

    /** Exercise tab, IME preview, committed text, test buffer, mask and send.
     * @throws AssertionError on a field mismatch or invalid step
     * @throws IllegalStateException if SDL rejects a test event
     */
    private void fields() {
        int shortcut = System.getProperty("os.name").startsWith("Mac") ? SDL_KMOD_LGUI : SDL_KMOD_LCTRL;
        Field name = ui.fields[Surface.NAME];
        Field password = ui.fields[Surface.PASSWORD];
        Field chat = ui.fields[Surface.CHAT];
        switch (step) {
            case 0 -> {
                require(SDL_TextInputActive(handle), "text input start");
                for (int field = Surface.NAME; field <= Surface.CHAT; field++) {
                    int top = 2 * Surface.top(field);
                    require(ink(20, top - 20, 140, top) > 15 && wellBlue(field) > 20, "empty field and label");
                }
                require(focusOutline(Surface.NAME) && !focusOutline(Surface.PASSWORD)
                        && !focusOutline(Surface.CHAT), "initial focus outline");
                events.text(true, "Mira!");
            }
            case 1 -> {
                require(name.value().equals("Mira!") && fieldInk(Surface.NAME) == 880, "rendered ordinary name");
                events.key(SDLK_X, shortcut, false);
                events.key(SDLK_A, shortcut, false);
            }
            case 2 -> {
                require(name.selected() && wellBlue(Surface.NAME) - wellBlue(Surface.PASSWORD) > 40
                        && fieldInk(Surface.NAME) == 880, "visible name selection");
                events.key(SDLK_X, shortcut, false);
            }
            case 3 -> {
                require(name.value().isEmpty() && fieldInk(Surface.NAME) == 0
                        && ui.buffer.get().equals("Mira!"), "cut selection");
                events.key(SDLK_V, shortcut, false);
            }
            case 4 -> {
                require(name.value().equals("Mira!") && fieldInk(Surface.NAME) == 880, "paste cut name");
                events.key(SDLK_A, shortcut, false);
                events.text(true, "äöüß");
                events.key(SDLK_Q, SDL_KMOD_LCTRL | SDL_KMOD_RALT, false);
                events.text(true, "@");
                events.text(false, "é");
            }
            case 5 -> {
                require(name.value().equals("äöüß@") && ui.composition.getText().equals("é"), "preedit");
                events.text(true, "é");
                events.key(SDLK_A, shortcut, false);
                events.key(SDLK_C, shortcut, false);
                events.key(SDLK_TAB);
                events.text(false, "w");
                events.key(SDLK_TAB);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 36, 160);
            }
            case 6 -> {
                require(ui.owner == Surface.PASSWORD && password.value().isEmpty() && ui.composition.getText().equals("*"), "masked preview");
                require(focusOutline(Surface.PASSWORD) && !focusOutline(Surface.NAME), "password focus outline");
                require(ui.buffer.get().equals("äöüß@é"), "copy selection");
                events.key(SDLK_ESCAPE);
                events.text(true, "M12");
                events.key(SDLK_BACKSPACE);
                events.key(SDLK_A, shortcut, false);
                events.key(SDLK_C, shortcut, false);
                events.key(SDLK_X, shortcut, false);
                events.key(SDLK_TAB, SDL_KMOD_LSHIFT, false);
            }
            case 7 -> {
                require(ui.owner == Surface.NAME && password.value().equals("M1") && password.display().equals("**"), "password and reverse tab");
                require(ui.buffer.get().equals("äöüß@é"), "password copy and cut blocked");
                require(fieldInk(Surface.PASSWORD) == 352 && fieldInk(Surface.NAME) == 1536, "rendered mask and German name");
                require(!name.selected() && !password.selected(), "selection released on tab");
                events.text(true, "!");
                events.key(SDLK_TAB);
                events.key(SDLK_TAB);
                events.key(SDLK_W);
                events.text(true, "Hallo!");
            }
            case 8 -> {
                require(name.value().equals("äöüß@é!") && fieldInk(Surface.NAME) == 1632, "name survives focus return");
                require(chat.value().equals("Hallo!") && fieldInk(Surface.CHAT) == 1104, "rendered ordinary chat");
                require(focusOutline(Surface.CHAT) && !focusOutline(Surface.NAME), "chat focus outline");
                events.key(SDLK_A, shortcut, false);
                events.key(SDLK_V, shortcut, false);
                events.text(false, "é");
                events.key(SDLK_BACKSPACE);
                events.key(SDLK_RETURN);
            }
            case 9 -> {
                require(ui.owner == Surface.CHAT && ui.submitted == 0 && chat.value().equals("äöüß@é"), "paste, IME Enter");
                require(fieldInk(Surface.CHAT) == 1536, "rendered pasted text in chat");
                events.key(SDLK_ESCAPE);
                events.text(false, "é");
                events.text(true, "é");
                events.key(SDLK_RETURN);
                events.key(SDLK_RETURN, 0, true);
            }
            case 10 -> {
                require(ui.submitted == 1 && "äöüß@éé".equals(ui.message) && chat.value().isEmpty(), "chat exactly once");
                require(ui.movements == 0 && ui.clicks == 0, "chat isolation");
                require(fieldInk(Surface.CHAT) == 0 && focusOutline(Surface.CHAT), "rendered empty chat after send");
                System.out.println("FIELDS_OK labels focus selection ordinary-text mask tab copy cut paste erase umlauts AltGr preedit commit chat");
                events.key(SDLK_TAB);
                events.key(SDLK_RIGHT);
                events.key(SDLK_RETURN);
            }
            default -> throw new AssertionError("Field sequence");
        }
    }

    /** Exercise the same inventory and world controls before and after a native resize.
     * @throws AssertionError on an inventory mismatch or invalid step
     * @throws IllegalStateException if SDL rejects a test event
     */
    private void inventory() {
        var tool = ui.inventory;
        switch (step - FIELD_STEPS) {
            case 0 -> {
                require(ui.owner == Surface.TOOL && !SDL_TextInputActive(handle) && tool.confirmed == 1, "keyboard inventory");
                require(green(332, 110), "initial slot colour");
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 332, 110);
                events.pointer(SDL_EVENT_MOUSE_MOTION, 440, 110);
            }
            case 1 -> {
                require(tool.source == 0 && tool.selection == 0 && ui.clicks == 0, "pointer inventory");
                tool.confirmed = -1;
                events.key(SDLK_ESCAPE);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_UP, 440, 110);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 440, 110);
                events.focus(false);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_UP, 332, 110);
                events.focus(true);
            }
            case 2 -> {
                require(tool.source == -1 && tool.confirmed == -1, "Escape and focus cancellation");
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 332, 60);
                events.pointer(SDL_EVENT_MOUSE_MOTION, 292, 60);
            }
            case 3 -> {
                require(tool.left() == 140 && green(292, 110), "title move");
                events.key(SDLK_ESCAPE);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_UP, 292, 60);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 440, 110);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_UP, 332, 110);
            }
            case 4 -> {
                require(tool.left() == 160 && tool.confirmed == 0 && ui.clicks == 0, "title rollback and drop");
                require(SDL_SetWindowSize(handle, 740, 380), "resize request");
            }
            case 5 -> {
                if (width != 740 || height != 380) {
                    require(frames < 480, "resize timeout");
                    step--;
                    return;
                }
                require(!green(332, 110) && green(552, 110), "resized slot colour");
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 332, 110);
                events.key(SDLK_W);
            }
            case 6 -> {
                require(ui.clicks == 1 && ui.moving && ui.movements == 1, "world positive control");
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 552, 110);
            }
            case 7 -> {
                require(tool.source == 0 && !ui.moving && ui.clicks == 1, "resized hit and movement release");
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 36, 160);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_UP, 664, 110);
            }
            case 8 -> {
                require(ui.owner == Surface.CHAT && tool.source == -1 && tool.confirmed == 0 && SDL_TextInputActive(handle), "focus return");
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 552, 60);
                events.pointer(SDL_EVENT_MOUSE_MOTION, 52, 36);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_UP, 52, 36);
                events.pointer(SDL_EVENT_MOUSE_BUTTON_DOWN, 52, 36);
            }
            case 9 -> {
                require(tool.left() == 20 && ui.owner == Surface.TOOL && !SDL_TextInputActive(handle),
                        "inventory title above name field");
                System.out.println("INVENTORY_OK keys pointer drag cancel focus resize overlap world");
                System.out.println(candidate + " UI_OK");
                stop();
            }
            default -> throw new AssertionError("Inventory sequence");
        }
    }

    /** Read actual rendered pixels.
     * @return RGBA data from the lower left
     */
    private ByteBuffer pixels() {
        var data = ByteBuffer.allocateDirect(context.getFramebufferWidth() * context.getFramebufferHeight() * 4);
        renderer.readFrameBuffer(null, data);
        return data;
    }

    /** Convert a window point to a pixel offset.
     * @param x window offset from left
     * @param y window offset from top
     * @return byte index
     */
    private int offset(int x, int y) {
        int w = context.getFramebufferWidth();
        int h = context.getFramebufferHeight();
        return 4 * (w * (h - 1 - y * h / height) + x * w / width);
    }

    /** Check one rendered tile point.
     * @param x window x
     * @param y window y
     * @return true for an inventory tile
     */
    private boolean green(int x, int y) {
        var data = pixels();
        int i = offset(x, y);
        return Byte.toUnsignedInt(data.get(i + 1)) > 200 && Byte.toUnsignedInt(data.get(i)) < 50;
    }

    /** Detect the active border against an inactive outline.
     * @param field field index
     * @return whether the rendered outline is the bright focus colour
     */
    private boolean focusOutline(int field) {
        var data = pixels();
        int i = offset(2 * Surface.LEFT + 1, 2 * Surface.top(field) + 10);
        return Byte.toUnsignedInt(data.get(i + 1)) > 200 && Byte.toUnsignedInt(data.get(i + 2)) > 220;
    }

    /** Sample the field background at its right edge, away from fixture text.
     * @param field field index
     * @return blue channel of an interior sample
     */
    private int wellBlue(int field) {
        var data = pixels();
        return Byte.toUnsignedInt(data.get(offset(2 * (Surface.LEFT + Field.WIDTH) - 6, 2 * Surface.top(field) + 20) + 2));
    }

    /** Count visible glyph ink inside the specified text field.
     * @param field field index
     * @return sampled white pixels
     */
    private int fieldInk(int field) {
        int top = 2 * Surface.top(field);
        return ink(2 * Surface.LEFT, top, 2 * (Surface.LEFT + Field.WIDTH), top + 2 * Field.HEIGHT);
    }

    /** Count white text pixels in a window region, excluding coloured surfaces.
     * @param left first x
     * @param top first y
     * @param right exclusive x
     * @param bottom exclusive y
     * @return sampled ink count
     */
    private int ink(int left, int top, int right, int bottom) {
        var data = pixels();
        int count = 0;
        for (int x = left; x < right; x++) {
            for (int y = top; y < bottom; y++) {
                int i = offset(x, y);
                if (Byte.toUnsignedInt(data.get(i)) > 200 && Byte.toUnsignedInt(data.get(i + 1)) > 200
                        && Byte.toUnsignedInt(data.get(i + 2)) > 200) {
                    count++;
                }
            }
        }
        return count;
    }

    /** Fail without logging entered data.
     * @param ok observed condition
     * @param check public case name
     * @throws AssertionError on mismatch
     */
    private void require(boolean ok, String check) {
        if (!ok) {
            throw new AssertionError(candidate + " step " + step + " failed " + check);
        }
    }

    /** Suppress engine error dialogs.
     * @param message engine diagnostic
     * @param cause original cause
     */
    @Override
    public void handleError(String message, Throwable cause) {
        System.err.println("UI_ERROR " + cause.getClass().getName());
        if (!manual) {
            cause.printStackTrace();
        }
        System.exit(4);
    }

    /** Release test memory on normal shutdown. */
    @Override
    public void destroy() {
        super.destroy();
        events.dispose();
        System.out.println("UI_CLOSED");
    }
}
