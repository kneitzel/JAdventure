package org.jadv.client.combat;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.extension.Wizard.data;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Independent combat visits with synthetic releases, no native window or network. */
@Tag("JADV-97")
@NoArgsConstructor(access = AccessLevel.PACKAGE)
final class BattlePanelTest {
    /** Minimum expanded tool body with a nonzero offset. */
    private static final Box BODY = new Box(12, 8, 196, 78);
    /** Complete personal summary, independent of the selected target. */
    private static final String STATUS = "Im Kampf · Erholung 800 ms · Waffe 1200 ms\nLeben 120 / 150 · Mana 110";
    /** Enemy summary deliberately absent from the log. */
    private static final String TARGET = "Drache · NPC · Leben 95 · Bedrohung 12 · Versuch aktiv · Phase 2";
    /** One uninterrupted stay. */
    private final BattlePanel battle = new BattlePanel();

    /** Build the combat subset of a server response.
     * @param status personal resources and phase
     * @param reference decimal permission, empty when absent
     * @param events chronological private results
     * @return complete snapshot
     */
    private static Struct state(String status, String reference, Struct... events) {
        return data("status", status, "reference", reference, "target", reference.isEmpty() ? "" : TARGET,
                "lines", List.of(events));
    }

    /** Create a private event without numeric protobuf coercion.
     * @param sequence assigned event number
     * @param line summary
     * @return one wire record
     */
    private static Struct event(long sequence, String line) {
        return data("sequence", Long.toString(sequence), "line", line);
    }

    /** Build a personally released dragon.
     * @param reference current viewer key
     * @param action confirmed pose
     * @return view without hidden data
     */
    private static Actor dragon(long reference, String action) {
        return new Actor(Game.ACCOUNT_DRAGON, 2, 1, 0, action, .1, Set.of(), null, reference, -1);
    }

    /** Name, opaque display identity and reference cannot replace each other. */
    @Test @Tag("JADV-88") void grants() {
        var original = dragon(7, "walk");
        var replacement = dragon(8, "walk");
        var shared = new Actor(Game.ACCOUNT_DRAGON, 2, 1, 0, "walk", .1, Set.of(), null, 0, 0, 7);
        var other = new Actor(Game.ACCOUNT_DRAGON, 2, 1, 0, "walk", .1, Set.of(), null, 7, -1, 9);
        var reply = state(STATUS, "7");
        assertTrue(battle.update(reply, original, List.of(original)));
        assertEquals(STATUS, battle.status());
        assertEquals(TARGET, battle.target());
        assertFalse(battle.contains("Bedrohung"));
        assertFalse(battle.update(reply, original, List.of(dragon(7, "run"))));
        assertTrue(battle.update(reply, replacement, List.of(original, replacement)));
        assertEquals("", battle.target());
        battle.update(reply, original, List.of(original));
        assertEquals("", battle.target());
        battle.update(state(STATUS, "7"), original, List.of(original));
        assertEquals(TARGET, battle.target());
        battle.update(reply, original, List.of(other));
        assertEquals("", battle.target());
        battle.update(state(STATUS, "7"), original, List.of(shared));
        assertEquals("", battle.target());
        battle.update(state(STATUS, "0"), shared, List.of(shared));
        assertEquals("", battle.target());
        battle.update(state(STATUS, "8"), replacement, List.of(replacement));
        assertEquals(TARGET, battle.target());
        assertTrue(battle.update(null, null, List.of()));
        assertEquals("", battle.target());
        assertEquals("", battle.status());
        assertFalse(battle.update(null, null, List.of()));
    }

    /** One attack grants only the attacker a hit value. Replayed polls and poses add nothing. */
    @Test @Tag("JADV-89") void personalResults() {
        var observer = new BattlePanel();
        var strike = new Actor("Falk2", 1, 2, 0, "attack", .1, Set.of(), null, 3, 0);
        var block = new Actor("Falk2", 1, 2, 0, "block", .1, Set.of(), null, 3, 0);
        var self = new Actor("Falk2", 1, 2, 0, "block", .1, Set.of(), null);
        var shared = new Actor(Game.ACCOUNT_DRAGON, 1, 2, 0, "attack", .1, Set.of(), null, 0, 0, 6);
        long number = 1L << 53;
        var first = event(number, "Block");
        var second = event(number + 1, "Trefferwert 12");
        battle.update(state("Geste 300 ms", "", first), null, List.of(self));
        observer.update(state("Friedlich", ""), null, List.of(block, shared));
        assertTrue(observer.contains("Falk2 · Block"));
        assertFalse(observer.contains("Biss"));
        assertEquals(1, battle.matches());
        for (int i = 0; i < 3; i++) {
            battle.update(state(STATUS, "", first, second), null, List.of());
            observer.update(state("Friedlich", ""), null, List.of(strike));
        }
        assertTrue(observer.contains("Falk2 · Angriff"));
        assertEquals(2, observer.matches());
        assertEquals(2, battle.matches());
        assertEquals(STATUS, battle.status());
        for (var panel : List.of(battle, observer)) {
            assertTrue(panel.key(SDLK_TAB, 0, false));
            var field = panel.field();
            field.focus(0, true);
            field.text("tReFfErWeRt");
        }
        assertEquals(1, battle.matches());
        assertEquals(0, observer.matches());
        assertFalse(observer.contains("Trefferwert"));
        battle.update(null, null, List.of());
        battle.update(state("Bereit", "", second), null, List.of());
        assertEquals(1, battle.matches());
        battle.update(state("Bereit", "", event(number + 2, "Trefferwert 12")), null, List.of());
        assertEquals(2, battle.matches());
    }

    /** Hiding the private status while keeping personal sight does not restart a gesture. */
    @Test void hiddenTab() {
        var actors = List.of(dragon(2, "fly"));
        var shown = state("Bereit", "");
        battle.update(shown, null, actors);
        battle.update(null, null, actors);
        battle.update(shown, null, actors);
        assertEquals(1, battle.matches());
    }

    /** Flight, landing, harmless fire and the attack warning all have distinct confirmed poses. */
    @Test void visiblePhases() {
        for (String action : List.of("fly", "fly", "land", "land", "walk", "fire", "attack")) {
            battle.update(null, null, List.of(dragon(2, action)));
        }
        assertEquals(4, battle.matches());
        assertTrue(battle.contains("Drache · Flug"));
        assertTrue(battle.contains("Drache · Landung"));
        assertTrue(battle.contains("Drache · Feuer · harmlos"));
        assertTrue(battle.contains("Drache · Angriff · Biss"));
        battle.update(null, null, List.of());
        battle.update(null, null, List.of(dragon(3, "attack")));
        assertEquals(5, battle.matches());
    }

    /** Replayed personal results stay retired after newer public observations fill the history. */
    @Test void bounded() {
        var event = event(1, "Trefferwert 30");
        battle.update(state(STATUS, "", event), null, List.of());
        for (int i = 1; i <= 200; i++) battle.update(null, null, List.of(dragon(i, "fly")));
        assertFalse(battle.contains("Trefferwert"));
        battle.update(state(STATUS, "", event), null, List.of());
        assertFalse(battle.contains("Trefferwert"));
        assertEquals(200, battle.matches());
        assertEquals(0, new BattlePanel().matches());
    }

    /** Paint the narrowest regular tool at double pixel density.
     * @return complete tool image including the tabs
     */
    private int[] draw() {
        var image = new BufferedImage(448, 192, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            g.scale(2, 2);
            battle.draw(g, BODY);
        } finally {
            g.dispose();
        }
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (!BODY.contains(x / 2, y / 2)) assertEquals(0, image.getRGB(x, y));
            }
        }
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** Verify independent wrapping, text composition and exclusive pointer focus at minimum size. */
    @Test @Tag("JADV-88") void controls() {
        var actor = dragon(9, "attack");
        battle.update(state(STATUS, "9", event(1, "Trefferwert 3")), actor, List.of(actor));
        var first = draw();
        assertTrue(battle.key(SDLK_PAGEDOWN, 0, false));
        assertFalse(Arrays.equals(first, draw()));
        battle.scroll(Integer.MIN_VALUE);
        assertArrayEquals(first, draw());
        battle.click(BODY, 172, 20);
        draw();
        battle.click(new Box(0, 0, 200, 80), 60, 75);
        assertNull(battle.field());
        battle.click(BODY, 60, 75);
        var editor = battle.field();
        editor.focus(0, true);
        editor.text("Trefferwert");
        assertEquals(1, battle.matches());
        draw();
        battle.press(BODY, 35);
        battle.drag(BODY, 500);
        editor.text("Biss");
        assertEquals("Biss", editor.value());
        assertEquals(1, battle.matches());
        editor.editing("´");
        battle.key(SDLK_TAB, 0, false);
        assertSame(editor, battle.field());
        assertTrue(battle.key(SDLK_ESCAPE, 0, false));
        assertFalse(editor.composing());
        assertSame(editor, battle.field());
        assertTrue(battle.key(SDLK_ESCAPE, 0, false));
        assertNull(battle.field());
        editor.focus(0, false);
        assertTrue(battle.key(SDLK_LEFT, 0, false));
        draw();
        assertFalse(battle.key(SDLK_TAB, SDL_KMOD_CTRL, false));
        assertFalse(battle.key(SDLK_ESCAPE, 0, false));
        assertTrue(battle.key(SDLK_TAB, 0, false));
        assertSame(editor, battle.field());
        assertEquals("Biss", editor.value());
    }
}
