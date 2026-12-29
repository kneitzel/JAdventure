package org.jadv.client.workspace.tools;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Synthetic account form events and in-memory pixels only. Never open a native window or clipboard. */
@Tag("JADV-37") @Tag("JADV-69")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class EntryFieldTest {
    /** Exclude physical shortcuts for AltGr and keep exactly the text provided by SDL. */
    @Test void german() {
        var field = new EntryField(false, 128);
        field.focus(0, true);
        field.text("äöüß");
        field.key(SDLK_A, SDL_KMOD_LCTRL | SDL_KMOD_RALT);
        field.text("@");
        field.key(SDLK_A, SDL_KMOD_LCTRL | SDL_KMOD_MODE);
        field.editing("´");
        field.text("é");
        assertEquals("äöüß@é", field.value());
        assertFalse(field.composing());
    }

    /** Preserve joined emoji, combining marks and non-BMP characters as editing units. */
    @Test void graphemes() {
        var field = new EntryField(false, 128);
        field.focus(0, true);
        field.text("A👩‍🔬e\u0301🪶");
        field.key(SDLK_LEFT, 0);
        field.key(SDLK_BACKSPACE, 0);
        assertEquals("A👩‍🔬🪶", field.value());
        field.key(SDLK_LEFT, SDL_KMOD_SHIFT);
        field.text("ö");
        assertEquals("Aö🪶", field.value());
        field.key(SDLK_DELETE, 0);
        assertEquals("Aö", field.value());
        field.key(SDLK_HOME, 0);
        field.key(SDLK_RIGHT, SDL_KMOD_SHIFT);
        field.key(SDLK_DELETE, 0);
        assertEquals("ö", field.value());
        field.key(SDLK_END, 0);
        field.key(SDLK_BACKSPACE, 0);
        assertEquals("", field.value());
    }

    /** Replacement is all or nothing, including for paste over a pending selection. */
    @Test void validate() {
        var field = new EntryField(true, 5);
        field.focus(0, true);
        field.text("  ä  ");
        field.key(SDLK_A, SDL_KMOD_GUI);
        for (String invalid : List.of("1234🪶", "X\nY", "A\tB", "A\u2029B", "A\uD800")) {
            field.key(SDLK_V, SDL_KMOD_GUI, () -> invalid, s -> fail());
            assertTrue(field.rejected());
            assertEquals("  ä  ", field.value());
        }
        field.key(SDLK_V, SDL_KMOD_GUI, () -> "🪶123", s -> fail());
        assertFalse(field.rejected());
        assertEquals("🪶123", field.value());
        field.text("6");
        assertTrue(field.rejected());
        field.value("");
        assertFalse(field.rejected());
        assertEquals("", field.value());
    }

    /** Protect a pending selection, cancel composition and ignore events after losing focus. */
    @Test void preedit() {
        var field = new EntryField(false, 128);
        field.value("A!");
        field.focus(0, true);
        field.key(SDLK_LEFT, SDL_KMOD_SHIFT);
        field.editing("´");
        assertTrue(field.composing());
        field.key(SDLK_BACKSPACE, 0);
        field.key(SDLK_V, SDL_KMOD_CTRL, () -> fail(), s -> fail());
        field.press(0);
        field.drag(500);
        field.key(SDLK_ESCAPE, 0);
        assertFalse(field.composing());
        assertEquals("A!", field.value());
        field.editing("´");
        field.text("é");
        assertEquals("Aé", field.value());
        field.editing("´");
        field.focus(0, false);
        field.text("ø");
        field.editing("ø");
        field.key(SDLK_BACKSPACE, 0);
        assertFalse(field.composing());
        assertEquals("Aé", field.value());
    }

    /** Copy and cut the selected range only. Keep the old value when the write fails. */
    @Test void clipboard() {
        var field = new EntryField(false, 128);
        field.focus(0, true);
        field.text("München");
        field.key(SDLK_LEFT, SDL_KMOD_SHIFT);
        field.key(SDLK_LEFT, SDL_KMOD_SHIFT);
        var copied = new StringBuilder();
        field.key(SDLK_C, SDL_KMOD_CTRL, () -> fail(), s -> {
            copied.append(s);
            return true;
        });
        assertEquals("en", copied.toString());
        field.key(SDLK_X, SDL_KMOD_GUI, () -> fail(), s -> false);
        assertEquals("München", field.value());
        field.key(SDLK_X, SDL_KMOD_GUI, () -> fail(), s -> s.equals("en"));
        assertEquals("Münch", field.value());
        field.key(SDLK_V, SDL_KMOD_CTRL, copied::toString, s -> fail());
        assertEquals("München", field.value());
    }

    /** Equal grapheme counts must paint identical masks, including during composition. */
    @Test void password() {
        var field = new EntryField(true, 256);
        field.focus(0, true);
        field.value("abc");
        int[] first = draw(field);
        field.value("A🪶e\u0301");
        assertArrayEquals(first, draw(field));
        field.editing("a");
        int[] provisional = draw(field);
        assertFalse(Arrays.equals(first, provisional));
        field.editing("👩‍🔬");
        assertArrayEquals(provisional, draw(field));
        field.key(SDLK_ESCAPE, 0);
        field.key(SDLK_A, SDL_KMOD_CTRL);
        assertFalse(Arrays.equals(first, draw(field)));
        field.key(SDLK_C, SDL_KMOD_CTRL, () -> fail(), s -> fail());
        field.key(SDLK_X, SDL_KMOD_GUI, () -> fail(), s -> fail());
        assertEquals("A🪶e\u0301", field.value());
        assertFalse(field.toString().contains(field.value()));
    }

    /** Drag across a whole field, then select a middle grapheme in either display mode. */
    @Test void pointer() {
        for (boolean secret : List.of(true, false)) {
            var field = new EntryField(secret, 256);
            field.focus(0, true);
            field.value("ä🪶");
            draw(field);
            field.press(445);
            field.drag(0);
            field.text("MMM");
            assertEquals("MMM", field.value());
            var font = new Font(Font.SANS_SERIF, Font.PLAIN, 19);
            var metrics = new FontRenderContext(null, true, true);
            double advance = font.getStringBounds(secret ? "•" : "M", metrics).getWidth();
            field.press(10 + (int) Math.round(2 * advance));
            field.drag(10 + (int) Math.round(advance));
            field.text("!");
            assertEquals("M!M", field.value());
            field.press(445);
            field.drag(0);
            field.key(SDLK_BACKSPACE, 0);
            assertEquals("", field.value());
        }
    }

    /** A clipped long line scrolls to the caret. Preserve hit coordinates at both ends. */
    @Test void scroll() {
        var field = new EntryField(false, 256);
        field.focus(0, true);
        field.value("W".repeat(90));
        int[] end = draw(field);
        field.press(448);
        field.text("!");
        assertTrue(field.value().endsWith("!"));
        field.key(SDLK_HOME, 0);
        assertFalse(Arrays.equals(end, draw(field)));
        field.press(0);
        field.text("?");
        assertTrue(field.value().startsWith("?"));
        field.value("");
        assertTrue(Arrays.stream(draw(field)).anyMatch(pixel -> pixel != 0));
        field.focus(0, false);
        assertTrue(Arrays.stream(draw(field)).allMatch(pixel -> pixel == 0));
    }

    /** Render at double density with a margin to detect overflow.
     * @param field field to render
     * @return pixels of this isolated render
     */
    private static int[] draw(EntryField field) {
        var image = new BufferedImage(960, 120, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            g.scale(2, 2);
            field.draw(g, 16, 10, 448, 40);
        } finally {
            g.dispose();
        }
        int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < pixels.length; i++) {
            if (pixels[i] != 0) assertTrue(i % 960 >= 32 && i % 960 < 928 && i / 960 >= 20 && i / 960 < 100);
        }
        return pixels;
    }
}
