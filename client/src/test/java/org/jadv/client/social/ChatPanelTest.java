package org.jadv.client.social;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** One synthetic visit per test. No native input, network, system clipboard or stored messages. */
@Tag("JADV-86") @Tag("JADV-88")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class ChatPanelTest {
    /** Smaller than the minimum expanded width, at its actual minimum height. */
    private static final Box BODY = new Box(11, 6, 180, 78);
    /** Complete release of an active group with logging disabled. */
    private static final Struct READY = data("logging", "Chatprotokoll aus", "members", List.of(data("name", "Mira")));
    /** Requests admitted to a simulated queue. */
    private final List<Struct> sent = new ArrayList<>();
    /** Local feedback is separate from delivered lines. */
    private final List<String> feedback = new ArrayList<>();
    /** Simulate a full queue. */
    private boolean full;
    /** Visit under test. */
    private final ChatPanel chat = new ChatPanel(request -> !full && sent.add(request), feedback::add);

    /** Paint at double density with a margin on either side of the actual tool.
     * @param body available area
     * @return tool pixels
     */
    private int[] draw(Box body) {
        var image = new BufferedImage(2 * (body.x() + body.width() + 10), 2 * (body.y() + body.height() + 10),
                BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            graphics.scale(2, 2);
            chat.draw(graphics, body);
        } finally {
            graphics.dispose();
        }
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (!body.contains(x / 2, y / 2)) assertEquals(0, image.getRGB(x, y));
            }
        }
        return image.getRGB(body.x() * 2, body.y() * 2, body.width() * 2, body.height() * 2, null, 0, body.width() * 2);
    }

    /** Mimic the desk's transfer after a keyboard or pointer action.
     * @param before previous editor or null
     */
    private void transfer(EntryField before) {
        if (before != null && before != chat.field()) before.focus(0, false);
        if (chat.field() != null) chat.field().focus(0, true);
    }

    /** Send one or more distinct keys to the focused tool.
     * @param keys SDL key codes
     */
    private void keys(int... keys) {
        for (int key : keys) {
            var before = chat.field();
            assertTrue(chat.key(key, 0, false));
            transfer(before);
        }
    }

    /** Test first click selection in tool coordinates.
     * @param x horizontal offset within the narrow body
     * @param y vertical offset within the narrow body
     */
    private void click(int x, int y) {
        var before = chat.field();
        chat.click(BODY, BODY.x() + x, BODY.y() + y);
        transfer(before);
        chat.press(BODY, BODY.x() + x);
    }

    /** Ensure the operator disclosure precedes editing and remains readable to the end. */
    @Test void disclosure() {
        draw(BODY);
        keys(SDLK_RETURN);
        assertNull(chat.field());
        assertTrue(chat.update(data("members", List.of(), "logging", "Protokoll · " + "X".repeat(480) + " Ende")));
        keys(SDLK_RETURN);
        assertNull(chat.field());
        var first = draw(BODY);
        chat.scroll(Integer.MAX_VALUE);
        assertFalse(Arrays.equals(first, draw(BODY)));
        keys(SDLK_PAGEUP);
        chat.scroll(Integer.MIN_VALUE);
        assertArrayEquals(first, draw(BODY));
        keys(SDLK_ESCAPE);
        draw(BODY);
        keys(SDLK_TAB);
        chat.field().text("Gruppenentwurf");
        keys(SDLK_RETURN);
        assertTrue(sent.isEmpty());
        assertFalse(feedback.isEmpty());
        assertTrue(chat.update(null));
        assertNull(chat.field());
        assertFalse(chat.update(null));
        draw(BODY);
        click(25, 65);
        assertNull(chat.field());
        assertTrue(chat.update(READY));
        draw(BODY);
        keys(SDLK_RETURN);
        assertEquals("Gruppenentwurf", chat.field().value());
    }

    /** German composition, AltGr, selection, cancel and paste remain in the current draft. */
    @Test void german() {
        chat.update(READY);
        draw(BODY);
        keys(SDLK_TAB, SDLK_TAB);
        var input = chat.field();
        input.text("äöüß");
        assertTrue(chat.key(SDLK_A, SDL_KMOD_CTRL | SDL_KMOD_RALT, false));
        input.text("@");
        input.editing("´");
        keys(SDLK_RETURN, SDLK_TAB);
        click(140, 65);
        assertTrue(sent.isEmpty());
        assertSame(input, chat.field());
        keys(SDLK_ESCAPE);
        assertFalse(input.composing());
        input.editing("´");
        input.text("é");
        keys(SDLK_ESCAPE);
        assertNull(chat.field());
        keys(SDLK_RETURN);
        assertEquals("äöüß@é", chat.field().value());
        assertTrue(chat.key(SDLK_A, SDL_KMOD_GUI, false));
        input.key(SDLK_V, SDL_KMOD_GUI, () -> " Grüße aus Köln ", ignored -> fail());
        full = true;
        keys(SDLK_RETURN);
        assertEquals(" Grüße aus Köln ", input.value());
        full = false;
        assertTrue(chat.key(SDLK_RETURN, 0, true));
        assertTrue(chat.key(SDLK_KP_ENTER, SDL_KMOD_SHIFT, false));
        assertTrue(sent.isEmpty());
        keys(SDLK_KP_ENTER);
        assertEquals(List.of(data("action", "chat", "channel", "GROUP", "name", "", "body", "Grüße aus Köln")), sent);
        assertEquals("", input.value());
    }

    /** Rejected replacements cannot silently submit the previous value. Count code points after stripping. */
    @Test void boundaries() {
        chat.update(READY);
        draw(BODY);
        keys(SDLK_RETURN);
        var input = chat.field();
        input.text("alt");
        for (String invalid : List.of("Zeile\numbruch", "x".repeat(1001), "x\u007f")) {
            input.text(invalid);
            assertTrue(input.rejected());
            keys(SDLK_RETURN);
            assertEquals("alt", input.value());
        }
        input.value("ä".repeat(501));
        keys(SDLK_RETURN);
        assertTrue(sent.isEmpty());
        String limit = "🪶".repeat(500);
        input.value(limit);
        keys(SDLK_RETURN);
        assertEquals(limit, text(sent.getFirst(), "body"));
        input.value(" " + "ü".repeat(500) + " ");
        keys(SDLK_RETURN);
        assertEquals("ü".repeat(500), text(sent.getLast(), "body"));
    }

    /** Keep whispers private when switching to speech. Submit mute operations by name only. */
    @Test void destinations() {
        chat.update(READY);
        draw(BODY);
        keys(SDLK_TAB, SDLK_RIGHT, SDLK_RIGHT, SDLK_TAB);
        var name = chat.field();
        name.text("Mira");
        name.text("x".repeat(65));
        keys(SDLK_RETURN);
        chat.field().text("privat");
        keys(SDLK_RETURN);
        assertTrue(sent.isEmpty());
        assertSame(name, chat.field());
        name.value("Mira");
        assertTrue(chat.key(SDLK_TAB, SDL_KMOD_SHIFT, false));
        transfer(name);
        keys(SDLK_RIGHT, SDLK_TAB);
        assertEquals("", chat.field().value());
        chat.field().text("Robin");
        keys(SDLK_RETURN, SDLK_ESCAPE, SDLK_TAB, SDLK_RIGHT, SDLK_TAB, SDLK_RETURN);
        keys(SDLK_ESCAPE, SDLK_TAB, SDLK_LEFT, SDLK_LEFT, SDLK_LEFT, SDLK_TAB);
        assertEquals("", chat.field().value());
        chat.field().text("öffentlich");
        keys(SDLK_RETURN, SDLK_ESCAPE, SDLK_TAB, SDLK_RIGHT, SDLK_TAB, SDLK_RETURN);
        assertEquals("privat", chat.field().value());
        keys(SDLK_RETURN);
        assertEquals(List.of(data("action", "ignore", "name", "Robin"), data("action", "unignore", "name", "Robin"),
                data("action", "chat", "channel", "SAY", "name", "", "body", "öffentlich"),
                data("action", "chat", "channel", "WHISPER", "name", "Mira", "body", "privat")), sent);
    }

    /** Match first press, drag, narrow field locations and invalidated button hits. */
    @Test void pointer() {
        chat.update(READY);
        draw(BODY);
        click(10, 12);
        draw(BODY);
        click(10, 12);
        click(145, 65);
        assertTrue(feedback.isEmpty());
        draw(BODY);
        click(24, 65);
        chat.field().text("Mira");
        click(80, 65);
        chat.field().text("alt");
        draw(BODY);
        chat.blur();
        click(73, 65);
        chat.drag(BODY, BODY.x() + 180);
        chat.field().text("neu");
        click(145, 65);
        assertEquals(data("action", "chat", "channel", "WHISPER", "name", "Mira", "body", "neu"), sent.getFirst());
        draw(new Box(12, 4, Tools.MIN_WIDTH - 4, Tools.MIN_HEIGHT - Tools.TITLE - 2));
        draw(new Box(12, 4, 258, 104));
        draw(new Box(12, 4, 510, 160));
    }

    /** Render only the authorised transcript and reflow a long message all the way to its first line. */
    @Test void transcript() {
        chat.update(READY);
        var empty = draw(BODY);
        var row = data("channel", "SYSTEM", "name", "System", "body", "Freigabe");
        assertFalse(chat.update(READY.toBuilder().putAllFields(data("messages", List.of(row)).getFieldsMap()).build()));
        assertArrayEquals(empty, draw(BODY));
        assertTrue(chat.history(List.of(row)));
        assertFalse(chat.history(List.of(row)));
        var system = draw(BODY);
        assertFalse(Arrays.equals(empty, system));
        var longLine = data("channel", "SAY", "name", "Mira", "body", "W".repeat(496) + "Ende");
        assertTrue(chat.history(List.of(row, longLine)));
        var end = draw(BODY);
        chat.scroll(Integer.MIN_VALUE);
        var first = draw(BODY);
        assertFalse(Arrays.equals(first, end));
        keys(SDLK_DOWN);
        assertFalse(Arrays.equals(first, draw(BODY)));
        keys(SDLK_UP);
        assertArrayEquals(first, draw(BODY));
        chat.scroll(Integer.MAX_VALUE);
        assertArrayEquals(end, draw(BODY));
        assertTrue(chat.history(List.of()));
        assertArrayEquals(empty, draw(BODY));
    }
}
