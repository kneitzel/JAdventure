package org.jadv.client;

import java.nio.ByteBuffer;
import java.util.List;
import org.jadv.client.account.AccountView;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.window.GameWindow;
import org.jadv.client.window.LayoutPrompt;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools;
import org.lwjgl.opengl.GL11;
import org.lwjgl.sdl.SDL_Event;

import static org.jadv.client.menu.StartMenu.Page.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLScancode.*;

/** Short isolated traversal of the visible selection via the SDL queue. */
final class StartCheck {
    /** Marker distinguishing queued checks from physical input. */
    private static final long MARKER = 0x4a41445600000001L;
    /** Destination for queued input. */
    private final int window;
    /** Expected startup selection. */
    private final StartMenu.Options options;
    /** Sequence of rendered pages before exit. */
    private final List<StartMenu.Page> pages;
    /** Keep UTF-8 bytes reachable while the synthetic text event is queued. */
    private ByteBuffer sample;
    /** Index of next expected page. */
    private int step;
    /** Print the packaged local arrival marker once for this window. */
    private boolean localReported;
    /** Allow the window to settle between events. */
    private int frames;

    /** Ordered checks in a fresh window. */
    private enum Stage {
        /** Capture settings before the first interaction. */
        OPEN,
        /** Verify capture before focus loss. */
        FOCUS,
        /** Verify cancellation and begin another drag. */
        BEFORE_MODE,
        /** Verify capture before Alt+Enter. */
        MODE,
        /** Check the cancelled drag and open the settings menu. */
        SETTINGS,
        /** Enlarge the controls. */
        SCALE,
        /** Hit a tab at the new scale. */
        TAB,
        /** Report final state. */
        DONE
    }

    /** Current phase of the graphical workspace check. */
    private Stage stage = Stage.OPEN;

    /** Prepare the expected path.
     * @param window live SDL window ID
     * @param options requested branch and player
     */
    StartCheck(int window, StartMenu.Options options) {
        this.window = window;
        this.options = options;
        pages = options.meadow() ? List.of(HOME, PROFILES, MEADOW, PROFILES, HOME) : List.of(HOME, ACCOUNT, HOME);
    }

    /** Identify check input.
     * @param event current event
     * @return whether the event belongs to this check
     */
    boolean owns(SDL_Event event) {
        return event.common().timestamp() == MARKER;
    }

    /** Progression of the optional native close probe. */
    private int questionStep;

    /** Observe the initial safety defaults and cancel via the real input path.
     * @param prompt visible question
     * @throws IllegalStateException if a check fails or SDL rejects a key or close event
     */
    void question(LayoutPrompt prompt) {
        if (questionStep == 0) {
            if (prompt.getCommands().get(prompt.getSelection()) != LayoutPrompt.Command.KEEP || prompt.isMuted()) {
                throw new IllegalStateException("Unsichere Vorgabe");
            }
            System.out.println("PROMPT_KEEP");
            if (!Boolean.getBoolean("jadventure.check.close")) {
                push(SDL_EVENT_KEY_DOWN, SDLK_ESCAPE, 0, 0);
                return;
            }
            push(SDL_EVENT_KEY_DOWN, SDLK_UP, 0, 0);
        } else if (questionStep == 1) {
            if (prompt.getCommands().get(prompt.getSelection()) != LayoutPrompt.Command.MUTE) {
                throw new IllegalStateException("Kontrollkästchen fehlt");
            }
            push(SDL_EVENT_KEY_DOWN, SDLK_RETURN, 0, 0);
        } else if (questionStep == 2) {
            if (!prompt.isMuted()) throw new IllegalStateException("Kontrollkästchen ist aus");
            System.out.println("PROMPT_CLOSE");
            push(SDL_EVENT_WINDOW_CLOSE_REQUESTED, 0, 0, 0);
        }
        questionStep++;
    }

    /** Check the highlighted button in the actual framebuffer before advancing.
     * @param menu live menu state
     * @param width logical window width
     * @param height logical window height
     * @param desk active workspace or null
     * @param display current window settings
     * @param account sign-in form or null
     * @throws IllegalStateException for a wrong page, missing highlight or rejected event
     */
    void frame(StartMenu menu, int width, int height, Desk desk, GameWindow display, AccountView account) {
        if (++frames % 5 != 0) return;
        var page = pages.get(step);
        int row = page == HOME && options.meadow() ? 1 : page == PROFILES ? options.profile() : 0;
        if (menu.getPage() != page || menu.getSelection() != row) throw new IllegalStateException("Startauswahl");
        if (page == MEADOW) {
            if (desk == null || desk.getTools().groups().isEmpty() || desk.dirty()) {
                throw new IllegalStateException("Fehlende Werkzeuge");
            }
            if (Boolean.getBoolean("jadventure.check.liveLocal") && !localReported) {
                if (desk.meadow() == null || desk.meadow().world() == null) return;
                localReported = true;
                System.out.println("PACKAGE_MEADOW_OK");
            }
            if (!workspace(desk, display, width, height)) return;
            step++;
            push(SDL_EVENT_KEY_DOWN, SDLK_ESCAPE, 0, 0);
            return;
        }
        if (page == ACCOUNT) {
            if (account == null) throw new IllegalStateException("Fehlendes Kontoformular");
            if (sample == null) {
                push(SDL_EVENT_KEY_DOWN, SDLK_TAB, 0, 0);
                sample = com.jme3.util.BufferUtils.createByteBuffer(16);
                org.lwjgl.system.MemoryUtil.memUTF8("Wölfin", true, sample);
                push(SDL_EVENT_TEXT_INPUT, 0, 0, 0);
                return;
            }
            if (!"Wölfin".equals(account.name())) throw new IllegalStateException("Texteingabe fehlt");
            System.out.println("ACCOUNT_INPUT_OK");
        }
        float scale = Math.min(height / 660f, width / (page == ACCOUNT ? 550f : 500f));
        float x = 81 * scale;
        float y = height / 2f + (5 + 75 * row) * scale;
        if (page == ACCOUNT) {
            x = 440 * scale;
            y = height / 2f - 98 * scale;
        }
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        var rgb = ByteBuffer.allocateDirect(4);
        GL11.glReadPixels((int) (x * viewport[2] / width), (int) ((height - y) * viewport[3] / height),
                1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgb);
        if ((rgb.get(0) & 255) < 225 || (rgb.get(1) & 255) < 165 || (page == ACCOUNT ? (rgb.get(2) & 255) < 190 : (rgb.get(2) & 255) > 160)) {
            throw new IllegalStateException("Markierung fehlt: " + page + " " + rgb.getInt(0));
        }
        if (++step == pages.size()) {
            push(SDL_EVENT_MOUSE_BUTTON_DOWN, 0, x, height / 2f + 230 * scale);
            push(SDL_EVENT_MOUSE_BUTTON_UP, 0, x, height / 2f + 230 * scale);
        } else {
            push(SDL_EVENT_KEY_DOWN, step <= pages.size() / 2 ? SDLK_RETURN : SDLK_ESCAPE, 0, 0);
        }
    }

    /** Verify a rendered menu bar and exercise native mode changes and scaled hit testing.
     * @param desk current profile
     * @param display current window settings
     * @param width window width
     * @param height window height
     * @return true after the workspace checks
     * @throws IllegalStateException for missing controls or failed mode changes
     */
    private boolean workspace(Desk desk, GameWindow display, int width, int height) {
        float sx = (float) width / desk.width();
        float sy = (float) height / (desk.height() + Desk.BAR);
        // The amber two-unit divider belongs to the overlay, not the world viewport.
        int[] vp = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, vp);
        var pixel = ByteBuffer.allocateDirect(4);
        GL11.glReadPixels(vp[2] / 2, vp[3] - 1 - (int) (41f * vp[3] / (desk.height() + Desk.BAR)),
                1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        if ((pixel.get(0) & 255) < 205 || (pixel.get(1) & 255) < 145 || (pixel.get(2) & 255) > 168) {
            throw new IllegalStateException("Fehlende Menüleiste");
        }
        switch (stage) {
            case OPEN -> {
                System.out.printf("LAYOUT_OPEN %s %s %d %d %d%n", desk.getName(), display.fullscreen(), width, height, display.scale());
                if (options.pair() || !display.fullscreen()) return report(desk, display, width, height);
                drag(desk, sx, sy);
                stage = Stage.FOCUS;
            }
            case FOCUS -> {
                if (desk.preview() == null) throw new IllegalStateException("Ziehen fehlt");
                push(SDL_EVENT_WINDOW_FOCUS_LOST, 0, 0, 0);
                push(SDL_EVENT_MOUSE_BUTTON_UP, 0, 200, 200);
                stage = Stage.BEFORE_MODE;
            }
            case BEFORE_MODE -> {
                unchanged(desk);
                drag(desk, sx, sy);
                stage = Stage.MODE;
            }
            case MODE -> {
                if (desk.preview() == null) throw new IllegalStateException("Ziehen vor Moduswechsel fehlt");
                push(SDL_EVENT_KEY_DOWN, SDLK_RETURN, 0, 0);
                push(SDL_EVENT_MOUSE_BUTTON_UP, 0, 200, 200);
                stage = Stage.SETTINGS;
            }
            case SETTINGS -> {
                unchanged(desk);
                if (display.fullscreen()) throw new IllegalStateException("Fenstermodus fehlt");
                click(148 * sx, 21 * sy);
                stage = Stage.SCALE;
            }
            case SCALE -> {
                if (desk.popup() != Tools.Action.OPTIONS) throw new IllegalStateException("Oberfläche fehlt");
                click(150 * sx, 96 * sy);
                stage = Stage.TAB;
            }
            case TAB -> {
                if (display.scale() != 125) throw new IllegalStateException("Skalierung fehlt");
                click((desk.width() - 90) * sx, 58 * sy);
                stage = Stage.DONE;
            }
            case DONE -> {
                return report(desk, display, width, height);
            }
        }
        return false;
    }

    /** Begin dragging the default inventory tab without releasing it.
     * @param desk current layout
     * @param sx horizontal pointer ratio
     * @param sy vertical pointer ratio
     * @throws IllegalStateException if SDL rejects the event
     */
    private void drag(Desk desk, float sx, float sy) {
        var b = desk.group(Tools.Tool.INVENTORY).box();
        push(SDL_EVENT_MOUSE_BUTTON_DOWN, 0, (b.x() + 16) * sx, 58 * sy);
        push(SDL_EVENT_MOUSE_MOTION, 0, 200, 200);
    }

    /** Require the original tab and an empty pointer capture after a late release.
     * @param desk active view
     * @throws IllegalStateException if a cancelled gesture changed the layout
     */
    private static void unchanged(Desk desk) {
        if (desk.preview() != null || desk.held() != null || desk.getTools().groups().size() != 1
                || desk.group(Tools.Tool.INVENTORY).dock() != Tools.Dock.RIGHT) {
            throw new IllegalStateException("Abbruch hat Anordnung verändert");
        }
    }

    /** Write the observed window state for the supervising driver.
     * @param desk active view
     * @param display current window settings
     * @param width logical window width
     * @param height logical window height
     * @return true to leave this workspace
     */
    private static boolean report(Desk desk, GameWindow display, int width, int height) {
        var group = desk.getTools().groups().getFirst();
        System.out.printf("LAYOUT_OK %s %s %d %d %d %s%n", desk.getName(), display.fullscreen(), width, height,
                display.scale(), group.active());
        return true;
    }

    /** Deliver a complete click through SDL.
     * @param x window column
     * @param y window row
     * @throws IllegalStateException if SDL rejects the event
     */
    private void click(float x, float y) {
        push(SDL_EVENT_MOUSE_BUTTON_DOWN, 0, x, y);
        push(SDL_EVENT_MOUSE_BUTTON_UP, 0, x, y);
    }

    /** Queue one process-local input event.
     * @param type SDL event kind
     * @param key key code for keyboard events
     * @param x pointer column
     * @param y pointer row
     * @throws IllegalStateException if SDL rejects the event
     */
    private void push(int type, int key, float x, float y) {
        try (var event = SDL_Event.calloc()) {
            event.type(type).window().windowID(window);
            event.common().timestamp(MARKER);
            if (key != 0) {
                int scan = switch (key) {
                    case SDLK_ESCAPE -> SDL_SCANCODE_ESCAPE;
                    case SDLK_UP -> SDL_SCANCODE_UP;
                    case SDLK_TAB -> SDL_SCANCODE_TAB;
                    default -> SDL_SCANCODE_RETURN;
                };
                event.key().key(key).scancode(scan).down(true);
                if (stage == Stage.MODE) event.key().mod((short) SDL_KMOD_LALT);
            } else if (type == SDL_EVENT_TEXT_INPUT) {
                event.text().text(sample);
            } else if (type == SDL_EVENT_MOUSE_MOTION) {
                event.motion().x(x).y(y);
            } else if (type == SDL_EVENT_MOUSE_BUTTON_DOWN || type == SDL_EVENT_MOUSE_BUTTON_UP) {
                event.button().button((byte) 1).x(x).y(y).down(type == SDL_EVENT_MOUSE_BUTTON_DOWN);
            }
            if (!SDL_PushEvent(event)) throw new IllegalStateException("SDL-Ereignis abgelehnt");
        }
    }

    /** Report success only when the exit button has worked.
     * @throws IllegalStateException for premature exit
     */
    void finish() {
        if (step != pages.size()) throw new IllegalStateException("Vorzeitiges Ende");
        System.out.println("START_OK");
    }
}
