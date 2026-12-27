package org.jadv.probe;

import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.sdl.SDL_Surface;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLError.SDL_GetError;
import static org.lwjgl.sdl.SDLHints.*;
import static org.lwjgl.sdl.SDLSurface.*;
import static org.lwjgl.sdl.SDLVideo.*;

/** Native 2D view of a synthetic tile map, owned by the main SDL thread. */
final class MapWindow implements AutoCloseable {
    /** Current SDL window, zero when closed. */
    private long handle;
    /** Leftmost visible tile in the map camera. */
    private int origin;

    /**
     * Open a fresh view with its own camera.
     * @throws IllegalStateException if already open or SDL cannot create or activate the window
     */
    void open() {
        if (handle != 0) {
            throw new IllegalStateException("Map already open");
        }
        origin = 0;
        handle = SDL_CreateWindow("JAdventure · Map", 320, 240,
                SDL_WINDOW_RESIZABLE | SDL_WINDOW_HIGH_PIXEL_DENSITY);
        if (handle == 0 || !SDL_SetWindowPosition(handle, 540, 80) || !SDL_RaiseWindow(handle)) {
            throw new IllegalStateException("Map creation failed: " + SDL_GetError());
        }
    }

    /**
     * Cocoa needs texture presentation. Use SDL OpenGL textures there and CPU surfaces elsewhere.
     * @throws IllegalStateException if SDL rejects the surface configuration
     */
    MapWindow() {
        String driver = System.getProperty("os.name").startsWith("Mac") ? "opengl" : "0";
        if (!SDL_SetHint(SDL_HINT_FRAMEBUFFER_ACCELERATION, driver)) {
            throw new IllegalStateException("Cannot select map surface: " + SDL_GetError());
        }
    }

    /**
     * Identify the current map even after a close and reopen.
     * @return SDL identity or zero for a closed window
     */
    int id() {
        return handle == 0 ? 0 : SDL_GetWindowID(handle);
    }

    /**
     * Obtain the native handle for focus and bounds checks.
     * @return the active SDL window handle
     * @throws IllegalStateException if the view is closed
     */
    long handle() {
        if (handle == 0) {
            throw new IllegalStateException("Map is closed");
        }
        return handle;
    }

    /** Pan the map one tile to the right, independently of the 3D camera. */
    void pan() {
        origin++;
    }

    /**
     * Reacquire the surface after any resize, draw terrain and locate the bright tile in pixels.
     * @return zero-based bright tile column, or -1 if absent
     * @throws IllegalStateException if a surface operation fails, the marker is ambiguous
     *     or SDL cannot restore the primary GL context
     */
    int render() {
        long game = SDL_GL_GetCurrentWindow();
        long context = SDL_GL_GetCurrentContext();
        try {
            return paint();
        } finally {
            restore(game, context);
        }
    }

    /**
     * Return control to jME if SDL used a texture renderer for this surface.
     * @param game primary window
     * @param context primary GL context
     * @throws IllegalStateException if SDL cannot rebind the context
     */
    private static void restore(long game, long context) {
        if (SDL_GL_GetCurrentContext() != context && !SDL_GL_MakeCurrent(game, context)) {
            throw new IllegalStateException("Cannot restore world context: " + SDL_GetError());
        }
    }

    /**
     * Draw the four visible columns in the SDL surface and publish the result.
     * @return zero-based bright tile column, or -1 if absent
     * @throws IllegalStateException if a surface operation fails or the marker is ambiguous
     */
    private int paint() {
        SDL_Surface surface = SDL_GetWindowSurface(handle);
        if (surface == null) {
            throw new IllegalStateException("Missing map surface: " + SDL_GetError());
        }
        try (var stack = MemoryStack.stackPush()) {
            var rect = SDL_Rect.malloc(stack);
            int size = Math.min(surface.w() / 4, surface.h() / 3);
            int water = SDL_MapSurfaceRGB(surface, (byte) 20, (byte) 45, (byte) 80);
            int land = SDL_MapSurfaceRGB(surface, (byte) 35, (byte) 115, (byte) 80);
            int beacon = SDL_MapSurfaceRGB(surface, (byte) 255, (byte) 195, (byte) 80);
            fill(surface, null, water);
            for (int x = 0; x < 4; x++) {
                for (int y = 0; y < 3; y++) {
                    int worldX = x + origin;
                    if ((worldX + y) % 3 != 1) {
                        rect.set(x * size + 2, y * size + 2, size - 4, size - 4);
                        fill(surface, rect, worldX == 2 && y == 1 ? beacon : land);
                    }
                }
            }
            var red = stack.malloc(1);
            int column = -1;
            for (int x = 0; x < 4; x++) {
                if (!SDL_ReadSurfacePixel(surface, x * size + size / 2, size + size / 2, red, null, null, null)) {
                    throw new IllegalStateException("Map sample failed: " + SDL_GetError());
                }
                if (Byte.toUnsignedInt(red.get(0)) > 200) {
                    if (column != -1) {
                        throw new IllegalStateException("Ambiguous map marker");
                    }
                    column = x;
                }
            }
            if (!SDL_UpdateWindowSurface(handle)) {
                throw new IllegalStateException("Map update failed: " + SDL_GetError());
            }
            return column;
        }
    }

    /**
     * Draw one tile or clear the background.
     * @param surface current output
     * @param rect rectangle or null for the full surface
     * @param colour pixel value in the window format
     * @throws IllegalStateException if SDL rejects the fill
     */
    private static void fill(SDL_Surface surface, SDL_Rect rect, int colour) {
        if (!SDL_FillSurfaceRect(surface, rect, colour)) {
            throw new IllegalStateException("Map fill failed: " + SDL_GetError());
        }
    }

    /**
     * Release the map and its associated surface. May be called again.
     * @throws IllegalStateException if the primary context cannot be restored
     */
    @Override
    public void close() {
        if (handle != 0) {
            long game = SDL_GL_GetCurrentWindow();
            long context = SDL_GL_GetCurrentContext();
            SDL_DestroyWindow(handle);
            handle = 0;
            origin = 0;
            restore(game, context);
        }
    }
}
