package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.AdminRoster;
import de.jadventure.facade.game.client.protocol.Roster;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Own an account connection from local sign-in to the confirmed personal visit.
 *
 * <p>The renderer stages one operation at a time and calls {@link #update()} to consume
 * the worker's result. The worker performs the network I/O. Use {@link #worldLink()}
 * after a successful entry to hand the exact visit to {@link AccountDesktopView}.
 * The displayed page and roster derive from the typed reply. A locally chosen hero
 * or server registration alone grants no world access. An interrupted visit starts
 * one bounded recovery window. Only its in-memory credential can be sent after
 * a fresh handshake. A read-only administrator's result stays separate from the
 * owned roster. Close this owner when the desktop exits to release its worker
 * and account link.</p>
 */
final class DesktopAccount implements AutoCloseable {
    /** Maximum local monotonic budget for negotiating and redeeming the old visit. */
    private static final long RECOVERY_WINDOW = TimeUnit.SECONDS.toNanos(30);
    /** Space repeated connection attempts within the original recovery budget. */
    private static final long RETRY_DELAY = TimeUnit.MILLISECONDS.toNanos(250);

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
        /** The desktop is making bounded attempts to resume the released connection. */
        RESUME,
        /** The administrator's read-only inquiry is open outside the world. */
        ADMIN_ROSTER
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
    /** Monotonic time source shared by the renderer and exchange worker. */
    private final LongSupplier monotonic;
    /** Launcher-selected TLS address and trust, retained for every recovery attempt. */
    private final TlsAccountEndpoint tls;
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
    /** Exact active recovery identity, shared with the negotiation worker. */
    private volatile Recovery recovery;
    /** Next time a fresh connection attempt may start, on the render thread. */
    private long retryAt;
    /** Number of negotiations started for the current recovery. */
    private int recoveryAttempts;
    /** Whether a denied response has already allowed the old disconnect notification to settle. */
    private boolean checkedUnavailable;
    /** Whether the matched playable roster currently grants this administrator role. */
    private boolean accountAdmin;
    /** Last read-only labels returned to the administrator. */
    private AdminRoster adminRoster = AdminRoster.getDefaultInstance();
    /** User requested a change from the ordinary roster rather than receiving a mandatory challenge. */
    private boolean voluntaryPassword;

    /**
     * Start with the launcher-selected registered endpoint.
     * @param port local account endpoint
     */
    DesktopAccount(int port) {
        this(port, System::nanoTime);
    }

    /**
     * Start with an explicit monotonic source so acceptance can exercise the exact deadline.
     * @param port local account endpoint
     * @param monotonic source with the same nanosecond contract as {@link System#nanoTime()}
     */
    DesktopAccount(int port, LongSupplier monotonic) {
        this(port, null, monotonic);
    }

    /**
     * Fix this workflow to the explicitly selected private certificate and local endpoint.
     * @param port initial local port, or port of the fixed TLS endpoint
     * @param tls optional fixed private TLS endpoint
     */
    DesktopAccount(int port, TlsAccountEndpoint tls) {
        this(port, tls, System::nanoTime);
    }

    /**
     * Set the original endpoint and shared monotonic time before starting any exchanges.
     * @param port initial local port
     * @param tls optional private TLS profile that cannot change during this workflow
     * @param monotonic connection and renderer clock
     */
    private DesktopAccount(int port, TlsAccountEndpoint tls, LongSupplier monotonic) {
        selectedPort = port;
        this.tls = tls;
        this.monotonic = monotonic;
    }

    /** @return whether the launcher's secured endpoint is fixed for this application instance */
    boolean secured() {
        return tls != null;
    }

    /** @return selected local address for account display */
    String address() {
        return tls == null ? "127.0.0.1:" + selectedPort : "wss://" + tls.host() + ":" + tls.port();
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

    /** {@return seconds left in the original recovery window, rounded up for display} */
    long recoverySeconds() {
        Recovery active = recovery;
        if (active == null) {
            return 0;
        }
        long remaining = active.deadline() - monotonic.getAsLong();
        return remaining <= 0 ? 0 : 1 + TimeUnit.NANOSECONDS.toSeconds(remaining - 1);
    }

    /** {@return number of connection attempts made during the current recovery window} */
    int recoveryAttempts() {
        return recoveryAttempts;
    }

    /** {@return whether the owned roster can open the separate administrator inquiry} */
    boolean accountAdmin() {
        return accountAdmin;
    }

    /** {@return the read-only roster most recently returned for this administrator inquiry} */
    AdminRoster adminRoster() {
        return adminRoster;
    }

    /** Clear the previous result when the author changes the inquiry field. */
    void clearAdminRoster() {
        adminRoster = AdminRoster.getDefaultInstance();
        notice = "";
    }

    /** {@return whether the password form can return to the ordinary roster} */
    boolean voluntaryPassword() {
        return voluntaryPassword;
    }

    /** Open the optional password form on the current authenticated roster connection. */
    void startPasswordChange() {
        if (page == Page.ROSTER && !busy()) {
            voluntaryPassword = true;
            page = Page.PASSWORD;
            notice = "";
        }
    }

    /** Leave the optional password form without sending an account request. */
    void cancelPasswordChange() {
        if (page == Page.PASSWORD && voluntaryPassword && !busy()) {
            voluntaryPassword = false;
            page = Page.ROSTER;
            notice = "";
        }
    }

    /** Open the separate administrator inquiry when the last roster approved the role. */
    void openAdminRoster() {
        if (page == Page.ROSTER && accountAdmin && !busy()) {
            adminRoster = AdminRoster.getDefaultInstance();
            page = Page.ADMIN_ROSTER;
            notice = "";
        }
    }

    /**
     * Request the read-only labels for one account from the authoritative server.
     * @param target exact typed account login
     */
    void inspectRoster(String target) {
        if (page == Page.ADMIN_ROSTER && accountAdmin && !busy()) {
            adminRoster = AdminRoster.getDefaultInstance();
            submit(command("admin-roster").setLogin(target));
        }
    }

    /** Return to the owned roster and discard the foreign labels without selecting any of them. */
    void closeAdminRoster() {
        if (page == Page.ADMIN_ROSTER && !busy()) {
            adminRoster = AdminRoster.getDefaultInstance();
            page = Page.ROSTER;
            notice = "";
        }
    }

    /**
     * Select a saved server, withdrawing any existing unauthenticated or disconnected link.
     * @param port exact explicitly selected saved endpoint
     */
    void registered(int port) {
        if (tls == null && !busy() && (page == Page.SIGN_IN || page == Page.RESUME) && port != selectedPort) {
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
        int port = tls == null ? DesktopPreferences.port(address) : selectedPort;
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
        if (page == Page.RESUME) {
            stopRecovery("");
            return;
        }
        if (!busy()) {
            showSignIn("");
        }
    }

    /** Start the next transport negotiation if the original deadline and retry time allow it. */
    private void resume() {
        Recovery attempt = recovery;
        long now = monotonic.getAsLong();
        if (attempt != null && !busy() && now - retryAt >= 0) {
            recoveryAttempts++;
            int port = selectedPort;
            long budget = attempt.deadline() - now;
            pending = worker.submit(() -> executeRecovery(port, attempt, budget));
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
     * @param observedAt monotonic timestamp when the scene reported the loss
     */
    void leaveWorld(boolean lost, long observedAt) {
        if (page == Page.WORLD) {
            if (lost) {
                connectionLost(observedAt);
            } else {
                submit(command("leave"));
            }
        }
    }

    /**
     * Hand an already settled detached journey back to its signed-in roster without a visit command.
     * @return whether the same authenticated link is now ready for ordinary character selection
     */
    boolean returnFromDetachedTravel() {
        if (page != Page.WORLD || link == null || !link.available() || link.visit() != 0) {
            return false;
        }
        page = Page.ROSTER;
        notice = "TRAVEL_SETTLED";
        return true;
    }

    /** Sign out from the authenticated account pane. */
    void signOut() {
        if (page == Page.ROSTER || page == Page.PASSWORD || page == Page.ADMIN_ROSTER) {
            submit(command("logout"));
        }
    }

    /**
     * Consume a matched operation in the native graphical owner.
     * A recovery confirmation matched by the connection worker before the deadline can be adopted later.
     * @throws IOException if the result cannot be adopted
     */
    void update() throws IOException {
        Recovery attempt = recovery;
        if (pending == null) {
            if (attempt != null && !attempt.validAt(monotonic.getAsLong())) {
                stopRecovery("RESUME_EXPIRED");
            } else if (page == Page.RESUME) {
                resume();
            }
            return;
        }
        if (!pending.isDone()) {
            return;
        }
        try {
            var result = pending.get();
            if (attempt != null && recoveryExpired(attempt, result)) {
                if (result != null) {
                    result.link().close();
                }
                showSignIn("RESUME_EXPIRED");
                return;
            }
            if (result == null) {
                retryAt = monotonic.getAsLong() + RETRY_DELAY;
                notice = "RESUME_RETRY";
                return;
            }
            if (link != null && link != result.link()) {
                disconnect();
            }
            link = result.link();
            if (result.reply() == null) {
                selectedPort = result.port();
                notice = "CONNECTED";
            } else {
                if (attempt != null && !"RESUMED".equals(result.reply().getMessage())) {
                    String status = result.reply().getMessage();
                    if ("ACCOUNT_OPERATION_FAILED".equals(status) || retryAfterDisconnect(status)) {
                        disconnect();
                        retryAt = monotonic.getAsLong() + RETRY_DELAY;
                        notice = "RESUME_RETRY";
                    } else {
                        showSignIn("RESUME_UNAVAILABLE");
                    }
                } else {
                    recovery = null;
                    accept(result.reply());
                }
            }
        } catch (ExecutionException unavailable) {
            if (attempt != null) {
                showSignIn(attempt.validAt(monotonic.getAsLong()) ? "RESUME_FAILED" : "RESUME_EXPIRED");
            } else if (page == Page.SIGN_IN) {
                if (link != null && !link.available()) {
                    disconnect();
                }
                notice = "UNAVAILABLE";
            } else {
                connectionLost(monotonic.getAsLong());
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
     * Test the reply time for the original recovery, even when the render thread was paused.
     * A failed attempt can try again only if time remains when the renderer consumes its result.
     * @param attempt original recovery window
     * @param result matched worker result, or null when no request was sent
     * @return whether the original recovery window has expired for this result
     */
    private boolean recoveryExpired(Recovery attempt, Result result) {
        if (result != null && "RESUMED".equals(result.reply().getMessage())) {
            return !attempt.validAt(result.receivedAt());
        }
        return !attempt.validAt(monotonic.getAsLong());
    }

    /**
     * Give the server one extra request if the old disconnect notification may still be in flight.
     * @param status explicit outcome confirming the ticket has not been redeemed
     * @return whether the current recovery can attempt the same ticket once more after this result
     */
    private boolean retryAfterDisconnect(String status) {
        if (!"RESUME_UNAVAILABLE".equals(status) || checkedUnavailable) {
            return false;
        }
        checkedUnavailable = true;
        return true;
    }

    /**
     * Adopt only a server response from the authorized link.
     * @param reply matched account response
     */
    private void accept(Account reply) {
        notice = reply.getMessage();
        if (page == Page.ADMIN_ROSTER && ("admin-roster".equals(reply.getOperation())
                || "ADMIN_REQUIRED".equals(notice))) {
            if (reply.hasAdminRoster()) {
                adminRoster = reply.getAdminRoster();
            } else if ("ADMIN_REQUIRED".equals(notice)) {
                accountAdmin = false;
                page = Page.ROSTER;
            }
            return;
        }
        if ("TAKEOVER_OFFER".equals(notice) && !reply.getReplacement().isEmpty()) {
            offer = reply.getReplacement();
            page = Page.TAKEOVER;
            return;
        }
        if ("OFFER_UNAVAILABLE".equals(notice) || "RESUME_UNAVAILABLE".equals(notice)
                || "SIGNED_OUT".equals(notice) || "ACCOUNT_REQUIRED".equals(notice)) {
            showSignIn(notice);
            return;
        }
        if (!reply.getToken().isEmpty()) {
            resume = reply.getToken();
        }
        if (reply.getChange()) {
            voluntaryPassword = false;
            accountAdmin = false;
            page = Page.PASSWORD;
        } else if (reply.hasRoster()) {
            voluntaryPassword = false;
            accountAdmin = reply.getAccountAdmin();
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
            connectionLost(monotonic.getAsLong());
        }
    }

    /**
     * Return to a connection state without retaining any released roster or view.
     * @param observedAt monotonic timestamp when the admitted connection was lost
     */
    private void connectionLost(long observedAt) {
        disconnect();
        offer = "";
        roster = Roster.getDefaultInstance();
        adminRoster = AdminRoster.getDefaultInstance();
        accountAdmin = false;
        voluntaryPassword = false;
        profile = null;
        if (resume.isEmpty()) {
            showSignIn("UNAVAILABLE");
        } else {
            recovery = new Recovery(resume, observedAt + RECOVERY_WINDOW);
            retryAt = observedAt;
            recoveryAttempts = 0;
            checkedUnavailable = false;
            page = Page.RESUME;
            notice = "RESUME_CONNECTING";
        }
    }

    /**
     * Fence the current recovery before cancelling its worker and returning to sign-in.
     * @param result displayed termination status, or empty on explicit cancellation
     */
    private void stopRecovery(String result) {
        recovery = null;
        var running = pending;
        pending = null;
        if (running != null) {
            running.cancel(true);
        }
        var opening = exchanging;
        exchanging = null;
        if (opening != null) {
            opening.close();
        }
        showSignIn(result);
    }

    /**
     * Return to sign-in after discarding all private session and editor labels.
     * @param result safe status describing the transition
     */
    private void showSignIn(String result) {
        disconnect();
        recovery = null;
        resume = "";
        offer = "";
        login = "";
        profile = null;
        accountAdmin = false;
        adminRoster = AdminRoster.getDefaultInstance();
        voluntaryPassword = false;
        roster = Roster.getDefaultInstance();
        notice = result;
        page = Page.SIGN_IN;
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
        var connected = existing != null && existing.available() ? existing
                : tls == null ? AccountLink.desktop(request.port()) : AccountLink.desktop(tls, 0);
        exchanging = connected;
        try {
            if (closed) {
                throw new IOException("Desktop account flow closed");
            }
            Account reply = request.command() == null ? null : connected.request(request.command());
            return new Result(connected, request.port(), reply, 0);
        } catch (IOException | InterruptedException failure) {
            connected.close();
            throw failure;
        }
    }

    /**
     * Negotiate one fresh transport and recheck the original deadline before sending only the recovery request.
     * A failed handshake can retry. A lost reply after sending the credential is terminal for this attempt.
     * @param port previously selected endpoint
     * @param attempt exact recovery identity from the observed loss
     * @param budget time in nanoseconds remaining when the renderer started negotiation
     * @return the correlated resume result, or null if no credential was sent
     * @throws IOException if a sent request cannot be confirmed
     * @throws InterruptedException if cancellation interrupts the worker
     */
    private Result executeRecovery(int port, Recovery attempt, long budget) throws IOException, InterruptedException {
        AccountLink connected;
        try {
            connected = tls == null ? AccountLink.desktop(port, budget) : AccountLink.desktop(tls, budget);
        } catch (IOException unavailable) {
            return null;
        }
        exchanging = connected;
        try {
            long remaining = attempt.deadline() - monotonic.getAsLong();
            if (closed || recovery != attempt || remaining <= 0) {
                connected.close();
                return null;
            }
            Account answer = connected.requestWithin(command("resume").setToken(attempt.token()), remaining);
            long receivedAt = monotonic.getAsLong();
            if (closed || recovery != attempt) {
                connected.close();
                return null;
            }
            return new Result(connected, port, answer, receivedAt);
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
        recovery = null;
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
     * One in-memory credential with the monotonic deadline set when its socket was lost.
     * @param token latest confirmed one-time resume credential
     * @param deadline original deadline in the same time base as {@link System#nanoTime()}
     */
    record Recovery(String token, long deadline) {
        /**
         * Check the deadline without depending on the wall clock or overflow of an absolute timestamp.
         * @param now monotonic time at the decision
         * @return whether the original recovery window still allows a request
         */
        boolean validAt(long now) {
            return deadline - now > 0;
        }

        /** {@return a diagnostic label that never includes the recovery credential} */
        @Override
        public String toString() {
            return "Recovery[deadline=" + deadline + "]";
        }
    }

    /**
     * Matching link and response returned as a unit to the graphical owner.
     * @param link negotiated link
     * @param port endpoint of this link
     * @param reply matched generated account response or null for handshake
     * @param receivedAt monotonic worker time when the resume reply was matched, or zero for other operations
     */
    private record Result(AccountLink link, int port, Account reply, long receivedAt) { }
}
