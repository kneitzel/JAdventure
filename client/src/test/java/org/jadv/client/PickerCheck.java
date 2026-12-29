package org.jadv.client;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import org.jadv.client.account.AccountForm;
import org.jadv.client.account.AccountView;
import org.jadv.client.account.CharacterPicker;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;

import static org.jadv.client.account.AccountForm.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Traverse the displayed character form against the temporary server before filling the roster. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class PickerCheck {
    /** Shared timeouts, synthetic login and diagnostic limits. */
    private final AccountCheck accounts;
    /** Current test connection. */
    private final AccountSession session = new AccountSession();
    /** Offscreen drawing surface. */
    private final Graphics2D graphics = new BufferedImage(CharacterPicker.WIDTH, HEIGHT,
            BufferedImage.TYPE_INT_ARGB).createGraphics();
    /** No native keyboard, clipboard or user profile. */
    private final AccountView view = new AccountView(0, session, StartMenu.Options.parse());

    /** Start with no characters, correct an invalid name and delete only after a second confirmation.
     * @throws InterruptedException if cancelled
     */
    void run() throws InterruptedException {
        try (view) {
            accounts.login(session, "Robin", System.getenv("JADV_TEST_ROBIN"));
            frame();
            press(HEROES);
            roster("geladen");
            press(NEW);
            view.input("Verworfen", true);
            press(DISCARD);
            press(NEW);
            view.input("1Ungültig", true);
            press(CLASS);
            for (var control : CharacterPicker.PREVIEW) press(control);
            if (session.page() != Page.ROSTER || !session.roster().heroes().isEmpty()) {
                throw new AssertionError("Unexpected change from preview");
            }
            press(CREATE);
            roster("Zeichen");
            if (view.getFocus() != PUBLIC_NAME) throw new AssertionError("Lost form");
            view.key(SDLK_A, SDL_KMOD_CTRL, false);
            view.input("Probe", true);
            press(CREATE);
            roster("erstellt");
            var hero = session.roster().heroes().getFirst();
            if (!hero.vocation().equals("mage") || !hero.name().equals("Probe")) {
                throw new AssertionError("Lost class on correction");
            }
            press(CHOOSE);
            roster("ausgewählt");
            if (!hero.id().equals(session.roster().selected())) throw new AssertionError("Missing server selection");
            press(REMOVE);
            roster("bestätigen");
            if (view.getFocus() != KEEP || !hero.equals(session.deletion())) throw new AssertionError("Wrong offer");
            view.key(SDLK_TAB, 0, false);
            view.key(SDLK_RETURN, 0, false);
            if (session.page() != Page.ROSTER) throw new AssertionError("Invisible confirmation");
            frame();
            view.key(SDLK_RETURN, SDL_KMOD_ALT, false);
            if (session.page() != Page.ROSTER) throw new AssertionError("Modified confirmation");
            view.key(SDLK_ESCAPE, 0, false);
            frame();
            roster("behalten");
            if (!session.roster().heroes().contains(hero)) throw new AssertionError("Cancelled deletion");
            press(REMOVE);
            roster("bestätigen");
            press(DELETE);
            roster("gelöscht");
            if (!session.roster().heroes().isEmpty()) throw new AssertionError("Deletion not committed");
            press(BACK);
            press(LOGOUT);
            accounts.await(session, Page.ENTRY, "Abgemeldet");
        } finally {
            graphics.dispose();
        }
    }

    /** Render one frame before accepting keyboard actions. */
    private void frame() {
        view.tick();
        view.paint(graphics);
    }

    /** Wait for a correlated roster reply and repaint.
     * @param message expected status fragment
     * @throws InterruptedException if cancelled
     */
    private void roster(String message) throws InterruptedException {
        accounts.await(session, Page.ROSTER, message);
        frame();
    }

    /** Navigate only visible targets and separate focus from confirmation by a frame.
     * @param action expected button
     */
    private void press(AccountForm action) {
        for (int i = 0; i < AccountForm.values().length && view.getFocus() != action; i++) {
            view.key(SDLK_TAB, 0, false);
        }
        if (view.getFocus() != action) throw new AssertionError("Missing control " + action);
        frame();
        view.key(SDLK_RETURN, 0, false);
        frame();
    }
}
