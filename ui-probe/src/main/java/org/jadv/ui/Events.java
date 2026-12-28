package org.jadv.ui;

import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.SDLK_ESCAPE;
import static org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_ESCAPE;
import static org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_UNKNOWN;

/** Events sent to the process-local SDL queue, never to the OS input stream. */
final class Events {
    /** Test timestamp to distinguish generated events from actual input. */
    static final long TEST = 0x7fff_ffff_ffff_fff0L;
    /** Native test window. */
    private final int window;
    /** Keep native strings valid through polling and shutdown. */
    private final List<ByteBuffer> strings = new ArrayList<>();
    /** Count for checking the complete receive path. */
    int sent;

    /** Begin a fresh event stream.
     * @param window SDL window identifier
     * @throws IllegalArgumentException if no live window was assigned
     */
    Events(int window) {
        if (window == 0) {
            throw new IllegalArgumentException("Expected a live SDL window");
        }
        this.window = window;
    }

    /** Push one synthetic event.
     * @param type SDL event identifier
     * @param fill event-specific body
     * @throws IllegalStateException if SDL rejects the event
     */
    private void push(int type, Consumer<SDL_Event> fill) {
        try (var stack = MemoryStack.stackPush()) {
            var event = SDL_Event.calloc(stack).type(type);
            // The window ID is at the same offset for the event variants used here.
            event.window().windowID(window);
            event.common().timestamp(TEST);
            fill.accept(event);
            if (!SDL_PushEvent(event)) {
                throw new IllegalStateException("SDL rejected " + type);
            }
            sent++;
        }
    }

    /** Push a plain key press.
     * @param code SDL key code
     */
    void key(int code) {
        key(code, 0, false);
    }

    /** Push a modified or repeated press.
     * @param code SDL key code
     * @param mods modifier bits
     * @param repeat automatic repeat
     */
    void key(int code, int mods, boolean repeat) {
        int scan = code == SDLK_ESCAPE ? SDL_SCANCODE_ESCAPE : SDL_SCANCODE_UNKNOWN;
        push(SDL_EVENT_KEY_DOWN, e -> e.key().key(code).scancode(scan).mod((short) mods).down(true).repeat(repeat));
    }

    /** Supply a composed or provisional UTF-8 string.
     * @param commit final input if true
     * @param text synthetic text
     */
    void text(boolean commit, String text) {
        var bytes = MemoryUtil.memUTF8(text);
        strings.add(bytes);
        if (commit) {
            push(SDL_EVENT_TEXT_INPUT, e -> e.text().text(bytes));
        } else {
            push(SDL_EVENT_TEXT_EDITING, e -> e.edit().text(bytes));
        }
    }

    /** Push a button or motion in SDL window units.
     * @param type SDL mouse event
     * @param x horizontal offset
     * @param y vertical offset
     */
    void pointer(int type, int x, int y) {
        if (type == SDL_EVENT_MOUSE_MOTION) {
            push(type, e -> e.motion().x(x).y(y));
        } else {
            push(type, e -> e.button().button((byte) 1).x(x).y(y).down(type == SDL_EVENT_MOUSE_BUTTON_DOWN));
        }
    }

    /** Transfer focus away or back.
     * @param gained whether the virtual window gains focus
     */
    void focus(boolean gained) {
        push(gained ? SDL_EVENT_WINDOW_FOCUS_GAINED : SDL_EVENT_WINDOW_FOCUS_LOST, e -> {});
    }

    /** Free the UTF-8 storage after polling ends. */
    void dispose() {
        strings.forEach(MemoryUtil::memFree);
    }
}
