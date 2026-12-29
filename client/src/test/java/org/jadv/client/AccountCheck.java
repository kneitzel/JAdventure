package org.jadv.client;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.account.AccountForm;
import org.jadv.client.account.AccountView;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.protocol.codec.Roster;

import static org.lwjgl.sdl.SDLKeycode.*;

/** JADV-37/40/42/69. Exercise the game controller on one thread with real loopback connections. */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class AccountCheck {
    /** Server launched by the isolated test runner. */
    private final String server;
    /** Replacement for the one-time password, reused after the restart. */
    private final String admin = System.getenv("JADV_TEST_ADMIN");
    /** Password after a voluntary change. */
    private final String robin = System.getenv("JADV_TEST_ROBIN");
    /** Independent account for the longer outage. */
    private final String mira = System.getenv("JADV_TEST_MIRA");
    /** Reject disclosures without forwarding the diagnostic text to the caller. */
    private final List<String> secrets = System.getenv().entrySet().stream()
            .filter(entry -> entry.getKey().startsWith("JADV_TEST_"))
            .map(java.util.Map.Entry::getValue).toList();

    /** Check only the fresh profile or its restart, with no external addresses or command-line passwords.
     * @param args loopback port and phase selected by the test runner
     * @throws IOException if the local connection refusal probe cannot reserve a port
     * @throws IllegalArgumentException for an unrecognised phase or nonnumeric port
     * @throws IllegalStateException when the test profile guard is absent
     * @throws InterruptedException if the test is stopped
     */
    public static void main(String[] args) throws IOException, InterruptedException {
        var check = loopback(args[0]);
        switch (args[1]) {
            case "create" -> {
                check.create();
                check.form(null, "");
            }
            case "return" -> check.revisit();
            default -> throw new IllegalArgumentException("Unknown test phase");
        }
    }

    /** Restrict both live drivers to the runner's profile and local endpoint.
     * @param port decimal port of the test server
     * @return account fixture for this phase
     * @throws NumberFormatException for an invalid decimal port
     * @throws IllegalStateException if the runner has not designated the profile
     */
    static AccountCheck loopback(String port) {
        if (!System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
            throw new IllegalStateException("Disposable profile required");
        }
        return new AccountCheck("ws://127.0.0.1:" + Integer.parseInt(port));
    }

    /** Traverse the rendered account actions in a disposable profile without an OS clipboard.
     * @param address edited address, or null to reuse the successful history
     * @param error expected rejection or empty on success
     * @throws InterruptedException if the test is stopped
     */
    private void form(String address, String error) throws InterruptedException {
        var image = new java.awt.image.BufferedImage(AccountForm.WIDTH, AccountForm.HEIGHT,
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        var session = new AccountSession();
        try (var form = new AccountView(0, session, StartMenu.Options.parse())) {
            form.paint(g);
            if (address != null) {
                form.key(SDLK_A, SDL_KMOD_CTRL, false);
                form.input(address, true);
            }
            form.key(SDLK_RETURN, 0, false);
            form.input(error.isEmpty() ? "Robin" : "admin", true);
            form.key(SDLK_RETURN, 0, false);
            form.input(robin, true);
            if (!form.hasPassword()) throw new AssertionError("Password missing before submit");
            form.key(SDLK_RETURN, 0, false);
            if (form.hasPassword()) throw new AssertionError("Password retained");
            if (!error.isEmpty()) {
                await(session, Page.ENTRY, error);
                form.tick();
                form.paint(g);
                if (form.hasPassword()) throw new AssertionError("Password retained on rejection");
                Path history = Path.of(System.getProperty("user.home"), ".jadventure", "servers.txt");
                if (!session.history().isEmpty() || Files.exists(history)) {
                    throw new AssertionError("History written on failure");
                }
                return;
            }
            await(session, Page.ACCOUNT, "");
            form.tick();
            form.paint(g);
            form.pointer(90, AccountForm.HEROES.getTop() + 10, true);
            form.pointer(90, AccountForm.HEROES.getTop() + 10, false);
            await(session, Page.ROSTER, "");
            form.tick();
            form.paint(g);
            form.key(SDLK_ESCAPE, 0, false);
            form.paint(g);
            form.key(SDLK_ESCAPE, 0, false);
            await(session, Page.ENTRY, "Abgemeldet");
            form.tick();
            form.paint(g);
            if (!form.name().isEmpty() || !form.key(SDLK_ESCAPE, 0, false)) throw new AssertionError("Form exit");
        } finally {
            g.dispose();
        }
    }

    /** Pump the current attempt until both the page and its feedback match.
     * @param session game controller
     * @param page expected page
     * @param message required part of the feedback, empty for page-only checks
     * @throws InterruptedException if the test is stopped
     */
    void await(AccountSession session, Page page, String message) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        do {
            session.tick();
            if (secrets.stream().anyMatch(session.status()::contains)) throw new AssertionError("Disclosure");
            if (session.page() == page && session.status().contains(message)) return;
            Thread.sleep(10);
        } while (System.nanoTime() < until);
        throw new AssertionError("Expected " + page + ", saw " + session.page());
    }

    /** Distinguish invalid syntax, rejected user info, connection refusal and wrong credentials.
     * @throws IOException if a local port cannot be reserved
     * @throws InterruptedException if the test is stopped
     */
    private void errors() throws IOException, InterruptedException {
        for (String invalid : List.of("ws://127.0.0.1:", "ws://test@127.0.0.1")) {
            form(invalid, "Serveradresse prüfen");
        }
        try (var refused = new Socket()) {
            refused.bind(new InetSocketAddress("127.0.0.1", 0));
            form("ws://127.0.0.1:" + refused.getLocalPort(), "Server nicht erreichbar");
        }
        form(server, "Anmeldung fehlgeschlagen");
    }

    /** Change the bootstrap password, register two players and exercise a voluntary change.
     * @throws IOException if a local port cannot be reserved
     * @throws InterruptedException if the test is stopped
     */
    void create() throws IOException, InterruptedException {
        try (var session = new AccountSession()) {
            errors();
            String initial = System.getenv("JADV_TEST_INITIAL");
            session.enter(server, "admin", initial, false);
            await(session, Page.ACCOUNT, "");
            if (!session.mandatory()) throw new AssertionError("Missing bootstrap requirement");
            session.change(robin, admin);
            await(session, Page.ACCOUNT, "Bisheriges Passwort stimmt nicht");
            session.list();
            if (!session.mandatory() || session.page() != Page.ACCOUNT || !Roster.EMPTY.equals(session.roster())) {
                throw new AssertionError("Mandatory gate");
            }
            change(session, initial, admin);
            session.enter(server, "admin", initial, false);
            await(session, Page.ENTRY, "Anmeldung fehlgeschlagen");
            session.enter(server, "Mira", mira, true);
            await(session, Page.ENTRY, "Konto erstellt");
            String old = System.getenv("JADV_TEST_OLD");
            session.enter(server, "Robin", old, true);
            await(session, Page.ENTRY, "Konto erstellt");
            login(session, "Robin", old);
            change(session, old, robin);
            // A distinct, valid spelling of the same endpoint must not displace a successful address.
            session.enter(server + "/", "Robin", old, false);
            await(session, Page.ENTRY, "Anmeldung fehlgeschlagen");
            if (!session.history().equals(List.of(server))) throw new AssertionError("Address history");
        }
    }

    /** Require the replacement to unlock the actual roster and permit an explicit logout.
     * @param session signed-in controller
     * @param old previous credential
     * @param next replacement
     * @throws InterruptedException if the test is stopped
     */
    private void change(AccountSession session, String old, String next) throws InterruptedException {
        session.change(old, next);
        await(session, Page.ACCOUNT, "Passwort geändert");
        if (session.mandatory()) throw new AssertionError("Replacement required again");
        roster(session);
        logout(session);
    }

    /** Require direct access with no stale ownership or mandatory change.
     * @param session game controller
     * @param user account login
     * @param password current credential
     * @throws InterruptedException if the test is stopped
     */
    void login(AccountSession session, String user, String password) throws InterruptedException {
        session.enter(server, user, password, false);
        await(session, Page.ACCOUNT, "");
        if (session.mandatory() || !user.equals(session.login())) throw new AssertionError("Account state");
    }

    /** Distinguish an authorised empty character list from a placeholder with no catalogue.
     * @param session signed-in controller
     * @throws InterruptedException if the test is stopped
     */
    private void roster(AccountSession session) throws InterruptedException {
        session.list();
        await(session, Page.ROSTER, "");
        if (session.roster().races().isEmpty() || !session.roster().heroes().isEmpty()) {
            throw new AssertionError("Roster missing or unexpected heroes");
        }
        session.back();
        await(session, Page.ACCOUNT, "");
    }

    /** Require explicit confirmation before attempting another login.
     * @param session signed-in controller
     * @throws InterruptedException if the test is stopped
     */
    private void logout(AccountSession session) throws InterruptedException {
        session.logout();
        await(session, Page.ENTRY, "Abgemeldet");
    }

    /** Reuse the same history after restart. Suspend one client beyond the recovery window.
     * @throws IOException if the disposable marker cannot be created
     * @throws InterruptedException if the test is stopped
     */
    private void revisit() throws IOException, InterruptedException {
        try (var session = new AccountSession()) {
            if (!session.history().equals(List.of(server))) throw new AssertionError("Address lost on restart");
            login(session, "admin", admin);
            logout(session);
            login(session, "Mira", mira);
            session.disconnect();
            await(session, Page.RECOVERING, "Wiederanschluss");
            long resume = System.nanoTime() + TimeUnit.SECONDS.toNanos(32);
            compete();
            Thread.sleep(Duration.ofNanos(resume - System.nanoTime()));
            await(session, Page.ENTRY, "Frist abgelaufen");
            login(session, "Mira", mira);
            session.list();
            await(session, Page.ROSTER, "");
            Files.createFile(Path.of("revoke-ready"));
            await(session, Page.ENTRY, "Sitzung beendet");
            if (!Roster.EMPTY.equals(session.roster())) throw new AssertionError("Roster retained after revocation");
        }
    }

    /** Ask for control without accepting the server's offer.
     * @param session second connection for Robin
     * @throws InterruptedException if the test is stopped
     */
    void offer(AccountSession session) throws InterruptedException {
        session.enter(server, "Robin", robin, false);
        await(session, Page.OFFER, "");
    }

    /** Recover one connection, decline an offer, then compete twice for the same predecessor.
     * @throws InterruptedException if the test is stopped
     */
    private void compete() throws InterruptedException {
        try (var owner = new AccountSession(); var winner = new AccountSession(); var stale = new AccountSession()) {
            login(owner, "Robin", robin);
            owner.disconnect();
            await(owner, Page.RECOVERING, "Wiederanschluss");
            await(owner, Page.ACCOUNT, "Verbindung wiederhergestellt");
            offer(winner);
            winner.cancel();
            await(winner, Page.ENTRY, "");
            roster(owner);
            offer(stale);
            offer(winner);
            winner.takeover();
            await(winner, Page.ACCOUNT, "");
            stale.takeover();
            await(stale, Page.ENTRY, "Sitzung beendet");
            await(owner, Page.ENTRY, "Sitzung beendet");
            roster(winner);
            logout(winner);
            login(owner, "Robin", robin);
            logout(owner);
        }
    }
}
