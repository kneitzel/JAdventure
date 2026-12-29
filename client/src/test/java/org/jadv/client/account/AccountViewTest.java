package org.jadv.client.account;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.session.facade.AccountSession;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.client.account.AccountForm.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Headless traversal uses the same controls and painter as the game window. */
@Tag("JADV-37") @Tag("JADV-40") @Tag("JADV-69")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class AccountViewTest {
    /** Isolated profile for every test. */
    @TempDir Path home;

    /** Render one frame.
     * @param view current form
     */
    private static void paint(AccountView view) {
        var g = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            view.paint(g);
        } finally {
            g.dispose();
        }
    }

    /** Composition remains private to one field and commands require a full gesture. */
    @Test void composition() {
        var session = new AccountSession(home);
        try (var form = new AccountView(0, session, StartMenu.Options.parse())) {
            assertFalse(form.key(SDLK_ESCAPE, 0, false));
            paint(form);
            form.key(SDLK_TAB, 0, false);
            form.input("ä", false);
            form.key(SDLK_TAB, 0, false);
            form.key(SDLK_RETURN, 0, false);
            form.pointer(80, REGISTER.getTop() + 10, true);
            form.pointer(80, REGISTER.getTop() + 10, false);
            assertFalse(form.key(SDLK_ESCAPE, 0, false));
            assertEquals("", form.name());
            form.input("Wölfin", true);
            assertEquals("Wölfin", form.name());
            assertEquals(AccountSession.Page.ENTRY, session.page());
            form.pointer(80, HOME.getTop() + 10, true);
            form.cancel();
            assertFalse(form.pointer(80, HOME.getTop() + 10, false));
            form.pointer(80, HOME.getTop() + 10, true);
            assertTrue(form.pointer(80, HOME.getTop() + 10, false));
        }
    }

    /** Invalid login attempts and edits to the destination discard the previous secret.
     * @throws java.io.IOException on test history failure
     */
    @Test void server() throws java.io.IOException {
        var profile = Files.createDirectory(home.resolve(".jadventure"));
        var file = profile.resolve("servers.txt");
        Files.writeString(file, "ws://localhost:9000\nws://localhost:9001\n");
        var session = new AccountSession(home);
        var options = StartMenu.Options.parse("--server=ws://localhost:9002");
        assertTrue(options.explicitServer());
        try (var form = new AccountView(0, session, options)) {
            paint(form);
            form.key(SDLK_RETURN, 0, false);
            form.input("Mira", true);
            form.key(SDLK_RETURN, 0, false);
            form.input("synthetische Eingabe", true);
            assertTrue(form.hasPassword());
            form.pointer(450, RECENT.getTop() + 5, true);
            form.pointer(450, RECENT.getTop() + 5, false);
            assertFalse(form.hasPassword());
            form.key(SDLK_A, SDL_KMOD_CTRL, false);
            form.input("ws://name@localhost:9000", true);
            form.key(SDLK_TAB, 0, false);
            form.key(SDLK_TAB, 0, false);
            form.input("synthetische Eingabe", true);
            form.key(SDLK_RETURN, 0, true);
            form.key(SDLK_RETURN, SDL_KMOD_ALT, false);
            assertTrue(form.hasPassword());
            form.key(SDLK_RETURN, 0, false);
            assertFalse(form.hasPassword());
            assertTrue(session.status().startsWith("Serveradresse prüfen"));
            assertEquals(session.history(), Files.readAllLines(file));
            form.input("x".repeat(257), true);
            form.key(SDLK_RETURN, 0, false);
            assertEquals(AccountSession.Page.ENTRY, session.page());
            assertFalse(form.hasPassword());
        }
    }

    /** The default response declines a takeover. A mandatory change has no roster command. */
    @Test void authority() {
        assertEquals(List.of(CANCEL, TAKEOVER), screen(AccountSession.Page.OFFER, false, false).controls());
        assertEquals(List.of(CANCEL), screen(AccountSession.Page.RECOVERING, false, false).controls());
        assertEquals(List.of(CURRENT, NEXT, CHANGE, LOGOUT), screen(AccountSession.Page.ACCOUNT, true, true).controls());
        assertEquals(HEROES, screen(AccountSession.Page.ACCOUNT, false, false).controls().getFirst());
        assertTrue(SERVER.hit(490, SERVER.getTop(), false));
        assertFalse(SERVER.hit(490, SERVER.getTop(), true));
        assertTrue(RECENT.hit(490, SERVER.getTop(), true));
        assertFalse(RECENT.hit(490, SERVER.getTop() + 40, true));
    }
}
