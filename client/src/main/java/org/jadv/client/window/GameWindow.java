package org.jadv.client.window;

import com.jme3.system.AppSettings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLHints.SDL_HINT_VIDEO_MAC_FULLSCREEN_SPACES;
import static org.lwjgl.sdl.SDLHints.SDL_SetHint;
import static org.lwjgl.sdl.SDLStdinc.SDL_free;
import static org.lwjgl.sdl.SDLVideo.*;

/** Native window policy on the SDL thread. Paired starts only borrow the single-client scale. */
public final class GameWindow {
    /** True for a temporary paired window. */
    private final boolean pair;
    /** Initial position in a pair. */
    private final int profile;
    /** Versioned file outside the legacy layout namespace. */
    private final Path file;
    /** SDL window, borrowed until close. */
    private long handle;
    /** Most recent windowed bounds, never a fullscreen rectangle. */
    private WindowBounds bounds;
    /** Preferred mode before startup and observed mode afterwards. */
    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private boolean fullscreen;
    /** Interface magnification, independent of the scene camera. */
    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private int scale;
    /** Next time to check monitor availability, in monotonic nanoseconds. */
    private long nextCheck;
    /** Saved single-window mode while one display holds both views. */
    private Rescue inspection;

    /** Game settings captured before arranging a pair on one display.
     * @param bounds original windowed position
     * @param fullscreen original desktop mode
     * @param maximized original native maximized state
     */
    private record Rescue(WindowBounds bounds, boolean fullscreen, boolean maximized) {}

    /** Read preferences in the local system profile.
     * @param pair whether this placement is temporary
     * @param profile initial profile index
     */
    public GameWindow(boolean pair, int profile) {
        this(pair, profile, Path.of(System.getProperty("user.home"), ".jadventure", "jme", "window-v1.txt"));
    }

    /** Read the requested settings without starting SDL.
     * @param pair whether this placement is temporary
     * @param profile initial profile index
     * @param file preferences file
     */
    public GameWindow(boolean pair, int profile, Path file) {
        this.pair = pair;
        this.profile = profile;
        this.file = file;
        WindowPreference saved = WindowPreference.read(file);
        scale = saved.scale();
        fullscreen = !pair && saved.fullscreen();
        bounds = pair ? WindowPreference.DEFAULT.bounds() : saved.bounds();
    }

    /** Choose the UI magnification for this process.
     * @param percent requested percentage
     * @throws IllegalArgumentException for unsupported steps
     */
    public void scale(int percent) {
        if (!WindowPreference.supported(percent)) throw new IllegalArgumentException("Unzulässiger UI-Maßstab");
        scale = percent;
    }

    /** Configure a modest initial surface until SDL can validate the restored display.
     * @param settings engine window creation settings
     */
    public void configure(AppSettings settings) {
        if (System.getProperty("os.name").startsWith("Mac")) {
            SDL_SetHint(SDL_HINT_VIDEO_MAC_FULLSCREEN_SPACES, "0");
        }
        settings.setWindowSize(pair ? 570 : 1100, pair ? 480 : 660);
        settings.setResizable(true);
    }

    /** Recover the window before synchronising the first frame.
     * @param window live SDL window handle
     */
    public void opened(long window) {
        handle = window;
        SDL_SetWindowMinimumSize(handle, WindowBounds.MIN_WIDTH, WindowBounds.MIN_HEIGHT);
        List<WindowBounds> displays = displays();
        if (pair && !displays.isEmpty()) bounds = displays.getFirst().paired(profile);
        place(bounds.restore(displays));
        if (fullscreen) switchMode(true);
        nextCheck = System.nanoTime();
    }

    /** Apply a restored rectangle and wait for the window manager to settle.
     * @param position target rectangle in window units
     */
    private void place(WindowBounds position) {
        SDL_SetWindowSize(handle, position.width(), position.height());
        SDL_SetWindowPosition(handle, position.x(), position.y());
        SDL_SyncWindow(handle);
        bounds = measure(handle, position);
    }

    /** Switch between ordinary and borderless desktop mode without changing the display mode. */
    public void toggle() {
        if (!fullscreen) bounds = measure(handle, bounds);
        switchMode(!fullscreen);
    }

    /** Make room for a wizard's separate window and pick its reachable start position.
     * @param preferred position previously saved for this character
     * @return wizard window bounds in native desktop units
     */
    public WindowBounds inspectionBounds(WindowBounds preferred) {
        var areas = displays();
        var game = measure(handle, bounds);
        if (areas.size() == 1 && inspection == null) {
            long flags = SDL_GetWindowFlags(handle);
            boolean maximized = (flags & SDL_WINDOW_MAXIMIZED) != 0;
            boolean full = (flags & SDL_WINDOW_FULLSCREEN) != 0;
            boolean minimized = (flags & SDL_WINDOW_MINIMIZED) != 0;
            inspection = new Rescue(full || maximized || minimized ? bounds : game, full, maximized);
            if (full) switchMode(false);
            if (maximized || minimized) {
                SDL_RestoreWindow(handle);
                SDL_SyncWindow(handle);
            }
            place(areas.getFirst().paired(0));
        }
        return WindowBounds.inspection(areas, game, preferred);
    }

    /** Restore the saved single window once the separate inspector has closed. */
    public void inspectionClosed() {
        if (inspection == null) return;
        var saved = inspection;
        inspection = null;
        place(saved.bounds.restore(displays()));
        if (saved.fullscreen) switchMode(true);
        else if (saved.maximized) {
            SDL_MaximizeWindow(handle);
            SDL_SyncWindow(handle);
        }
    }

    /** Apply a native transition and keep the real state on failure.
     * @param requested target fullscreen flag
     */
    private void switchMode(boolean requested) {
        if (SDL_SetWindowFullscreen(handle, requested)) SDL_SyncWindow(handle);
        fullscreen = (SDL_GetWindowFlags(handle) & SDL_WINDOW_FULLSCREEN) != 0;
        if (fullscreen != requested) System.err.println("Fenstermodus konnte nicht gewechselt werden.");
        if (!fullscreen) place(bounds.restore(displays()));
    }

    /** Observe native changes and recover an inaccessible title on display removal. */
    public void update() {
        long flags = SDL_GetWindowFlags(handle);
        fullscreen = (flags & SDL_WINDOW_FULLSCREEN) != 0;
        if (fullscreen || (flags & (SDL_WINDOW_MINIMIZED | SDL_WINDOW_MAXIMIZED)) != 0) return;
        long now = System.nanoTime();
        if (now - nextCheck < 0) return;
        nextCheck = now + 250_000_000L;
        bounds = measure(handle, bounds);
        List<WindowBounds> displays = displays();
        if (!displays.isEmpty() && displays.stream().noneMatch(d -> d.holdsTitle(bounds))) {
            place(bounds.restore(displays));
        }
    }

    /** Read focused visibility on the current SDL surface, independent of input routing.
     * @return whether this native window is focused, shown and not a known occlusion
     */
    public boolean foreground() {
        long flags = SDL_GetWindowFlags(handle);
        return (flags & SDL_WINDOW_INPUT_FOCUS) != 0
                && (flags & (SDL_WINDOW_HIDDEN | SDL_WINDOW_MINIMIZED | SDL_WINDOW_OCCLUDED)) == 0;
    }

    /** Capture only complete measurements, ignoring transient invalid sizes.
     * @param handle window providing native geometry
     * @param fallback previous usable bounds
     * @return last valid position and size
     */
    public static WindowBounds measure(long handle, WindowBounds fallback) {
        try (var stack = MemoryStack.stackPush()) {
            var x = stack.mallocInt(1);
            var y = stack.mallocInt(1);
            var w = stack.mallocInt(1);
            var h = stack.mallocInt(1);
            if (SDL_GetWindowPosition(handle, x, y) && SDL_GetWindowSize(handle, w, h)
                    && w.get(0) >= WindowBounds.MIN_WIDTH && h.get(0) >= WindowBounds.MIN_HEIGHT) {
                return new WindowBounds(x.get(0), y.get(0), w.get(0), h.get(0));
            }
            return fallback;
        }
    }

    /** Enumerate current work areas, excluding menu bars and taskbars.
     * @return usable rectangles in SDL's primary-first order
     */
    public static List<WindowBounds> displays() {
        var ids = SDL_GetDisplays();
        if (ids == null) return List.of();
        var result = new ArrayList<WindowBounds>();
        try (var stack = MemoryStack.stackPush()) {
            var area = SDL_Rect.malloc(stack);
            while (ids.hasRemaining()) {
                int id = ids.get();
                if (SDL_GetDisplayUsableBounds(id, area) || SDL_GetDisplayBounds(id, area)) {
                    result.add(new WindowBounds(area.x(), area.y(), area.w(), area.h()));
                }
            }
        } finally {
            SDL_free(ids.rewind());
        }
        return result.stream().distinct().toList();
    }

    /** Persist only an opened single window before its native handle is destroyed. */
    public void close() {
        if (handle == 0) return;
        inspectionClosed();
        if (!pair) {
            long flags = SDL_GetWindowFlags(handle);
            if (!fullscreen && (flags & (SDL_WINDOW_MINIMIZED | SDL_WINDOW_MAXIMIZED)) == 0) {
                bounds = measure(handle, bounds);
            }
            try {
                new WindowPreference(fullscreen, bounds, scale).save(file);
            } catch (IOException failure) {
                System.err.println("Fenstereinstellungen konnten nicht gespeichert werden.");
            }
        }
        handle = 0;
    }
}
