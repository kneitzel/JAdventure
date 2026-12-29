package org.jadv.client;

import com.jme3.system.lwjgl.LwjglWindow;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.window.GameWindow;
import org.jadv.client.window.WindowBounds;
import org.jadv.client.window.WindowPreference;
import org.jadv.client.wizard.WizardCanvas;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyboardFocus;
import static org.lwjgl.sdl.SDLKeyboard.SDL_TextInputActive;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
import static org.lwjgl.sdl.SDLStdinc.SDL_free;
import static org.lwjgl.sdl.SDLSurface.SDL_ReadSurfacePixel;
import static org.lwjgl.sdl.SDLVideo.*;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/** Drive the real game and native inspection on one disposable authorised H2 session. */
final class WizardWindowCheck extends AccountWindowCheck {
    /** Reuse the normal account UI and render-thread test driver.
     * @param args loopback endpoint, isolated coordination path and scenario
     */
    private WizardWindowCheck(String[] args) {
        super(args);
    }

    /** Start from the first thread so that SDL uses the same path as the desktop game.
     * @param args isolated driver arguments
     */
    public static void main(String[] args) {
        new WizardWindowCheck(args).startWindow();
    }

    /** Verify native creation, rendering, focus, restoration, reopen and role withdrawal.
     * @throws Exception on test or platform failure
     */
    @Override void scenario() throws Exception {
        enter("warrior");
        long world = rendered(() -> ((LwjglWindow) app.getContext()).getWindowHandle());
        int game = rendered(() -> SDL_GetWindowID(world));
        boolean fullscreen = rendered(() -> (SDL_GetWindowFlags(world) & SDL_WINDOW_FULLSCREEN) != 0);
        var explorer = rendered(() -> desk().camera().centre());
        rendered(() -> SDL_RaiseWindow(world));
        until("main game focus", () -> SDL_GetKeyboardFocus() == world);
        nativeEvent(game, SDL_EVENT_KEY_DOWN, SDLK_F10);
        if (rendered(WizardWindowCheck::map) != 0) throw new AssertionError("ordinary wizard window");
        Files.createFile(folder.resolve("wizard-grant"));
        await("wizard grant", AccountSession::wizardAvailable);
        nativeEvent(game, SDL_EVENT_KEY_DOWN, SDLK_F10);
        until("open wizard window", () -> map() != 0);
        until("focus wizard window", () -> map() != 0 && SDL_GetKeyboardFocus() == map());
        long first = rendered(WizardWindowCheck::map);
        int firstId = rendered(() -> SDL_GetWindowID(first));
        until("wizard frame", () -> sample(first, world));
        createGroundPiece(first, firstId);
        if (rendered(() -> GameWindow.displays().size() == 1
                && (SDL_GetWindowFlags(world) & SDL_WINDOW_FULLSCREEN) != 0)) {
            throw new AssertionError("window split");
        }
        nativeEvent(game, SDL_EVENT_KEY_DOWN, SDLK_F10);
        nativeEvent(firstId, SDL_EVENT_KEY_DOWN, SDLK_HOME);
        nativeEvent(firstId, SDL_EVENT_KEY_DOWN, SDLK_RIGHT);
        for (int i = 0; i < 8; i++) {
            if (!rendered(() -> map() == first && SDL_GetKeyboardFocus() == first
                    && explorer.equals(desk().camera().centre()) && app.getAccount().getSession().world() != null
                    && SDL_GL_GetCurrentWindow() == world)) throw new AssertionError("independent play");
        }
        nativeEvent(firstId, SDL_EVENT_WINDOW_CLOSE_REQUESTED, 0);
        until("restore game mode", () -> map() == 0 && fullscreen == ((SDL_GetWindowFlags(world) & SDL_WINDOW_FULLSCREEN) != 0));
        until("restore game focus", () -> SDL_GetKeyboardFocus() == world);
        await("wizard resume", AccountSession::wizardAvailable);
        nativeEvent(game, SDL_EVENT_KEY_DOWN, SDLK_F10);
        until("reopen wizard window", () -> map() != 0 && SDL_GetWindowID(map()) != firstId);
        nativeEvent(firstId, SDL_EVENT_WINDOW_CLOSE_REQUESTED, 0);
        if (rendered(WizardWindowCheck::map) == 0) throw new AssertionError("late window close");
        studioDraft(world);
        terrainPrompt(world);
        Files.createFile(folder.resolve("wizard-revoke"));
        until("withdraw wizard window", () -> map() == 0 && fullscreen == ((SDL_GetWindowFlags(world) & SDL_WINDOW_FULLSCREEN) != 0));
        await("wizard revoked", s -> s.world() != null && !s.wizardAvailable());
        nativeEvent(game, SDL_EVENT_KEY_DOWN, SDLK_F10);
        if (rendered(WizardWindowCheck::map) != 0) throw new AssertionError("revoked wizard window");
        run(AccountSession::leave);
        await("leave", s -> s.page() == AccountSession.Page.ROSTER);
        run(AccountSession::logout);
        await("logout", s -> s.page() == AccountSession.Page.ENTRY);
    }

    /** Open the real studio, submit a checked definition, and discard it back to the map.
     * @param world jME primary window handle
     * @throws Exception on native rendering or route failure
     */
    private void studioDraft(long world) throws Exception {
        long window = rendered(WizardWindowCheck::map);
        int id = rendered(() -> SDL_GetWindowID(window));
        until("studio focus", () -> SDL_GetKeyboardFocus() == window);
        var bounds = rendered(() -> GameWindow.measure(window, null));
        int width = bounds.width();
        int height = bounds.height();
        int wizardLine = Math.round(Math.min(24 * WindowPreference.DEFAULT.scale() / 100f, width / 49f) + 11);
        int wizardStep = (width - 16) / 8;
        click(id, 8 + 6 * wizardStep + wizardStep / 2, wizardLine + wizardLine / 2);

        int line = Math.clamp(Math.round(15 * WindowPreference.DEFAULT.scale() / 100f) + 10, 21, 33);
        int split = width / 3;
        int inputX = split + 125;
        int inputY = 5 * line + 7 + line / 2;
        until("studio server catalogue", () -> sampleColour(window, world, inputX, inputY, bounds) == 0xe0efea);
        click(id, inputX + 30, inputY);
        until("studio text focus", () -> SDL_TextInputActive(window));
        var name = memUTF8("studio_sample");
        try {
            rendered(() -> {
                try (var event = SDL_Event.calloc()) {
                    event.type(SDL_EVENT_TEXT_INPUT).text().windowID(id).text(name);
                    if (!SDL_PushEvent(event)) throw new IllegalStateException("SDL text input");
                }
                return null;
            });
            until("studio local edit", () -> sampleColour(window, world, width - 25,
                    3 * line + 12, bounds) == 0x36505b);
            click(id, split + 20, 3 * line + 15);
            until("studio server checked draft", () ->
                    sampleColour(window, world, width - 25, 2 * line + 14, bounds) == 0x36505b);
        } finally {
            memFree(name);
        }

        click(id, 20, 12);
        until("studio discard prompt", () -> sampleColour(window, world, 18, height / 2 - 8, bounds) == 0x263e48);
        click(id, width - 18, height / 2 + 18);
        until("studio returns to map", () -> sampleColour(window, world, inputX, inputY, bounds) != 0xe0efea
                && sample(window, world));
        System.out.println("Studio: native catalogue, checked definition, discard confirmation and return to map");
    }

    /** Open and paint a local draft, keep it once, then leave the close prompt open for revocation.
     * @param world primary GL window
     * @throws Exception on native rendering or route failure
     */
    private void terrainPrompt(long world) throws Exception {
        long terrainWindow = rendered(WizardWindowCheck::map);
        int id = rendered(() -> SDL_GetWindowID(terrainWindow));
        until("editor focus", () -> SDL_GetKeyboardFocus() == terrainWindow);
        var bounds = rendered(() -> GameWindow.measure(terrainWindow, null));
        int wizardLine = Math.round(Math.min(24 * WindowPreference.DEFAULT.scale() / 100f, bounds.width() / 49f) + 11);
        int wizardStep = (bounds.width() - 16) / 8;
        click(id, 8 + 5 * wizardStep + wizardStep / 2, wizardLine + wizardLine / 2);
        int width = bounds.width();
        int height = bounds.height();
        int side = Math.clamp(width / 3, 172, 350);
        int editorLine = Math.clamp(Math.round(15 * WindowPreference.DEFAULT.scale() / 100f) + 10, 20, 32);
        int top = 3 * editorLine + 8;
        int x = 8 + (width - side - 21) / 2 + 14;
        int y = top + (height - 7 * editorLine - 8) / 2;
        int editorProbe = 8 + (width - 16) / 5 - 12;
        until("editor terrain", () -> {
            int colour = sampleColour(terrainWindow, world, x, y, bounds);
            return sampleColour(terrainWindow, world, editorProbe, 20, bounds) == 0x263e48
                    && colour >= 0 && colour != TerrainTile.DARK && colour != 0x16262d;
        });
        checkPalette(id, terrainWindow, world, bounds);
        int brushRow = Math.max(18, Math.min(editorLine, (height - 7 * editorLine - 8) / 8));
        int brushX = width - side - 8 + side / 4;
        click(id, brushX, top + brushRow + brushRow / 2);
        click(id, x, y);
        until("painted terrain draft", () -> {
            for (int dy = -2; dy <= 2; dy++) {
                int colour = sampleColour(terrainWindow, world, x, y + dy, bounds);
                if (colour == TerrainTile.builtInColour('~') || colour == 0xffd883) return true;
            }
            return false;
        });
        nativeEvent(id, SDL_EVENT_WINDOW_CLOSE_REQUESTED, 0);
        until("first draft close prompt", () -> map() == terrainWindow
                && sampleColour(terrainWindow, world, 0, 0, bounds) >= 0
                && sampleColour(terrainWindow, world, 0, 0, bounds) < 0x102020);
        nativeEvent(id, SDL_EVENT_KEY_DOWN, SDLK_ESCAPE);
        until("continue draft", () -> map() == terrainWindow && sample(terrainWindow, world));
        nativeEvent(id, SDL_EVENT_WINDOW_CLOSE_REQUESTED, 0);
        until("second draft close prompt", () -> map() == terrainWindow
                && sampleColour(terrainWindow, world, 0, 0, bounds) >= 0
                && sampleColour(terrainWindow, world, 0, 0, bounds) < 0x102020);
    }

    /** Enter the actual palette and return to the same clean editing surface.
     * @param id map event window identity
     * @param surface wizard window
     * @param world primary GL window
     * @param bounds logical size for DPI-correct sampling
     * @throws Exception on native rendering or route failure
     */
    private void checkPalette(int id, long surface, long world, WindowBounds bounds) throws Exception {
        int width = bounds.width();
        int step = (width - 16) / 5;
        click(id, 8 + 4 * step + step / 2, 20);
        int line = Math.clamp(Math.min((bounds.height() - 93) / 10, 23), 18, 30);
        int left = width * 3 / 5 - 8;
        int field = 9 + Math.min(110, left / 3) + 10;
        until("terrain palette", () -> sampleColour(surface, world, field, line + 19, bounds) == 0xe4ebe5);
        click(id, 8 + step / 2, 20);
        until("return to editor", () -> sampleColour(surface, world, field, line + 19, bounds) != 0xe4ebe5
                && SDL_GL_GetCurrentWindow() == world);
    }

    /** Inject a click tagged for the authorised native editor.
     * @param window SDL window identity
     * @param x logical column
     * @param y logical row
     * @throws Exception on SDL dispatch failure
     */
    private void click(int window, int x, int y) throws Exception {
        rendered(() -> {
            try (var event = SDL_Event.calloc()) {
                for (int kind : new int[]{SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP}) {
                    event.type(kind).window().windowID(window);
                    event.button().button((byte) SDL_BUTTON_LEFT).down(kind == SDL_EVENT_MOUSE_BUTTON_DOWN).x(x).y(y);
                    if (!SDL_PushEvent(event)) throw new IllegalStateException("SDL input");
                }
            }
            return null;
        });
    }

    /** Propose a shield through the real wizard surface and release it only after confirmation.
     * @param window native wizard surface
     * @param id verified SDL window number
     * @throws Exception on native input or missing corresponding world release
     */
    private void createGroundPiece(long window, int id) throws Exception {
        var before = rendered(() -> java.util.Set.copyOf(app.getAccount().getSession().world().frame().ground().keySet()));
        int[] size = rendered(() -> {
            try (var stack = MemoryStack.stackPush()) {
                var width = stack.mallocInt(1);
                var height = stack.mallocInt(1);
                if (!SDL_GetWindowSize(window, width, height)) throw new IllegalStateException("wizard size");
                return new int[]{width.get(0), height.get(0)};
            }
        });
        int width = size[0], height = size[1];
        int line = Math.round(Math.min(24, width / 49f) + 11);
        int side = Math.clamp(width / 3, 150, 360);
        int areaHeight = height - 4 * line - 8;
        int choice = width - side / 2 - 8;
        int row = Math.max(12, Math.min(line, areaHeight / 8));
        var button = WizardCanvas.button(4, width, line);
        nativeClick(id, (int) button.getCenterX(), (int) button.getCenterY());
        nativeClick(id, choice, 2 * line + row + row / 2);
        nativeClick(id, 8 + (width - side - 22) / 2 + 10, 2 * line + areaHeight / 2);
        int confirm = 2 * line + 4 * row + row / 2;
        nativeClick(id, choice, confirm);
        if (!rendered(() -> before.equals(app.getAccount().getSession().world().frame().ground().keySet())))
            throw new AssertionError("wizard preview wrote");
        nativeClick(id, choice, confirm);
        await("wizard created shield", s -> s.world() != null && s.world().frame().ground().keySet().stream()
                .anyMatch(key -> !before.contains(key) && "shield".equals(s.world().frame().types().get(key))));
    }

    /** Post a deliberate click to the wizard surface from the native test.
     * @param window verified SDL window number
     * @param x logical column
     * @param y logical row
     * @throws Exception on native event failure
     */
    private void nativeClick(int window, int x, int y) throws Exception {
        rendered(() -> {
            for (int type : new int[]{SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP}) {
                try (var event = SDL_Event.calloc()) {
                    event.type(type).button().windowID(window)
                            .button((byte) org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT).x(x).y(y);
                    if (!SDL_PushEvent(event)) throw new IllegalStateException("SDL input");
                }
            }
            return null;
        });
    }

    /** Inject a real, window-tagged SDL event into jME's shared loop.
     * @param window SDL event window identity
     * @param kind event type
     * @param key keyboard code for key-down, zero for window events
     * @throws Exception on native or render failure
     */
    private void nativeEvent(int window, int kind, int key) throws Exception {
        rendered(() -> {
            try (var event = SDL_Event.calloc()) {
                event.type(kind).window().windowID(window);
                if (kind == SDL_EVENT_KEY_DOWN) event.key().key(key).down(true);
                if (!SDL_PushEvent(event)) throw new IllegalStateException("SDL input");
            }
            return null;
        });
    }

    /** Find the actual map in SDL's native window inventory.
     * @return SDL window handle or zero when absent
     */
    private static long map() {
        var windows = SDL_GetWindows();
        if (windows == null) return 0;
        try {
            while (windows.hasRemaining()) {
                long candidate = windows.get();
                if ("JAdventure · Magierkarte".equals(SDL_GetWindowTitle(candidate))) return candidate;
            }
        } finally {
            SDL_free(windows.rewind());
        }
        return 0;
    }

    /** Sample the painted panel and confirm that the primary engine still owns its GL context.
     * @param map native map window
     * @param game primary jME window
     * @return true for the expected panel colour with the world context preserved
     */
    private static boolean sample(long map, long game) {
        return sampleColour(map, game, 0, 0, null) == 0x16262d;
    }

    /** Sample one logical point from the presented raster without disturbing the primary GL binding.
     * @param map native map window
     * @param game primary jME window
     * @param x logical column
     * @param y logical row
     * @param bounds logical size or null when sampling the origin
     * @return opaque RGB or -1 without an active frame
     */
    private static int sampleColour(long map, long game, int x, int y, WindowBounds bounds) {
        long gl = SDL_GL_GetCurrentContext();
        if (gl == 0 || SDL_GL_GetCurrentWindow() != game) return -1;
        try (var stack = MemoryStack.stackPush()) {
            var surface = SDL_GetWindowSurface(map);
            if (surface == null) return -1;
            var red = stack.malloc(1);
            var green = stack.malloc(1);
            var blue = stack.malloc(1);
            int sx = bounds == null ? 0 : x * surface.w() / bounds.width();
            int sy = bounds == null ? 0 : y * surface.h() / bounds.height();
            if (!SDL_ReadSurfacePixel(surface, sx, sy, red, green, blue, null)) return -1;
            return Byte.toUnsignedInt(red.get(0)) << 16 | Byte.toUnsignedInt(green.get(0)) << 8
                    | Byte.toUnsignedInt(blue.get(0));
        } finally {
            if ((SDL_GL_GetCurrentContext() != gl || SDL_GL_GetCurrentWindow() != game)
                    && !SDL_GL_MakeCurrent(game, gl)) throw new IllegalStateException("GL context");
        }
    }

    /** Check after a complete frame until the observable native state settles.
     * @param step controlled failure message
     * @param ready condition evaluated on the render thread
     * @throws Exception if no qualifying frame arrives
     */
    private void until(String step, BooleanSupplier ready) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        do {
            if (rendered(ready::getAsBoolean)) return;
        } while (System.nanoTime() - end < 0);
        throw new AssertionError(step);
    }
}
