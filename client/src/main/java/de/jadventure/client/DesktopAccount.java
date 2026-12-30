package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.Roster;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Own an account connection from local sign-in to the confirmed personal visit.
 *
 * <p>The renderer stages one operation at a time and calls {@link #update()} to consume
 * the worker's result. The worker performs the network I/O. Use {@link #worldLink()}
 * after a successful entry to hand the exact visit to {@link AccountDesktopView}.
 * The displayed page and roster derive from the typed reply. A locally chosen hero
 * or server registration alone grants no world access. Close this owner when the
 * desktop exits to release its worker and account link.</p>
 */
final class DesktopAccount implements AutoCloseable {
    /** View appropriate to the latest corresponding account response. */
    enum Page {
        /** Waiting for credentials. */
        SIGN_IN,
        /** A mandatory password change is pending. */
        PASSWORD,
        /** The confirmed private roster is available. */
        ROSTER,
        /** The server offered one concrete session replacement. */
        TAKEOVER,
        /** The transferred personal scene has the exact active visit. */
        WORLD,
        /** Connection failed and the current resume ticket is still in memory. */
        RESUME
    }

    /** Native owner of one asynchronous account exchange at a time. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("desktop-account").factory());
    /** Transient authenticated link when not borrowed by the world view. */
    private AccountLink link;
    /** Newly negotiating or borrowed connection visible to native shutdown. */
    private volatile AccountLink exchanging;
    /** Whether the native owner has closed permanently. */
    private volatile boolean closed;
    /** One submitted operation whose completion is adopted on the render thread. */
    private Future<Result> pending;
    /** Registered endpoint retained across validation, communication and authentication errors. */
    private int selectedPort;
    /** Current native page. */
    private Page page = Page.SIGN_IN;
    /** Latest approved roster, containing only the current account's characters. */
    private Roster roster = Roster.getDefaultInstance();
    /** Safe status code from an admitted exchange or local validation. */
    private String notice = "";
    /** One-time credential used only when resuming this selected endpoint. */
    private String resume = "";
    /** Exact account takeover offered on the current connection. */
    private String offer = "";
    /** Local label of the request that produced the current offer. */
    private String login = "";
    /** Explicitly entered profile selection. */
    private DesktopPreferences.Profile profile;

    /**
     * Start with the launcher-selected registered endpoint.
     * @param port local account endpoint
     */
    DesktopAccount(int port) {
        selectedPort = port;
    }

    /** {@return registered port that remains selected} */
    int port() {
        return selectedPort;
    }

    /** {@return latest native page} */
    Page page() {
        return page;
    }

    /** {@return confirmed roster for the current lease} */
    Roster roster() {
        return roster;
    }

    /** {@return opening account label for the concrete takeover prompt} */
    String login() {
        return login;
    }

    /** {@return safe code from the latest completed exchange} */
    String notice() {
        return notice;
    }

    /** {@return whether the desktop is waiting on a round trip} */
    boolean busy() {
        return pending != null;
    }

    /** {@return endpoint and selected figure for the current authorized world view} */
    DesktopPreferences.Profile profile() {
        return profile;
    }

    /** {@return authorized world connection, available only while the scene owns it} */
    AccountLink worldLink() {
        return link;
    }

    /**
     * Select a saved server, withdrawing any existing unauthenticated or disconnected link.
     * @param port exact explicitly selected saved endpoint
     */
    void registered(int port) {
        if (!busy() && (page == Page.SIGN_IN || page == Page.RESUME) && port != selectedPort) {
            reset();
            selectedPort = port;
        }
    }

    /**
     * Verify a different typed endpoint before selecting or registering it.
     * @param address a local port or loopback address entered by the user
     */
    void connect(String address) {
        if (busy() || page != Page.SIGN_IN) {
            return;
        }
        int port = DesktopPreferences.port(address);
        if (port == 0) {
            notice = "BAD_ADDRESS";
        } else {
            var request = new Request(port, null);
            pending = worker.submit(() -> execute(null, request));
        }
    }

    /**
     * Authenticate or register on the currently selected endpoint.
     * @param name typed login
     * @param password transient typed password
     * @param registration whether to register
     */
    void signIn(String name, String password, boolean registration) {
        if (page == Page.SIGN_IN && !busy()) {
            login = name;
            submit(command(registration ? "register" : "login").setLogin(name).setPassword(password));
        }
    }

    /**
     * Change the password on the exact authenticated lease.
     * @param current previous password
     * @param replacement replacement password
     */
    void password(String current, String replacement) {
        if (page == Page.PASSWORD) {
            submit(command("change").setPassword(current).setReplacement(replacement));
        }
    }

    /** Take over the exact offered session on the same authenticated handshake. */
    void take() {
        if (page == Page.TAKEOVER && !offer.isEmpty() && !busy()) {
            submit(command("take").setReplacement(offer));
            offer = "";
        }
    }

    /** Discard the displayed takeover or resume credential and return to sign-in. */
    void reset() {
        if (!busy()) {
            disconnect();
            resume = "";
            offer = "";
            login = "";
            profile = null;
            roster = Roster.getDefaultInstance();
            notice = "";
            page = Page.SIGN_IN;
        }
    }

    /** Negotiate again and spend the most recent exact resume ticket on the same endpoint. */
    void resume() {
        if (page == Page.RESUME && !resume.isEmpty() && !busy()) {
            submit(command("resume").setToken(resume));
        }
    }

    /**
     * Confirm a character selection through the existing account route.
     * @param id exact visible roster entry
     */
    void select(String id) {
        if (page == Page.ROSTER && roster.getHeroesList().stream().anyMatch(hero -> hero.getId().equals(id))) {
            submit(command("select").setRoster(Roster.newBuilder().setSelected(id)));
        }
    }

    /**
     * Create a figure from the published cosmetic catalogue.
     * @param name requested character name
     * @param race catalogue race key
     * @param body catalogue body form
     */
    void create(String name, String race, String body) {
        if (page == Page.ROSTER) {
            submit(command("create").setRoster(Roster.newBuilder().setName(name).setRace(race).setForm(body)));
        }
    }

    /** Enter the previously confirmed character, leaving ownership with the server until it answers. */
    void enter() {
        if (page == Page.ROSTER && !roster.getSelected().isEmpty()) {
            submit(command("enter"));
        }
    }

    /**
     * Return a detached world connection to the account flow.
     * @param lost whether the view lost its admitted connection
     */
    void leaveWorld(boolean lost) {
        if (page == Page.WORLD) {
            if (lost) {
                connectionLost();
            } else {
                submit(command("leave"));
            }
        }
    }

    /** Sign out from the authenticated account pane. */
    void signOut() {
        if (page == Page.ROSTER || page == Page.PASSWORD) {
            submit(command("logout"));
        }
    }

    /**
     * Consume a matched completed operation in the native graphical owner.
     * @throws IOException if the result cannot be adopted
     */
    void update() throws IOException {
        if (pending == null || !pending.isDone()) {
            return;
        }
        try {
            var result = pending.get();
            if (link != null && link != result.link()) {
                disconnect();
            }
            link = result.link();
            if (result.reply() == null) {
                selectedPort = result.port();
                notice = "CONNECTED";
            } else {
                accept(result.reply());
            }
        } catch (ExecutionException unavailable) {
            if (page == Page.SIGN_IN && link != null && link.available()) {
                // A failed candidate-endpoint negotiation leaves the currently selected link open.
                notice = "UNAVAILABLE";
            } else {
                connectionLost();
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("Desktop account flow interrupted", stopped);
        } finally {
            exchanging = null;
            pending = null;
        }
    }

    /**
     * Adopt only a server response from the authorized link.
     * @param reply matched account response
     */
    private void accept(Account reply) {
        notice = reply.getMessage();
        if ("TAKEOVER_OFFER".equals(notice) && !reply.getReplacement().isEmpty()) {
            offer = reply.getReplacement();
            page = Page.TAKEOVER;
            return;
        }
        if ("OFFER_UNAVAILABLE".equals(notice) || "RESUME_UNAVAILABLE".equals(notice)
                || "SIGNED_OUT".equals(notice)) {
            resume = "";
            offer = "";
            roster = Roster.getDefaultInstance();
            page = Page.SIGN_IN;
            return;
        }
        if (!reply.getToken().isEmpty()) {
            resume = reply.getToken();
        }
        if (reply.getChange()) {
            page = Page.PASSWORD;
        } else if (reply.hasRoster()) {
            roster = reply.getRoster();
            if (link.visit() > 0 && link.release() > 0) {
                profile = new DesktopPreferences.Profile(selectedPort, UUID.fromString(roster.getSelected()));
                page = Page.WORLD;
            } else {
                profile = null;
                page = Page.ROSTER;
            }
        } else if ("take".equals(reply.getOperation())) {
            page = Page.SIGN_IN;
        } else if ("leave".equals(reply.getOperation())) {
            connectionLost();
        }
    }

    /** Return to a connection state without retaining any released roster or view. */
    private void connectionLost() {
        disconnect();
        offer = "";
        roster = Roster.getDefaultInstance();
        profile = null;
        page = resume.isEmpty() ? Page.SIGN_IN : Page.RESUME;
        notice = "UNAVAILABLE";
    }

    /**
     * Route the next command to the selected server, retaining no duplicate credential buffers.
     * @param command next account request
     */
    private void submit(Account.Builder command) {
        if (!busy()) {
            var existing = link;
            var request = new Request(selectedPort, command);
            pending = worker.submit(() -> execute(existing, request));
        }
    }

    /**
     * Handle a single WebSocket request on the network worker.
     * @param existing negotiated link when still available
     * @param request candidate port and optional command
     * @return matched response or newly negotiated endpoint
     * @throws IOException if connection or exchange fails
     * @throws InterruptedException if the desktop interrupts the worker
     */
    private Result execute(AccountLink existing, Request request) throws IOException, InterruptedException {
        var connected = existing != null && existing.available() ? existing : AccountLink.personal(request.port());
        exchanging = connected;
        try {
            if (closed) {
                throw new IOException("Desktop account flow closed");
            }
            Account reply = request.command() == null ? null : connected.request(request.command());
            return new Result(connected, request.port(), reply);
        } catch (IOException | InterruptedException failure) {
            connected.close();
            throw failure;
        }
    }

    /**
     * Create the corresponding generated account command.
     * @param action wire discriminator
     * @return request without credentials or correlation
     */
    private static Account.Builder command(String action) {
        return Account.newBuilder().setOperation(action);
    }

    /** Release the current socket without keeping a second network owner. */
    private void disconnect() {
        if (link != null) {
            link.close();
            link = null;
        }
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        closed = true;
        var active = exchanging;
        if (active != null) {
            active.close();
        }
        disconnect();
        worker.shutdownNow();
    }

    /**
     * Worker request for a selected port and optional single account command.
     * @param port exact selected or candidate port
     * @param command private generated command or null for a handshake
     */
    private record Request(int port, Account.Builder command) { }

    /**
     * Matching link and response returned as a unit to the graphical owner.
     * @param link negotiated link
     * @param port endpoint of this link
     * @param reply matched generated account response or null for handshake
     */
    private record Result(AccountLink link, int port, Account reply) { }
}
