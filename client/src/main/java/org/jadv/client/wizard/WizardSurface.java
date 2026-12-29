package org.jadv.client.wizard;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import org.jadv.client.window.GameWindow;
import org.jadv.client.window.WindowBounds;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_Surface;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLHints.SDL_HINT_FRAMEBUFFER_ACCELERATION;
import static org.lwjgl.sdl.SDLHints.SDL_SetHint;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
import static org.lwjgl.sdl.SDLPixels.SDL_PIXELFORMAT_XRGB8888;
import static org.lwjgl.sdl.SDLSurface.*;
import static org.lwjgl.sdl.SDLVideo.*;
import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;

/** Separate native map surface on the jME thread. Owns no network connection. */
public final class WizardSurface implements AutoCloseable {
    /** Cap staging raster dimensions while retaining logical window controls. */
    private static final int RASTER_LIMIT = 2048;
    /** The same read-only projection is used for painting and input. */
    private final WizardCanvas canvas;
    /** Native SDL window, destroyed only on the owning thread. */
    private final long handle;
    /** This surface's current placement or last measured bounds. */
    private WindowBounds bounds;
    /** Current logical width. */
    private int width;
    /** Current logical height. */
    private int height;
    /** Off-screen staging for fonts and map geometry. */
    private BufferedImage image;
    /** Next time to check that the window title is still reachable. */
    private long nextCheck;
    /** Last rendered model stamp, or invalidated after local input. */
    private long stamp = -1;
    /** Last rendered interface scale. */
    private int scale;
    /** Starting column of a candidate click, or -1 without capture. */
    private int downX = -1;
    /** Starting row of a candidate click. */
    private int downY;

    /** Open another SDL window in the existing event loop.
     * @param canvas map content and local controls
     * @param bounds reachable position chosen by the game window
     * @throws IllegalStateException if SDL cannot create a usable window
     */
    WizardSurface(WizardCanvas canvas, WindowBounds bounds) {
        this.canvas = canvas;
        this.bounds = bounds;
        SDL_SetHint(SDL_HINT_FRAMEBUFFER_ACCELERATION, System.getProperty("os.name").startsWith("Mac") ? "opengl" : "0");
        handle = SDL_CreateWindow("JAdventure · Magierkarte", bounds.width(), bounds.height(),
                SDL_WINDOW_RESIZABLE | SDL_WINDOW_HIGH_PIXEL_DENSITY);
        if (handle == 0) throw new IllegalStateException("Magierfenster konnte nicht geöffnet werden.");
        canvas.window(handle);
        SDL_SetWindowMinimumSize(handle, WindowBounds.MIN_WIDTH, WindowBounds.MIN_HEIGHT);
        place(bounds);
        SDL_RaiseWindow(handle);
    }

    /** Identify the second window to the main event router.
     * @return SDL window identifier
     */
    public int id() { return SDL_GetWindowID(handle); }

    /** Update placement after display removal without disturbing an accessible map.
     * @param now monotonic time
     * @param game primary window mode and placement policy
     */
    void update(long now, GameWindow game) {
        if (now - nextCheck < 0) return;
        nextCheck = now + 250_000_000L;
        bounds = GameWindow.measure(handle, bounds);
        var areas = GameWindow.displays();
        if (!areas.isEmpty() && areas.stream().noneMatch(d -> d.holdsTitle(bounds))) {
            place(game.inspectionBounds(bounds));
        }
    }

    /** Move and size the second window in native units.
     * @param target desired visible rectangle
     */
    private void place(WindowBounds target) {
        SDL_SetWindowSize(handle, target.width(), target.height());
        SDL_SetWindowPosition(handle, target.x(), target.y());
        SDL_SyncWindow(handle);
        bounds = GameWindow.measure(handle, target);
    }

    /** Deliver map input only when this window owns focus.
     * @param event borrowed event already routed by window id
     * @param visit live inspection with the currently confirmed map
     * @return true when the user requested closure
     */
    boolean receive(SDL_Event event, WizardVisit visit) {
        switch (event.type()) {
            case SDL_EVENT_WINDOW_CLOSE_REQUESTED -> { return requestClose(); }
            case SDL_EVENT_WINDOW_FOCUS_LOST -> {
                downX = -1;
                canvas.unfocus();
                stamp = -1;
            }
            case SDL_EVENT_WINDOW_EXPOSED, SDL_EVENT_WINDOW_RESIZED, SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED -> stamp = -1;
            case SDL_EVENT_KEY_DOWN -> {
                if (!focused() || width == 0) return false;
                stamp = -1;
                if (canvas.editorKey(event.key().key(), event.key().mod())) return false;
                switch (event.key().key()) {
                    case SDLK_ESCAPE, SDLK_F10 -> { return !event.key().repeat() && requestClose(); }
                    case SDLK_UP -> canvas.pan(0, 1);
                    case SDLK_DOWN -> canvas.pan(0, -1);
                    case SDLK_LEFT -> canvas.pan(-1, 0);
                    case SDLK_RIGHT -> canvas.pan(1, 0);
                    case SDLK_HOME -> canvas.home(visit.start);
                    case SDLK_1 -> canvas.choose(WizardVisit.Mode.OVERVIEW);
                    case SDLK_2 -> canvas.choose(WizardVisit.Mode.DETAIL);
                    case SDLK_3 -> canvas.choose(WizardVisit.Mode.COMPLETE);
                    case SDLK_PLUS, SDLK_KP_PLUS -> canvas.wheel(1, 0, 0);
                    case SDLK_MINUS, SDLK_KP_MINUS -> canvas.wheel(-1, 0, 0);
                    default -> { }
                }
            }
            case SDL_EVENT_TEXT_INPUT, SDL_EVENT_TEXT_EDITING -> {
                if (focused()) {
                    stamp = -1;
                    canvas.editorText(event);
                }
            }
            case SDL_EVENT_MOUSE_MOTION -> {
                if (focused() && canvas.motion((int) event.motion().x(), (int) event.motion().y())) stamp = -1;
            }
            case SDL_EVENT_MOUSE_BUTTON_DOWN -> {
                if (focused() && event.button().button() == SDL_BUTTON_LEFT) {
                    downX = (int) event.button().x();
                    downY = (int) event.button().y();
                }
            }
            case SDL_EVENT_MOUSE_BUTTON_UP -> {
                if (event.button().button() != SDL_BUTTON_LEFT) return false;
                int x = (int) event.button().x();
                int y = (int) event.button().y();
                boolean captured = focused() && width > 0 && downX >= 0;
                int startX = downX;
                downX = -1;
                if (captured) {
                    stamp = -1;
                    if (Math.abs(startX - x) <= 6 && Math.abs(downY - y) <= 6) return canvas.click(x, y);
                    canvas.drag(startX, downY, x, y);
                }
            }
            case SDL_EVENT_MOUSE_WHEEL -> {
                if (focused() && width > 0 && event.wheel().y() != 0) {
                    stamp = -1;
                    canvas.wheel(event.wheel().y() > 0 ? 1 : -1,
                            (int) event.wheel().mouse_x(), (int) event.wheel().mouse_y());
                }
            }
            default -> { }
        }
        return false;
    }

    /** Put the workbench's discard prompt in front instead of silently abandoning it.
     * @return whether native closure may proceed
     */
    boolean requestClose() {
        stamp = -1;
        if (canvas.requestClose()) return true;
        SDL_RaiseWindow(handle);
        return false;
    }

    /** Check actual keyboard focus instead of trusting an old queued input event.
     * @return whether the wizard window owns input
     */
    private boolean focused() { return (SDL_GetWindowFlags(handle) & SDL_WINDOW_INPUT_FOCUS) != 0; }

    /** Paint changed content and restore the primary GL context before jME continues.
     * @param visit current privileged model
     * @param percent window UI preference
     * @return true if no presentation error occurred
     */
    boolean render(WizardVisit visit, int percent) {
        if ((SDL_GetWindowFlags(handle) & SDL_WINDOW_MINIMIZED) != 0) return true;
        try (var stack = MemoryStack.stackPush()) {
            var x = stack.mallocInt(1);
            var y = stack.mallocInt(1);
            if (!SDL_GetWindowSize(handle, x, y) || x.get(0) <= 0 || y.get(0) <= 0) return true;
            if (stamp == visit.getStamp() && percent == scale && width == x.get(0) && height == y.get(0)) return true;
            width = x.get(0);
            height = y.get(0);
        }
        int w = Math.min(width, RASTER_LIMIT);
        int h = Math.min(height, RASTER_LIMIT);
        if (image == null || image.getWidth() != w || image.getHeight() != h) {
            image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        }
        var graphics = image.createGraphics();
        try {
            graphics.scale((double) w / width, (double) h / height);
            canvas.paint(graphics, width, height, percent);
        } finally {
            graphics.dispose();
        }
        stamp = visit.getStamp();
        scale = percent;
        long primary = SDL_GL_GetCurrentWindow();
        long gl = SDL_GL_GetCurrentContext();
        try {
            return !visit.current() || publish(visit);
        } finally {
            restore(primary, gl);
        }
    }

    /** Copy one narrowly scoped frame to SDL and recheck before presenting it.
     * @param visit current inspection
     * @return true when the surface was published or its release retired
     */
    private boolean publish(WizardVisit visit) {
        var target = SDL_GetWindowSurface(handle);
        if (target == null) return false;
        int w = image.getWidth();
        int h = image.getHeight();
        var pixels = memAlloc(w * h * Integer.BYTES);
        SDL_Surface source = null;
        try {
            pixels.asIntBuffer().put(((DataBufferInt) image.getRaster().getDataBuffer()).getData());
            source = SDL_CreateSurfaceFrom(w, h, SDL_PIXELFORMAT_XRGB8888, pixels, w * Integer.BYTES);
            return source != null && SDL_BlitSurfaceScaled(source, null, target, null, SDL_SCALEMODE_NEAREST)
                    && (!visit.current() || SDL_UpdateWindowSurface(handle));
        } finally {
            if (source != null) SDL_DestroySurface(source);
            memFree(pixels);
        }
    }

    /** Record local position and camera without any map tiles, rows or references.
     * @return current wizard window preference
     */
    WizardPreference preference() {
        return new WizardPreference(GameWindow.measure(handle, bounds), canvas.getCentre(), canvas.getZoom());
    }

    /** SDL may switch its GL binding to present the map with hardware acceleration.
     * @param primary previous native window
     * @param gl previous GL binding
     * @throws IllegalStateException if there is no way to continue rendering safely
     */
    private static void restore(long primary, long gl) {
        if ((SDL_GL_GetCurrentContext() != gl || SDL_GL_GetCurrentWindow() != primary)
                && !SDL_GL_MakeCurrent(primary, gl)) {
            throw new IllegalStateException("Grafikkontext des Spiels konnte nicht wiederhergestellt werden.");
        }
    }

    /** Release the native surface without terminating jME or the account session. */
    @Override public void close() {
        long primary = SDL_GL_GetCurrentWindow();
        long gl = SDL_GL_GetCurrentContext();
        canvas.dispose();
        SDL_DestroyWindow(handle);
        image = null;
        restore(primary, gl);
    }
}
