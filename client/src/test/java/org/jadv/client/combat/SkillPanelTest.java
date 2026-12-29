package org.jadv.client.combat;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.extension.Wizard.data;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Exercise the owner's skill tool with synthetic private releases and no native window. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class SkillPanelTest {
    /** Smallest expanded tool minus title and borders. */
    private static final Box SMALL = new Box(22, 32, Tools.MIN_WIDTH - 4, Tools.MIN_HEIGHT - Tools.TITLE - 2);
    /** Exact learned rank. */
    private static final String LEARNED = "Erlernt/Atemholen/1";
    /** One particular item, independent of other rings with the same label. */
    private static final String RING = "ring-a/Atemholen/2";
    /** Automatic bonus supplied by the same item. */
    private static final Struct PASSIVE = data("selection", "ring-a/Ruhiger Atem/1", "name", "Ruhiger Atem 1 · Ring",
            "passive", true, "wait", 0, "cost", "Passiv · +5 Ausdauer beim Atemholen");
    /** Selections forwarded to the session. */
    private final List<String> sent = new ArrayList<>();
    /** Local feedback collected independently of server results. */
    private final List<String> notices = new ArrayList<>();
    /** One visit and its own shortcut. */
    private final SkillPanel panel = new SkillPanel(sent::add, notices::add);

    /** Build an active rank, including two possible sources with identical captions.
     * @param key exact grant
     * @param wait remaining milliseconds
     * @return owner rank
     */
    private static Struct rank(String key, int wait) {
        boolean learned = key.equals(LEARNED);
        return data("selection", key, "name", learned ? "Atemholen 1 · Erlernt" : "Atemholen 2 · Ring",
                "passive", false, "wait", wait, "cost", learned ? "10 Mana" : "20 Mana");
    }

    /** Create a private response.
     * @param choices released grants in display order
     * @return full server shape
     */
    private static Struct reply(Struct... choices) {
        return data("skills", List.of(choices), "resources", "Mana 110 / 120 · reserviert 0\nAusdauer 110 / 120 · reserviert 0",
                "message", "", "preparing", "");
    }

    /** Paint offscreen, with a nonzero origin like a floating group.
     * @param body available logical rectangle
     */
    private void draw(Box body) {
        var g = new BufferedImage(420, 400, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            panel.draw(g, body);
        } finally {
            g.dispose();
        }
    }

    /** Traverse one control and redraw the minimum view. */
    private void tab() {
        assertTrue(panel.key(SDLK_TAB, 0, false));
        draw(SMALL);
    }

    /** Press the first displayed rank under the filter. */
    private void pressRank() {
        draw(SMALL);
        panel.click(SMALL, SMALL.x() + 40, SMALL.y() + 39);
    }

    /** Drop in the fixed area between the resize handles. */
    private void drop() {
        panel.release(SMALL, SMALL.x() + 60, SMALL.y() + 65);
    }

    /** Reservations, cast preparation and the next confirmed balances replace each other. */
    @Test
    void resources() {
        var pending = data("skills", List.of(rank(LEARNED, 0)), "preparing", "Atemholen", "message", "",
                "resources", "Mana 120 / 120 · reserviert 10\nAusdauer 90 / 120 · reserviert 0");
        assertTrue(panel.update(pending));
        assertFalse(panel.update(pending));
        assertEquals(List.of("Vorbereitung · Atemholen", "Mana 120 / 120 · reserviert 10",
                "Ausdauer 90 / 120 · reserviert 0"), panel.details());
        assertTrue(panel.update(reply(rank(LEARNED, 5000))));
        assertEquals(List.of("Mana 110 / 120 · reserviert 0", "Ausdauer 110 / 120 · reserviert 0"), panel.details());
        draw(SMALL);
        for (int i = 0; i < 12; i++) {
            panel.key(SDLK_DOWN, 0, false);
            draw(SMALL);
        }
        panel.update(null);
        assertTrue(panel.details().isEmpty());
    }

    /** A cooldown refresh during drag preserves identity. Neither a drop nor a blocked click casts. */
    @Test
    void refreshedDrag() {
        assertFalse(panel.bound());
        assertEquals("", panel.shortcut());
        panel.update(reply(rank(RING, 5000)));
        pressRank();
        panel.update(reply(rank(RING, 3001)));
        draw(SMALL);
        drop();
        assertTrue(panel.bound());
        assertEquals("Atemholen 2 · Ring · 4 s", panel.shortcut());
        assertFalse(panel.quick());
        pressRank();
        panel.release(SMALL, SMALL.x() + 40, SMALL.y() + 39);
        assertTrue(notices.getLast().contains("Noch nicht bereit"));
        assertTrue(sent.isEmpty());
        panel.update(reply(rank(RING, 1)));
        assertFalse(panel.quick());
        panel.update(reply(rank(RING, 0)));
        assertTrue(panel.quick());
        draw(SMALL);
        panel.click(SMALL, SMALL.x() + 60, SMALL.y() + 65);
        drop();
        drop();
        assertEquals(List.of(RING, RING), sent);
    }

    /** A different ring never inherits either the binding or a pending gesture. */
    @Test
    void withdrawal() {
        var old = reply(rank(RING, 0));
        var replacement = reply(rank("ring-b/Atemholen/2", 0), rank(LEARNED, 0));
        panel.update(old);
        pressRank();
        panel.update(replacement);
        panel.update(old);
        drop();
        assertFalse(panel.bound());
        pressRank();
        drop();
        panel.update(replacement);
        assertTrue(panel.bound());
        assertEquals("Rang nicht verfügbar", panel.shortcut());
        assertFalse(panel.quick());
        panel.key(SDLK_RETURN, 0, false);
        assertTrue(sent.isEmpty());
        panel.update(old);
        assertTrue(panel.quick());
        assertEquals(List.of(RING), sent);
    }

    /** A press on an unavailable binding must not take effect when the source returns before release. */
    @Test
    void missingAtPress() {
        panel.update(reply(rank(RING, 0)));
        pressRank();
        drop();
        panel.update(reply());
        draw(SMALL);
        panel.click(SMALL, SMALL.x() + 60, SMALL.y() + 65);
        panel.update(reply(rank(RING, 0)));
        draw(SMALL);
        drop();
        assertTrue(sent.isEmpty());
        assertTrue(panel.quick());
        assertEquals(List.of(RING), sent);
    }

    /** Filtering, text composition and key repeats cannot activate other ranks or the wrong source. */
    @Test
    void keyboard() {
        var spell = data("selection", "Technik/Heilung", "name", "Heilung", "passive", false, "wait", 0, "cost", "6 Mana");
        panel.update(reply(rank(LEARNED, 0), spell, rank(RING, 0), PASSIVE));
        tab();
        var input = panel.field();
        input.focus(0, true);
        input.editing("ä");
        tab();
        assertSame(input, panel.field());
        input.text("aTEMholen 2");
        tab();
        assertNull(panel.field());
        input.focus(0, false);
        panel.key(SDLK_RETURN, SDL_KMOD_SHIFT, false);
        assertTrue(panel.bound());
        assertTrue(sent.isEmpty());
        panel.key(SDLK_RETURN, 0, false);
        panel.key(SDLK_RETURN, 0, true);
        panel.key(SDLK_SPACE, 0, true);
        assertEquals(List.of(RING), sent);
        panel.blur();
        tab();
        panel.field().value("Heilung");
        tab();
        panel.key(SDLK_SPACE, 0, false);
        assertTrue(panel.quick());
        assertEquals(List.of(RING, "Technik/Heilung", RING), sent);
        assertFalse(panel.extra());
        tab();
        panel.key(SDLK_KP_ENTER, 0, false);
        assertTrue(panel.extra());
        panel.key(SDLK_KP_ENTER, 0, true);
        assertTrue(panel.extra());
        panel.blur();
        tab();
        panel.field().value("eRlErNt");
        tab();
        panel.key(SDLK_RETURN, 0, false);
        assertEquals(LEARNED, sent.getLast());
    }

    /** Passive benefits can be inspected with either input method but never cast or bound. */
    @Test
    void passive() {
        panel.update(reply(PASSIVE));
        pressRank();
        drop();
        panel.key(SDLK_RETURN, SDL_KMOD_SHIFT, false);
        panel.key(SDLK_RETURN, 0, false);
        assertFalse(panel.bound());
        assertTrue(sent.isEmpty());
        assertTrue(notices.getLast().contains("automatisch"));
    }

    /** A partial or contradictory release invalidates the prior controls and all private details. */
    @Test
    void invalidRelease() {
        var valid = rank(RING, 0);
        for (var bad : List.of(reply(valid, valid), reply(valid, data("selection", "other")),
                reply(valid.toBuilder().removeFields("passive").build()), reply(rank(RING, -1)),
                reply(valid.toBuilder().putAllFields(data("wait", 1.5).getFieldsMap()).build()),
                reply(valid.toBuilder().putAllFields(data("name", "").getFieldsMap()).build()))) {
            panel.update(reply(valid));
            pressRank();
            panel.update(bad);
            drop();
            assertTrue(panel.details().isEmpty());
            assertFalse(panel.bound());
            assertTrue(sent.isEmpty());
        }
    }

    /** Hit areas are tied to the last painted geometry and cancelled on focus or capture loss. */
    @Test
    void pointer() {
        panel.update(reply(rank(LEARNED, 0)));
        pressRank();
        panel.cancel();
        drop();
        pressRank();
        panel.blur();
        drop();
        pressRank();
        panel.key(SDLK_ESCAPE, 0, false);
        drop();
        pressRank();
        draw(new Box(40, 48, 260, 200));
        drop();
        assertFalse(panel.bound());
        assertTrue(sent.isEmpty());
        pressRank();
        panel.release(SMALL, SMALL.x() + 30, SMALL.y() + 39);
        assertEquals(List.of(LEARNED), sent);
        panel.scroll(-1);
        draw(SMALL);
        panel.click(SMALL, SMALL.x() + 30, SMALL.y() + 13);
        assertNotNull(panel.field());
        panel.field().focus(0, true);
        panel.field().text("Heilung");
        panel.press(SMALL, SMALL.x() + 4);
        panel.drag(SMALL, SMALL.x() + SMALL.width());
        panel.field().text("Atemholen");
        assertEquals("Atemholen", panel.field().value());
        panel.click(SMALL, SMALL.x() + 30, SMALL.y() + 39);
        drop();
        assertFalse(panel.bound());
    }
}
