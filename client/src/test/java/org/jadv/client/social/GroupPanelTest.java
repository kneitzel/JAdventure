package org.jadv.client.social;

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

/** Group navigation and withdrawal on synthetic personal releases, without an SDL window. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class GroupPanelTest {
    /** Minimum tool minus title and borders. */
    private static final Box SMALL = new Box(22, 32, Tools.MIN_WIDTH - 4, Tools.MIN_HEIGHT - Tools.TITLE - 2);
    /** Even narrower than the normal dock. */
    private static final Box NARROW = new Box(20, 20, 180, 78);
    /** Commands accepted by the synthetic session. */
    private final List<Struct> sent = new ArrayList<>();
    /** Notices including hidden invitations. */
    private final List<String> notices = new ArrayList<>();
    /** Single visit under test. */
    private final GroupPanel panel = new GroupPanel(sent::add, notices::add);

    /** Build a public seat with optional values supplied even on an offline row to test redaction.
     * @param state connection state
     * @return public seat including a position and thousandths
     */
    private static Struct seat(String state) {
        return data("seat", 2, "name", "Arno", "state", state, "role", "Mitglied", "race", "Mensch",
                "x", 13.5, "y", 1, "area", "Grenzland", "combat", "Im Kampf", "effects", "Heilung",
                "vitals", List.of(data("name", "Leben", "current", 41500, "max", 50000),
                        data("name", "Mana", "current", 0, "max", 20000),
                        data("name", "Ausdauer", "current", 100, "max", 10000)));
    }

    /** Complete reply with no membership or a two-person group.
     * @param grouped whether to include a second player
     * @param offer current invitation key, blank for none
     * @return synthetic social response
     */
    private static Struct reply(boolean grouped, String offer) {
        var self = data("seat", 1, "name", "Ada", "state", "Online", "role", "Leitung", "race", "Mensch");
        return data("self", "Ada", "logging", "", "messages", List.of(),
                "members", grouped ? List.of(self, seat("Online")) : List.of(),
                "offers", offer.isEmpty() ? List.of() : List.of(data("kind", "Einladung", "key", offer, "name", "Nia")),
                "following", grouped ? "Folgen aktiv" : "", "symbol", grouped ? "3" : "",
                "pins", grouped ? List.of(data("name", "Arno", "label", "Gefahr", "x", 1, "y", 3)) : List.of());
    }

    /** Render an offscreen hit map in logical coordinates.
     * @param body available tool space
     */
    private void draw(Box body) {
        var g = new BufferedImage(300, 240, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            panel.draw(g, body);
        } finally {
            g.dispose();
        }
    }

    /** Traverse controls from the current selection.
     * @param count number of forward steps
     */
    private void tab(int count) {
        for (int i = 0; i < count; i++) {
            assertTrue(panel.key(SDLK_TAB, 0, false));
            draw(SMALL);
        }
    }

    /** Activate the current control once and ignore the repeat. */
    private void enter() {
        assertTrue(panel.key(SDLK_RETURN, 0, false));
        assertTrue(panel.key(SDLK_RETURN, 0, true));
    }

    /** Only explicit online fields can appear. Current fractions never report a false zero. */
    @Test
    void publicDetails() {
        assertEquals(List.of("13,5 / 1,0", "Im Kampf · Grenzland", "Leben 41 / 50", "Mana 0 / 20",
                "Ausdauer <1 / 10", "Heilung"), GroupPanel.details(seat("Online")));
        for (String state : List.of("Getrennt", "Reserviert")) assertTrue(GroupPanel.details(seat(state)).isEmpty());
        assertTrue(GroupPanel.details(data("state", "Online")).isEmpty());
        var hidden = seat("Online").toBuilder().removeFields("x").removeFields("y").build();
        assertEquals("Im Kampf · Grenzland", GroupPanel.details(hidden).getFirst());
    }

    /** A position grant, a connection and leadership can each disappear before activation. */
    @Test
    void permissions() {
        var online = reply(true, "");
        var self = org.jadv.protocol.extension.Wizard.rows(online, "members").getFirst();
        var hidden = seat("Online").toBuilder().removeFields("x").removeFields("y").build();
        panel.update(online);
        panel.suggest("ARNO");
        tab(2);
        panel.update(online.toBuilder().putAllFields(data("members", List.of(self, hidden)).getFieldsMap()).build());
        enter();
        assertTrue(sent.isEmpty());
        assertEquals("Position nicht freigegeben.", notices.getLast());
        panel.update(online);
        enter();
        assertEquals(data("action", "follow", "name", "ARNO"), sent.removeLast());
        tab(4);
        panel.update(online.toBuilder().putAllFields(data("members", List.of(self, seat("Getrennt"))).getFieldsMap()).build());
        enter();
        assertTrue(sent.isEmpty());
        assertTrue(notices.getLast().contains("verbundenes"));
        var member = self.toBuilder().putAllFields(data("role", "Mitglied").getFieldsMap()).build();
        panel.update(online.toBuilder().putAllFields(data("members", List.of(member, seat("Online"))).getFieldsMap()).build());
        enter();
        assertTrue(sent.isEmpty());
    }

    /** Release loss and a departing member clear the address. Manual entries and offers stay distinct. */
    @Test
    void withdrawal() {
        for (var next : java.util.Arrays.asList(reply(false, ""), null, data("messages", List.of()))) {
            assertTrue(panel.update(reply(true, "")));
            panel.blur();
            tab(6);
            enter();
            enter();
            assertEquals(data("action", "follow", "name", "Arno"), sent.removeLast());
            assertTrue(panel.update(next));
            assertFalse(panel.update(next));
            panel.click(SMALL, SMALL.x() + 40, SMALL.y() + 13);
            panel.blur();
            tab(1);
            assertEquals("", panel.field().value());
            enter();
            assertTrue(sent.isEmpty());
        }
        panel.update(reply(true, ""));
        panel.suggest("Berta");
        panel.field().focus(0, true);
        panel.key(SDLK_A, SDL_KMOD_GUI, false);
        panel.field().text("Handeingabe");
        panel.update(null);
        assertEquals("Handeingabe", panel.field().value());
        enter();
        assertTrue(sent.isEmpty());
        panel.update(reply(false, ""));
        enter();
        assertEquals(List.of(data("action", "invite", "name", "Handeingabe")), sent);
    }

    /** A replacement offer with the same sender cannot inherit keyboard selection or stale click areas. */
    @Test
    void offers() {
        panel.update(reply(false, "old"));
        assertFalse(panel.update(reply(false, "old")));
        assertEquals(List.of("Einladung · Nia · Ansicht → Gruppe"), notices);
        tab(4);
        panel.update(reply(false, "new"));
        panel.click(SMALL, SMALL.x() + 40, SMALL.y() + 39);
        enter();
        assertTrue(sent.isEmpty());
        assertEquals(2, notices.size());
        panel.blur();
        tab(4);
        panel.click(SMALL, SMALL.x() + 40, SMALL.y() + 39);
        assertEquals(data("action", "accept", "key", "new"), sent.removeLast());
        tab(1);
        enter();
        assertEquals(data("action", "decline", "key", "new"), sent.removeLast());
        panel.update(null);
        enter();
        assertTrue(sent.isEmpty());
    }

    /** Commands use the current visit, explicit names, server offer keys and valid signal labels. */
    @Test
    void keyboardActions() {
        panel.update(reply(false, ""));
        panel.suggest("Arno");
        enter();
        tab(2);
        enter();
        panel.update(reply(true, ""));
        panel.blur();
        tab(4);
        enter();
        tab(3);
        enter();
        for (int i = 0; i < 4; i++) {
            tab(1);
            enter();
        }
        for (String meaning : List.of("Treffen", "Gefahr", "Hier")) {
            tab(1);
            enter();
            assertEquals(meaning, panel.pin());
        }
        for (int i = 0; i < 6; i++) {
            tab(1);
            enter();
        }
        assertEquals(List.of(data("action", "invite", "name", "Arno"), data("action", "request", "name", "Arno"),
                data("action", "stop"), data("action", "delegate", "name", "Arno"),
                data("action", "remove", "name", "Arno"), data("action", "restrict"), data("action", "open"),
                data("action", "dissolve"), data("action", "symbol", "label", "1"),
                data("action", "symbol", "label", "2"), data("action", "symbol", "label", "3"),
                data("action", "leave"), data("action", "suppress"), data("action", "allow")), sent);
    }

    /** IME owns Enter and Tab while composing. Escape cancels preedit before ending selection. */
    @Test
    void editing() {
        panel.update(reply(false, ""));
        draw(NARROW);
        panel.click(NARROW, 44, 33);
        var field = panel.field();
        field.focus(0, true);
        field.text("Nia");
        field.editing("ä");
        panel.click(NARROW, 44, 59);
        enter();
        tab(1);
        assertTrue(sent.isEmpty());
        assertSame(field, panel.field());
        assertTrue(panel.key(SDLK_ESCAPE, 0, false));
        assertFalse(field.composing());
        draw(NARROW);
        panel.press(NARROW, NARROW.x() + 6);
        panel.drag(NARROW, NARROW.x() + 200);
        field.text("Änne");
        enter();
        assertEquals(List.of(data("action", "invite", "name", "Änne")), sent);
        field.text("\n");
        enter();
        assertEquals(1, sent.size());
        assertTrue(panel.key(SDLK_ESCAPE, 0, false));
        assertNull(panel.field());
        assertFalse(panel.key(SDLK_ESCAPE, 0, false));
        assertTrue(panel.key(SDLK_TAB, SDL_KMOD_SHIFT, false));
        enter();
        assertEquals(data("action", "allow"), sent.getLast());
    }

    /** Wheel navigation reaches actions in narrow tools. Resize invalidates the old hit map. */
    @Test
    void pointer() {
        panel.update(reply(false, ""));
        panel.suggest("Nia");
        draw(SMALL);
        panel.click(NARROW, 130, 59);
        assertTrue(sent.isEmpty());
        draw(NARROW);
        panel.click(NARROW, 130, 59);
        assertEquals(data("action", "request", "name", "Nia"), sent.removeLast());
        for (int i = 0; i < 4; i++) {
            panel.scroll(1);
            draw(NARROW);
        }
        panel.click(NARROW, 55, 59);
        assertEquals(List.of(data("action", "suppress")), sent);
    }

    /** A busy transport must not clear the address or report successful submission. */
    @Test
    void refusal() {
        var busy = new GroupPanel(command -> false, notices::add);
        busy.update(reply(false, ""));
        busy.suggest("Nia");
        busy.key(SDLK_KP_ENTER, 0, false);
        assertEquals("Nia", busy.field().value());
        assertEquals(List.of("Gruppe beschäftigt."), notices);
    }
}
