package org.jadv.client.workspace.tools;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.FontRenderContext;
import java.awt.font.TextHitInfo;
import java.awt.font.TextLayout;
import java.text.BreakIterator;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.client.render.model.Clip;

import static org.lwjgl.sdl.SDLClipboard.*;
import static org.lwjgl.sdl.SDLKeyboard.*;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLProperties.*;

/** Single-line SDL editor. The caret and selection count whole graphemes, even inside a password. */
@RequiredArgsConstructor(access = AccessLevel.PUBLIC)
@Accessors(fluent = true)
public final class EntryField {
    /** Left and right inset in logical units. */
    private static final int PAD = 10;
    /** Local logical font shared by pointer mapping and the overlay. */
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 19);
    /** Measure in design units independently of the overlay's pixel density. */
    private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);
    /** Mask text and preedit, and prohibit both copy and cut. */
    private final boolean password;
    /** Maximum committed UTF-16 length, matching the server's String.length checks. */
    private final int maxLength;
    /** Committed input only. Never log this value. */
    @Getter(AccessLevel.PUBLIC)
    private String value = "";
    /** Whether the last replacement failed validation. Block submission until corrected. */
    @Getter(AccessLevel.PUBLIC)
    private boolean rejected;
    /** UTF-16 offset of each grapheme boundary, including the end. */
    private int[] offsets = {0};
    /** Moving selection endpoint. */
    private int caret;
    /** Fixed endpoint during Shift selection or dragging. */
    private int anchor;
    /** Provisional display replacing the selection until commit or cancellation. */
    private String preview = "";
    /** Whether this field owns text events. */
    private boolean focused;
    /** Borrowed SDL window while focused, zero for isolated tests. */
    private long window;
    /** Horizontal scroll distance in logical units. */
    private float scroll;

    /** Load or clear a complete value, leaving the caret at the end.
     * @param text single-line input, rejected as a unit if invalid
     */
    public void value(String text) {
        preview = "";
        replace(0, value.length(), text);
    }

    /** Transfer ownership of SDL text events. Release the previous owner first.
     * @param handle live SDL window or zero to avoid native calls
     * @param active whether to acquire focus
     */
    public void focus(long handle, boolean active) {
        if (focused == active && (!active || handle == window)) return;
        if (window != 0) {
            if (composing()) SDL_ClearComposition(window);
            SDL_StopTextInput(window);
        }
        preview = "";
        focused = active && (handle == 0 || startInput(handle));
        window = focused ? handle : 0;
        if (active && !focused) System.err.println("Texteingabe nicht verfügbar.");
    }

    /** Request a non-predictive keyboard and tell SDL when the input is sensitive.
     * @param handle live window
     * @return whether the configured text input started
     */
    private boolean startInput(long handle) {
        int props = SDL_CreateProperties();
        if (props == 0) return false;
        try {
            return SDL_SetBooleanProperty(props, SDL_PROP_TEXTINPUT_AUTOCORRECT_BOOLEAN, false)
                    && SDL_SetNumberProperty(props, SDL_PROP_TEXTINPUT_CAPITALIZATION_NUMBER, SDL_CAPITALIZE_NONE)
                    && SDL_SetNumberProperty(props, SDL_PROP_TEXTINPUT_TYPE_NUMBER,
                            password ? SDL_TEXTINPUT_TYPE_TEXT_PASSWORD_HIDDEN : SDL_TEXTINPUT_TYPE_TEXT)
                    && SDL_StartTextInputWithProperties(handle, props);
        } finally {
            SDL_DestroyProperties(props);
        }
    }

    /** Check for provisional input.
     * @return whether the form must defer focus changes and submission to the input method */
    public boolean composing() {
        return !preview.isEmpty();
    }

    /** Show provisional input without changing the committed value or selection.
     * @param preedit provisional SDL text, empty on cancellation
     */
    public void editing(String preedit) {
        if (focused) preview = password ? "•".repeat(boundaries(preedit).length - 1) : preedit;
    }

    /** Insert one SDL commit or paste as a whole.
     * @param text committed text or null on clipboard failure
     */
    public void text(String text) {
        if (!focused) return;
        preview = "";
        if (text != null && !text.isEmpty()) replace(start(), end(), text);
    }

    /** Locate the lower boundary regardless of drag direction.
     * @return UTF-16 start of the selected range */
    private int start() {
        return offsets[Math.min(anchor, caret)];
    }

    /** Locate the upper boundary regardless of drag direction.
     * @return UTF-16 end of the selected range */
    private int end() {
        return offsets[Math.max(anchor, caret)];
    }

    /** Locate editing stops independently of glyph coverage on the local device.
     * @param text single-line input
     * @return offsets from zero through the text length
     */
    private static int[] boundaries(String text) {
        var breaks = BreakIterator.getCharacterInstance(Locale.ROOT);
        breaks.setText(text);
        return IntStream.iterate(breaks.first(), i -> i != BreakIterator.DONE, i -> breaks.next()).toArray();
    }

    /** Map a code-unit position to a whole character, including a newly joined sequence.
     * @param offset UTF-16 position in the committed text
     * @return index of the boundary at or immediately after that position
     */
    private int boundary(int offset) {
        int index = Arrays.binarySearch(offsets, offset);
        return index >= 0 ? index : -index - 1;
    }

    /** Replace a committed range without truncating, trimming or normalising a credential.
     * @param from first UTF-16 offset to replace
     * @param to first offset to preserve after the range
     * @param insertion replacement or empty to delete
     */
    private void replace(int from, int to, String insertion) {
        rejected = insertion.length() > maxLength - (value.length() - (to - from))
                || insertion.codePoints().anyMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.SURROGATE || c == 0x2028 || c == 0x2029);
        if (rejected) return;
        value = value.substring(0, from) + insertion + value.substring(to);
        offsets = boundaries(value);
        caret = anchor = boundary(from + insertion.length());
        if (value.isEmpty()) scroll = 0;
    }

    /** Route editing commands to the live clipboard only with an attached window.
     * @param key SDL key code
     * @param modifiers SDL modifier bits
     */
    public void key(int key, int modifiers) {
        key(key, modifiers, () -> window == 0 ? null : SDL_GetClipboardText(),
                s -> window != 0 && SDL_SetClipboardText(s));
    }

    /** Process editing commands. Leave printable characters, including AltGr, to SDL text input.
     * @param key SDL key code
     * @param modifiers SDL modifier bits
     * @param read clipboard reader
     * @param write clipboard writer reporting success
     */
    public void key(int key, int modifiers, Supplier<String> read, Predicate<String> write) {
        if (!focused) return;
        if (composing()) {
            if (key == SDLK_ESCAPE && (window == 0 || SDL_ClearComposition(window))) preview = "";
            return;
        }
        boolean shift = (modifiers & SDL_KMOD_SHIFT) != 0;
        int last = offsets.length - 1;
        if ((modifiers & (SDL_KMOD_CTRL | SDL_KMOD_GUI)) != 0 && (modifiers & (SDL_KMOD_ALT | SDL_KMOD_MODE)) == 0) {
            switch (key) {
                case SDLK_A -> {
                    anchor = 0;
                    caret = last;
                }
                case SDLK_C, SDLK_X -> {
                    if (password || anchor == caret) return;
                    boolean copied = write.test(value.substring(start(), end()));
                    if (copied && key == SDLK_X) replace(start(), end(), "");
                }
                case SDLK_V -> text(read.get());
                default -> { }
            }
            return;
        }
        switch (key) {
            case SDLK_HOME -> caret = 0;
            case SDLK_END -> caret = last;
            case SDLK_LEFT -> caret = !shift && anchor != caret ? Math.min(anchor, caret) : Math.max(0, caret - 1);
            case SDLK_RIGHT -> caret = !shift && anchor != caret ? Math.max(anchor, caret) : Math.min(last, caret + 1);
            case SDLK_BACKSPACE, SDLK_DELETE -> {
                if (anchor == caret) anchor = key == SDLK_BACKSPACE ? Math.max(0, caret - 1) : Math.min(last, caret + 1);
                replace(start(), end(), "");
            }
            default -> { return; }
        }
        if (!shift) anchor = caret;
    }

    /** Start a selection using the same measurement as the renderer.
     * @param x pointer distance from the left field edge
     */
    public void press(int x) {
        if (!focused || composing()) return;
        drag(x);
        anchor = caret;
    }

    /** Move the selection endpoint, including beyond a clipped edge.
     * @param x pointer distance from the left field edge
     */
    public void drag(int x) {
        if (!focused || composing() || value.isEmpty()) return;
        int hit = layout(display()).hitTestChar(x - PAD + scroll, 0).getInsertionIndex();
        caret = password ? hit : boundary(hit);
    }

    /** Format the text before any layout or hit test.
     * @return committed display text, one bullet per whole password character */
    private String display() {
        return password ? "•".repeat(offsets.length - 1) : value;
    }

    /** Shape visible characters only.
     * @param visible displayed text
     * @return layout with an initial caret position even on an empty line
     */
    private static TextLayout layout(String visible) {
        return new TextLayout(visible.isEmpty() ? " " : visible, FONT, METRICS);
    }

    /** Clip the field, follow the caret and highlight either selection or provisional input.
     * @param g overlay context
     * @param x field left
     * @param y field top
     * @param width field width including padding
     * @param height field height
     */
    public void draw(Graphics2D g, int x, int y, int width, int height) {
        String visible = display();
        int left = password ? Math.min(anchor, caret) : start();
        int right = password ? Math.max(anchor, caret) : end();
        int cursor = password ? caret : offsets[caret];
        if (composing()) {
            visible = visible.substring(0, left) + preview + visible.substring(right);
            cursor = right = left + preview.length();
        }
        TextLayout layout = layout(visible);
        float at = layout.getCaretInfo(TextHitInfo.leading(cursor))[0];
        int space = Math.max(1, width - 2 * PAD - 2);
        scroll = Math.clamp(scroll, Math.max(0, at - space), at);
        scroll = Math.min(scroll, Math.max(0, layout.getAdvance() - space));
        Graphics2D line = (Graphics2D) g.create();
        try {
            line.clipRect(x + PAD, y, space + 2, height);
            line.translate(x + PAD - scroll, y + (height + layout.getAscent() - layout.getDescent()) / 2);
            if (focused && left != right) {
                line.setColor(new Color(composing() ? 0xffcd79 : 0x9bd5de));
                line.fill(layout.getLogicalHighlightShape(left, right));
            }
            line.setColor(new Color(0x192f37));
            layout.draw(line, 0, 0);
            if (focused) line.fillRect(Math.round(at), -18, 2, 23);
        } finally {
            line.dispose();
        }
    }
}
