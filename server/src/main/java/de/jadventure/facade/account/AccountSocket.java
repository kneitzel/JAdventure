package de.jadventure.facade.account;

import de.jadventure.application.world.CareerService;
import de.jadventure.application.world.WizardTools;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.application.account.AccountWorld;
import de.jadventure.application.account.BootstrapSecret;
import de.jadventure.application.world.PersonalViews;
import de.jadventure.application.account.LocalAccounts;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.application.world.TravelService;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.AdminHero;
import de.jadventure.facade.game.client.protocol.AdminRoster;
import de.jadventure.facade.game.client.protocol.Hero;
import de.jadventure.facade.game.client.protocol.AccountWire;
import de.jadventure.facade.game.client.protocol.SocialWire;
import de.jadventure.facade.game.client.protocol.Race;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.WizardGround;
import io.quarkus.runtime.ShutdownEvent;
import io.vertx.core.Context;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.ServerWebSocket;
import io.vertx.ext.web.Router;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Serve the generated account protocol on the configured loopback server.
 *
 * <p>Validate incoming requests and serialize authority-changing work on the account worker. A connection authorizes a
 * character through the account register before attaching it to {@link de.jadventure.application.account.AccountWorld}.
 * Outgoing account and play responses are scoped to that connection's current authority.</p>
 *
 * <p>This endpoint manages protocol admission, credential dispatch and connection lifecycle. The authorized world
 * services own the meaning of the requested actions.</p>
 */
@Singleton
final class AccountSocket {
    /** One offer and reconnect lifetime. */
    private static final Duration WINDOW = Duration.ofSeconds(30);
    /** Maximum simultaneous unexpired challenges against one exact active lease generation. */
    private static final int TAKEOVER_LIMIT = 11;
    /** Only an account login may accompany the administrative roster operation. */
    private static final Set<Integer> ADMIN_ROSTER_FIELDS = Set.of(Account.REQUEST_FIELD_NUMBER,
            Account.VERSION_FIELD_NUMBER, Account.OPERATION_FIELD_NUMBER, Account.LOGIN_FIELD_NUMBER);
    /** Account envelope fields accepted by the independent ground operation. */
    private static final Set<Integer> GROUND_REQUEST_FIELDS = Set.of(Account.REQUEST_FIELD_NUMBER, Account.VERSION_FIELD_NUMBER,
            Account.OPERATION_FIELD_NUMBER, Account.WIZARD_GROUND_FIELD_NUMBER);
    /** Authorized inspection and audited world effects through the existing visit. */
    @Inject
    WizardTools wizardTools;
    /** Runtime snapshot configuration. */
    private final Optional<String> snapshots;
    /** Explicit persistence profile selected for account mode. */
    private final String storeBackend;
    /** Initial administrator input for a new register. */
    private final Optional<String> bootstrapFile;
    /** Local modes are independent. */
    private final boolean enabled;
    /** Whether the separate unauthenticated demo was enabled. */
    private final boolean demonstration;
    /** Shared private account authority. */
    private final LocalAccounts accounts;
    /** World operations requiring exact visit tokens. */
    private final AccountWorld world;
    /** Bounds live and upgrading sockets across Vert.x callbacks. */
    private final AtomicInteger connections = new AtomicInteger();
    /** Mutable authority below belongs to this serial worker. */
    private final Set<Peer> peers = new HashSet<>();
    /** One active lease or bounded reservation per account. */
    private final Map<UUID, Lease> leases = new HashMap<>();
    /** Exact former visits held until their quiet period and final save succeed. */
    private final Map<UUID, Departure> departures = new HashMap<>();
    /** Fresh positive visit/release per admitted connection. */
    private long nextVisit;
    /** Next scheduled reconciliation of shared authorization for attached and resumable leases. */
    private Instant checkAuthorityAt = Instant.EPOCH;
    /** Separate browser session adapter. */
    private AccountBrowser browser;
    /** Orders upgrade, callback admission and the final drain. */
    private final Object lifecycle = new Object();
    /** Ordered account and world operations, guarded by lifecycle. */
    private ScheduledThreadPoolExecutor worker;
    /** Bounded JCA verification workers, guarded by lifecycle. */
    private ThreadPoolExecutor passwords;

    /**
     * Wire opt-in settings and existing authority.
     * @param enabled explicit account mode
     * @param demonstration explicit unauthenticated demo mode
     * @param snapshots local store directory
     * @param storeBackend configured persistence profile
     * @param bootstrapFile private initial password file
     * @param accounts common account register
     * @param world authenticated world operations
     */
    AccountSocket(@ConfigProperty(name = "jadventure.v2.accounts.enabled", defaultValue = "false") boolean enabled,
                  @ConfigProperty(name = "jadventure.v2.meadow.enabled", defaultValue = "false") boolean demonstration,
                  @ConfigProperty(name = "jadventure.v2.persistence.directory") Optional<String> snapshots,
                  @ConfigProperty(name = "jadventure.v2.persistence.backend", defaultValue = "json") String storeBackend,
                  @ConfigProperty(name = "jadventure.v2.accounts.bootstrap-file") Optional<String> bootstrapFile,
                  LocalAccounts accounts, AccountWorld world) {
        this.enabled = enabled;
        this.demonstration = demonstration;
        this.snapshots = snapshots;
        this.storeBackend = storeBackend;
        this.bootstrapFile = bootstrapFile;
        this.accounts = accounts;
        this.world = world;
    }

    /**
     * Install the account routes only after opening the private local register.
     * @param router Quarkus Vert.x router
     * @throws IOException if setup or restoration fails
     */
    void route(@Observes Router router) throws IOException {
        if (!enabled) {
            return;
        }
        if (demonstration) {
            throw new IOException("Account mode must run separately from the demo");
        }
        if (storeBackend.equals("json")) {
            Path directory = snapshots.filter(value -> !value.isBlank()).map(Path::of).orElseThrow(
                    () -> new IOException("Account mode requires an explicit snapshot directory"));
            if (!Files.isDirectory(directory) || !Files.isWritable(directory)) {
                throw new IOException("Account mode requires an existing writable directory");
            }
        }
        accounts.open(() -> initialPassword());
        synchronized (lifecycle) {
            passwords = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8));
            worker = new ScheduledThreadPoolExecutor(1);
            worker.scheduleWithFixedDelay(this::tick, 50, 50, TimeUnit.MILLISECONDS);
        }
        browser = new AccountBrowser(accounts, this);
        browser.route(router);
        router.get(AccountWire.PATH).handler(context -> {
            var request = context.request();
            if (!loopback(request) || request.getHeader("Origin") != null) {
                context.response().setStatusCode(403).end();
            } else {
                upgrade(request);
            }
        });
    }

    /**
     * Begin a WebSocket upgrade only while the runtime accepts connections.
     * @param request already checked loopback request
     */
    private void upgrade(HttpServerRequest request) {
        synchronized (lifecycle) {
            if (worker == null) {
                request.response().setStatusCode(503).end();
                return;
            }
            if (connections.incrementAndGet() > 16) {
                connections.decrementAndGet();
                request.response().setStatusCode(503).end();
                return;
            }
            request.toWebSocket().onSuccess(this::connected).onFailure(ignored -> connections.decrementAndGet());
        }
    }

    /**
     * Read a bounded owner-only bootstrap input when the account register is empty.
     * @return initial administrator password
     * @throws IOException if the explicit file is absent, unsafe or too large
     */
    private String initialPassword() throws IOException {
        Path path = bootstrapFile.map(Path::of).orElseThrow(() -> new IOException("Empty account register requires a bootstrap file"));
        return BootstrapSecret.read(path);
    }

    /**
     * Screen both adapters for direct IPv4 loopback access and a canonical local Host header.
     * @param request browser or desktop request
     * @return whether the request targets the enabled private profile
     */
    static boolean loopback(HttpServerRequest request) {
        String host = request.getHeader("Host");
        return "127.0.0.1".equals(request.remoteAddress().hostAddress()) && host != null
                && (host.matches("127\\.0\\.0\\.1(?::[0-9]{1,5})?")
                        || request.isSSL() && host.matches("localhost(?::[0-9]{1,5})?"));
    }

    /**
     * Submit a bounded frontend task to the serial account worker.
     * @param action accepted task
     * @return whether it was queued
     */
    boolean submit(Runnable action) {
        synchronized (lifecycle) {
            if (worker == null || worker.getQueue().size() >= 256) {
                return false;
            }
            worker.execute(action);
            return true;
        }
    }

    /**
     * Run password work on the bounded background executor.
     * @param action password preparation or verification
     * @return whether the task was queued
     */
    boolean password(Runnable action) {
        synchronized (lifecycle) {
            if (passwords == null) {
                return false;
            }
            try {
                passwords.execute(action);
                return true;
            } catch (RejectedExecutionException full) {
                return false;
            }
        }
    }

    /**
     * Install bounded receive, heartbeat and disconnect handlers on the WebSocket context.
     * @param socket new local connection
     */
    private void connected(ServerWebSocket socket) {
        var peer = new Peer(socket, Vertx.currentContext());
        if (!submit(() -> peers.add(peer))) {
            connections.decrementAndGet();
            peer.close();
            return;
        }
        socket.closeHandler(ignored -> {
            peer.closed = true;
            connections.decrementAndGet();
            // The serial timer also processes closed peers if the command queue is full.
            submit(() -> disconnected(peer));
        });
        socket.exceptionHandler(ignored -> peer.close());
        socket.pongHandler(ignored -> peer.lastPong = System.nanoTime());
        socket.textMessageHandler(ignored -> peer.close());
        socket.binaryMessageHandler(buffer -> {
            if (buffer.length() > AccountWire.MAX_REQUEST_BYTES || peer.queued.incrementAndGet() > 8) {
                peer.close();
                return;
            }
            byte[] data = buffer.getBytes();
            if (!submit(() -> {
                try {
                    receive(peer, data);
                } finally {
                    peer.queued.decrementAndGet();
                }
            })) {
                peer.close();
            }
        });
    }

    /**
     * Validate generated framing and sequence before all account operations.
     * @param peer incoming connection
     * @param data bounded binary message
     */
    private void receive(Peer peer, byte[] data) {
        if (peer.closed || !peers.contains(peer)) {
            return;
        }
        try {
            Transport frame = Transport.parseFrom(data);
            if (!peer.ready) {
                if (frame.hasHello() && frame.getVisit() == 0 && frame.getRelease() == 0
                        && AccountWire.matches(frame.getHello()) && !frame.getHello().getRegistrations()) {
                    peer.ready = true;
                    peer.personal = AccountWire.personal(frame.getHello());
                    peer.pushed = AccountWire.pushed(frame.getHello());
                    var greeting = peer.pushed ? AccountWire.pushedGreeting(accounts.registrations())
                            : peer.personal ? AccountWire.personalGreeting(accounts.registrations())
                            : AccountWire.greeting(accounts.registrations());
                    if (peer.pushed) {
                        peer.context.runOnContext(ignored -> {
                            if (!peer.closed) {
                                peer.socket.setWriteQueueMaxSize(2 * AccountWire.MAX_FRAME_BYTES);
                            }
                        });
                    }
                    peer.send(Transport.newBuilder().setReady(greeting).build());
                } else {
                    peer.answer(0, "hello", "INCOMPATIBLE_GREETING");
                }
                return;
            }
            if (frame.hasApplied() || frame.hasRebuild()) {
                viewFeedback(peer, frame);
                return;
            }
            Account request = frame.getRequest();
            if (!frame.hasRequest() || request.getVersion() != AccountWire.VERSION
                    || request.getRequest() <= peer.lastRequest || frame.getVisit() != peer.number
                    || frame.getRelease() != peer.number) {
                peer.answer(request.getRequest(), "error", "INVALID_SEQUENCE_OR_VISIT");
                return;
            }
            peer.lastRequest = request.getRequest();
            if (peer.pending) {
                peer.answer(request.getRequest(), request.getOperation(), "CREDENTIAL_CHECK_PENDING");
                return;
            }
            handle(peer, request);
        } catch (com.google.protobuf.InvalidProtocolBufferException invalid) {
            peer.close();
        } catch (IllegalArgumentException rejected) {
            // Callers can supply malformed UUIDs, never reflect their exception text or input to logs.
            peer.answer(peer.lastRequest, "error", reason(rejected));
        } catch (IOException | RuntimeException failure) {
            peer.answer(peer.lastRequest, "error", "ACCOUNT_OPERATION_FAILED");
        }
    }

    /**
     * Receive push credit under the exact live visit without advancing account request numbers.
     * A stale acknowledgement can arrive while a different visit is being admitted.
     * @param peer authenticated connection
     * @param frame scoped feedback transport
     */
    private void viewFeedback(Peer peer, Transport frame) {
        if (!peer.pushed || peer.number == 0 || frame.getVisit() != peer.number || frame.getRelease() != peer.number) {
            return;
        }
        try {
            Lease lease = requireLease(peer, true);
            Visit visit = currentVisit(lease);
            if (!world.current(visit)) {
                withdrawFencedVisit(peer, lease);
                return;
            }
            long sequence = frame.hasApplied() ? frame.getApplied() : frame.getRebuild();
            if (peer.delivery.feedback(peer.number, sequence, frame.hasRebuild()) && frame.hasApplied()) {
                world.confirmTravelView(visit);
            }
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            peer.close();
        }
    }

    /**
     * Select only explicitly enumerated public rejection codes.
     * @param failure rejected request
     * @return safe code
     */
    static String reason(IllegalArgumentException failure) {
        return switch (String.valueOf(failure.getMessage())) {
            case "LOGIN_REJECTED", "REGISTRATION_REJECTED", "INVALID_LOGIN", "PASSWORD_LENGTH", "PASSWORD_UNCHANGED",
                    "PASSWORD_CHANGE_REQUIRED", "CHARACTER_REJECTED", "CHARACTER_UNAVAILABLE",
                    "ADMIN_REQUIRED", "ACCOUNT_UNAVAILABLE", "LAST_ADMIN", "ACCOUNT_REQUIRED",
                    "INVALID_ORDER", "VISIT_REQUIRED", "OFFER_UNAVAILABLE", "RESUME_UNAVAILABLE",
                    "SOCIAL_DENIED", "CHAT_RATE_LIMIT", "DELETION_UNAVAILABLE", "DELETION_CLUSTER_UNAVAILABLE", "CHARACTER_BUSY",
                    "TRAVEL_ORDER_CONFLICT", "TRAVEL_UNAVAILABLE", "TRAVEL_QUOTE_REQUIRED", "TRAVEL_ACCESS_REQUIRED",
                    "TRAVEL_FUNDS_REQUIRED", "CLUSTER_MAINTENANCE" -> failure.getMessage();
            default -> "INVALID_REQUEST";
        };
    }

    /**
     * Dispatch the small authenticated dialect using existing generated messages.
     * @param peer incoming connection
     * @param request validated request
     * @throws IOException if an authorized operation fails to persist
     */
    private void handle(Peer peer, Account request) throws IOException {
        switch (request.getOperation()) {
            case "register" -> {
                requireGuest(peer);
                authenticateLater(peer, request, () -> {
                    String digest = accounts.preparePassword(request.getPassword());
                    return () -> {
                        accounts.register(request.getLogin(), digest);
                        peer.answer(request.getRequest(), "register", "REGISTERED");
                    };
                });
            }
            case "login" -> {
                requireGuest(peer);
                authenticateLater(peer, request, () -> {
                    var proof = accounts.verify(request.getLogin(), request.getPassword());
                    return () -> signIn(peer, request, accounts.authenticate(proof));
                });
            }
            case "take" -> take(peer, request);
            case "resume" -> resume(peer, request);
            case "change" -> {
                Lease lease = requireLease(peer, false);
                String login = accounts.active(lease.account).login();
                authenticateLater(peer, request, () -> {
                    var change = accounts.preparePasswordChange(login, request.getPassword(), request.getReplacement());
                    return () -> {
                        if (requireLease(peer, false) != lease) {
                            throw new IllegalArgumentException("ACCOUNT_REQUIRED");
                        }
                        accounts.changePassword(lease.account, change);
                        lease.authorization = accounts.active(lease.account).authorization();
                        if (browser != null) {
                            browser.revoke(lease.account);
                        }
                        lease.ticket = accounts.token();
                        lease.deletion = null;
                        lease.generation++;
                        peer.generation++;
                        peer.reply(state(request, lease, "PASSWORD_CHANGED"));
                    };
                });
            }
            case "logout" -> {
                Lease lease = requireLease(peer, false);
                leases.remove(lease.account);
                if (lease.visit != null) {
                    world.exitSocial(lease.visit);
                }
                detach(lease, Instant.now(), false);
                peer.answer(request.getRequest(), "logout", "SIGNED_OUT");
            }
            default -> authorized(peer, request, requireLease(peer, true));
        }
    }

    /**
     * Run JCA work outside the serial worker and finalize only on the still-current peer.
     * @param peer incoming connection
     * @param request request whose result is pending
     * @param work background work that returns a serial finalizer
     */
    private void authenticateLater(Peer peer, Account request, Supplier<Completion> work) {
        peer.pending = true;
        if (!password(() -> {
            Completion outcome;
            try {
                outcome = work.get();
            } catch (IllegalArgumentException rejected) {
                outcome = () -> peer.answer(request.getRequest(), request.getOperation(), reason(rejected));
            } catch (RuntimeException unavailable) {
                outcome = () -> peer.answer(request.getRequest(), request.getOperation(), "ACCOUNT_OPERATION_FAILED");
            }
            Completion completion = outcome;
            if (!submit(() -> {
                if (peer.closed) {
                    return;
                }
                peer.pending = false;
                try {
                    completion.apply();
                } catch (IllegalArgumentException rejected) {
                    peer.answer(request.getRequest(), request.getOperation(), reason(rejected));
                } catch (IOException | RuntimeException failure) {
                    peer.answer(request.getRequest(), request.getOperation(), "ACCOUNT_OPERATION_FAILED");
                }
            })) {
                peer.close();
            }
        })) {
            peer.pending = false;
            peer.answer(request.getRequest(), request.getOperation(), "ACCOUNT_BUSY");
        }
    }

    /**
     * Attach a fresh account lease or issue a challenge tied to the exact predecessor.
     * @param peer authenticated challenger
     * @param request incoming login
     * @param user currently verified account
     */
    private void signIn(Peer peer, Account request, LocalAccounts.User user) {
        Lease existing = leases.get(user.id());
        Instant now = Instant.now();
        if (existing != null && existing.authorization != user.authorization()) {
            revokeGameLease(user.id());
            existing = null;
        }
        if (existing != null && (existing.peer != null || valid(existing.deadline, now))) {
            var predecessor = existing;
            long offers = peers.stream().filter(candidate -> candidate != peer && !candidate.closed && candidate.offer != null
                    && candidate.offer.lease() == predecessor && candidate.offer.generation() == predecessor.generation
                    && valid(candidate.offer.deadline(), now)).count();
            if (offers >= TAKEOVER_LIMIT) {
                peer.answer(request.getRequest(), "login", "ACCOUNT_BUSY");
                return;
            }
            peer.offer = new Offer(accounts.token(), existing, existing.generation, now.plus(WINDOW));
            peer.reply(base(request).setMessage("TAKEOVER_OFFER").setReplacement(peer.offer.id()).build());
            return;
        }
        var lease = new Lease(user.id(), user.authorization());
        leases.put(user.id(), lease);
        attach(peer, lease);
        peer.reply(state(request, lease, user.change() ? "PASSWORD_CHANGE_REQUIRED" : "SIGNED_IN"));
    }

    /**
     * Confirm a nonexpired offer for exactly the observed prior lease.
     * @param peer current challenger
     * @param request explicit takeover confirmation
     * @throws IOException if reopening a disconnected character fails
     */
    private void take(Peer peer, Account request) throws IOException {
        requireGuest(peer);
        Offer offer = peer.offer;
        if (offer == null || !offer.id().equals(request.getReplacement()) || !valid(offer.deadline(), Instant.now())
                || leases.get(offer.lease().account) != offer.lease() || offer.generation() != offer.lease().generation) {
            throw new IllegalArgumentException("OFFER_UNAVAILABLE");
        }
        Lease prior = offer.lease();
        LocalAccounts.User user = sessionUser(prior);
        Instant checked = Instant.now();
        if (!takeoverValid(offer.deadline(), prior.deadline, prior.peer != null, checked)) {
            throw new IllegalArgumentException("OFFER_UNAVAILABLE");
        }
        boolean restored = false;
        if (prior.visit != null) {
            if (prior.peer != null) {
                expireRun(prior.peer, null, prior, checked);
                if (prior.peer.number == 0) {
                    throw new IllegalArgumentException("RUN_RETURN_PENDING");
                }
            }
            world.stop(prior.visit);
        } else if (prior.inWorld && !user.change()) {
            prior.visit = recoverVisit(prior, checked);
            restored = true;
        }
        Instant ready = Instant.now();
        if (!takeoverValid(offer.deadline(), prior.deadline, prior.peer != null, ready)) {
            if (restored) {
                endVisit(prior, ready);
            }
            throw new IllegalArgumentException("OFFER_UNAVAILABLE");
        }

        Peer replaced = prior.peer;
        if (replaced != null) {
            replaced.close();
            replaced.view = null;
            replaced.wizardDraft = null;
            replaced.lease = null;
            replaced.number = 0;
        }
        attach(peer, prior);
        peer.reply(state(request, prior, "TAKEN_OVER"));
        publish();
    }

    /**
     * Rebind a recent disconnected lease only with its current opaque ticket.
     * @param peer new compatible connection
     * @param request presented resume ticket
     * @throws IOException if reopening the selected character fails
     */
    private void resume(Peer peer, Account request) throws IOException {
        requireGuest(peer);
        Instant now = Instant.now();
        Lease lease = leases.values().stream().filter(candidate -> candidate.peer == null
                        && valid(candidate.deadline, now) && candidate.ticket.equals(request.getToken()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("RESUME_UNAVAILABLE"));
        LocalAccounts.User user = sessionUser(lease);
        Instant checked = Instant.now();
        if (!valid(lease.deadline, checked)) {
            throw new IllegalArgumentException("RESUME_UNAVAILABLE");
        }
        if (lease.inWorld && !user.change()) {
            lease.visit = recoverVisit(lease, checked);
        }
        Instant ready = Instant.now();
        if (!valid(lease.deadline, ready)) {
            if (lease.visit != null) {
                endVisit(lease, ready);
            }
            throw new IllegalArgumentException("RESUME_UNAVAILABLE");
        }
        attach(peer, lease);
        peer.reply(state(request, lease, "RESUMED"));
        publish();
    }

    /**
     * Reissue the resume ticket and wire visit identity only after fully admitted.
     * @param peer current connection owner
     * @param lease verified account lease
     */
    private void attach(Peer peer, Lease lease) {
        lease.peer = peer;
        peer.wizardDraft = null;
        lease.generation++;
        lease.ticket = accounts.token();
        lease.deadline = null;
        lease.deletion = null;
        peer.offer = null;
        peer.lease = lease;
        peer.number = lease.visit == null ? 0 : ++nextVisit;
        peer.view = !peer.personal || lease.visit == null ? null : world.observe(lease.visit);
    }

    /**
     * Fence one transport first, then schedule the exact world visit for independent cleanup.
     * @param lease previous account authority
     * @param now server wall clock
     * @param resumable whether the ordinary reconnect window remains authorized
     */
    private void detach(Lease lease, Instant now, boolean resumable) {
        if (lease.peer != null) {
            lease.peer.generation++;
            lease.peer.view = null;
            lease.peer.wizardDraft = null;
            lease.peer.lease = null;
            lease.peer.number = 0;
            lease.peer = null;
        }
        lease.deletion = null;
        endVisit(lease, now, resumable);
    }

    /**
     * Stop the former visit's controls and ask the same world binding to save and release.
     * @param lease current or detached authority which held the exact visit
     * @param now server wall clock
     * @return whether no pending cleanup remains for this visit
     */
    private boolean endVisit(Lease lease, Instant now) {
        return endVisit(lease, now, false);
    }

    /**
     * Record the original time of an involuntary disconnect before retrying cleanup.
     * @param lease previous account authority
     * @param now original departure time
     * @param resumable whether the seat may be reserved for an authorized reconnect
     * @return whether no pending cleanup remains
     */
    private boolean endVisit(Lease lease, Instant now, boolean resumable) {
        Visit visit = lease.visit;
        lease.visit = null;
        if (visit == null) {
            var pending = departures.get(lease.selected);
            if (!resumable && pending != null && pending.lease() == lease) {
                departures.put(lease.selected, new Departure(lease, pending.visit(), null, pending.waitingForCombat()));
                return finishDeparture(lease.selected, now);
            }
            return true;
        }
        departures.put(lease.selected, new Departure(lease, visit, resumable ? now : null, false));
        try {
            world.suspend(visit, now);
        } catch (IllegalStateException unavailable) {
            if (world.current(visit)) {
                throw unavailable;
            }
        }
        return finishDeparture(lease.selected, now);
    }

    /**
     * Keep a failed save or unresolved combat window bound to only the old visit.
     * @param character exact character whose prior visit may still be bound
     * @param now current wall time
     * @return whether a new visit may be admitted
     */
    private boolean finishDeparture(UUID character, Instant now) {
        Departure pending = departures.get(character);
        if (pending == null) {
            return true;
        }
        try {
            if (world.finishLeave(pending.visit(), now, pending.disconnectedAt())) {
                departures.remove(character, pending);
                return true;
            }
            departures.put(character, new Departure(pending.lease(), pending.visit(), pending.disconnectedAt(), true));
        } catch (IOException unavailable) {
            // Retry this exact visit after storage returns. The former wire authority stays fenced.
            departures.put(character, new Departure(pending.lease(), pending.visit(), pending.disconnectedAt(), false));
        }
        return false;
    }

    /**
     * A valid replacement can take over the same visit while combat alone still holds it.
     * @param lease verified resumable authority, never a new sign-in lease
     * @param now server wall clock
     * @return the same still-bound visit or the restored confirmed visit
     * @throws IOException if a pending write or the saved character prevents recovery
     */
    private Visit recoverVisit(Lease lease, Instant now) throws IOException {
        if (finishDeparture(lease.selected, now)) {
            return world.enter(accounts.hero(lease.account, lease.selected));
        }
        Departure pending = departures.get(lease.selected);
        if (pending.lease() == lease && pending.waitingForCombat()) {
            Visit recovered = pending.visit();
            if (world.pauseExpiredRun(recovered, now)) {
                var returned = world.expiredRun(recovered, Account.newBuilder().setOperation("run-return").build());
                if (returned.isEmpty()) {
                    throw new IOException("Private run return is pending");
                }
                recovered = returned.orElseThrow().visit();
            }
            world.reconnect(recovered, now);
            departures.remove(lease.selected, pending);
            return recovered;
        }
        throw new IOException("Character visit cleanup is pending");
    }

    /**
     * Reopen only a fully released character while keeping the caller's original offer on failure.
     * @param lease authorized account and selected character
     * @param now server wall clock
     * @return current admitted visit
     * @throws IOException if the prior visit still awaits cleanup or the saved character cannot enter
     */
    private Visit reopen(Lease lease, Instant now) throws IOException {
        if (!finishDeparture(lease.selected, now)) {
            throw new IOException("Character visit cleanup is pending");
        }
        return world.enter(accounts.hero(lease.account, lease.selected));
    }

    /**
     * Check expiry with a strict boundary.
     * @param deadline latest time, or null if no use is available
     * @param now authoritative current time
     * @return whether the deadline is still open
     */
    static boolean valid(Instant deadline, Instant now) {
        return deadline != null && now.isBefore(deadline);
    }

    /**
     * Revalidate both relevant deadlines just before replacing a transport.
     * @param offer exact takeover offer deadline
     * @param resume original reconnect deadline if the preceding connection is detached
     * @param connected whether the previous lease is still attached
     * @param now authoritative decision time
     * @return whether the offer still authorizes a replacement
     */
    static boolean takeoverValid(Instant offer, Instant resume, boolean connected, Instant now) {
        return valid(offer, now) && (connected || valid(resume, now));
    }

    /**
     * Ensure a challenge follows a separate unbound connection.
     * @param peer incoming connection
     */
    private static void requireGuest(Peer peer) {
        if (peer.lease != null) {
            throw new IllegalArgumentException("INVALID_ORDER");
        }
    }

    /**
     * Recheck the exact connection owns current authorization before dispatch.
     * @param peer incoming connection
     * @param playable whether a completed password change is required
     * @return current account lease
     */
    private Lease requireLease(Peer peer, boolean playable) {
        Lease lease = peer.lease;
        if (peer.closed || lease == null || leases.get(lease.account) != lease || lease.peer != peer) {
            throw new IllegalArgumentException("ACCOUNT_REQUIRED");
        }
        if (sessionUser(lease).change() && playable) {
            throw new IllegalArgumentException("PASSWORD_CHANGE_REQUIRED");
        }
        return lease;
    }

    /**
     * Recheck persisted authorization independently of process or connection lifetime.
     * @param lease previous authenticated binding
     * @return the current account projection if the original authorization is still valid
     */
    private LocalAccounts.User sessionUser(Lease lease) {
        var user = accounts.active(lease.account);
        if (lease.authorization != user.authorization()) {
            throw new IllegalArgumentException("ACCOUNT_REQUIRED");
        }
        return user;
    }

    /**
     * Dispatch generated roster operations and exact-token world commands.
     * @param peer authorized socket owner
     * @param request account operation
     * @param lease current authority
     * @throws IOException if the selected operation cannot persist
     */
    private void authorized(Peer peer, Account request, Lease lease) throws IOException {
        if (lease.visit != null && expireRun(peer, request, lease, Instant.now())) {
            publish();
            return;
        }
        switch (request.getOperation()) {
            case "roster" -> peer.reply(state(request, lease, "ROSTER"));
            case "admin-roster" -> inspectRoster(peer, request, lease);
            case "create" -> {
                requireOutOfWorld(lease);
                var fields = request.getRoster();
                accounts.create(lease.account, fields.getName(), fields.getRace(), fields.getForm());
                peer.reply(state(request, lease, "CHARACTER_CREATED"));
            }
            case "select" -> {
                requireOutOfWorld(lease);
                lease.selected = accounts.hero(lease.account, UUID.fromString(request.getRoster().getSelected())).id();
                peer.reply(state(request, lease, "CHARACTER_SELECTED"));
            }
            case "delete-preview" -> {
                requireOutOfWorld(lease);
                lease.deletion = previewDeletion(lease.account, UUID.fromString(request.getRoster().getSelected()));
                peer.reply(state(request, lease, "DELETION_CONFIRM_REQUIRED").toBuilder()
                        .setReplacement(lease.deletion.order().toString()).build());
            }
            case "delete-confirm" -> {
                UUID character = UUID.fromString(request.getRoster().getSelected());
                UUID order = UUID.fromString(request.getReplacement());
                confirmDeletion(lease.account, character, order, lease.deletion);
                lease.deletion = null;
                peer.reply(state(request, lease, "CHARACTER_DELETED").toBuilder().setReplacement(order.toString()).build());
            }
            case "enter" -> {
                requireOutOfWorld(lease);
                if (lease.selected == null) {
                    throw new IllegalArgumentException("CHARACTER_UNAVAILABLE");
                }
                lease.visit = reopen(lease, Instant.now());
                lease.inWorld = true;
                lease.deletion = null;
                peer.number = ++nextVisit;
                peer.view = peer.personal ? world.observe(lease.visit) : null;
                peer.reply(state(request, lease, "ENTERED"));
                publish();
            }
            case "leave" -> {
                currentVisit(lease);
                lease.inWorld = false;
                world.exitSocial(currentVisit(lease));
                peer.number = 0;
                peer.view = null;
                peer.wizardDraft = null;
                peer.generation++;
                boolean done = endVisit(lease, Instant.now());
                peer.reply(state(request, lease, done ? "LEFT" : "LEAVE_PENDING"));
                publish();
            }
            case "wizard" -> wizard(peer, request, lease);
            case "wizard-ground" -> wizardGround(peer, request, lease);
            case SocialWire.OPERATION -> peer.reply(world.social(currentVisit(lease), request.getSpecial(), request.getRequest()));
            case "play" -> {
                var play = request.getPlay();
                if (lease.visit == null && lease.selected != null && play.getAction().equals("travel-receipt")) {
                    peer.reply(world.clusterTravelReceipt(accounts.hero(lease.account, lease.selected), play, request.getRequest()));
                    return;
                }
                Visit visit = currentVisit(lease);
                if (play.hasRun()) {
                    run(peer, request, lease, visit);
                } else if (!play.hasCombatOrder() && (play.getAction().equals("travel") || play.getAction().equals("travel-receipt")
                        || play.getAction().equals("travel-preview"))) {
                    travel(peer, request, lease, visit);
                } else {
                    try {
                        peer.reply(world.play(visit, play, request.getRequest(), peer.view));
                    } catch (CareerService.UncertainCommit uncertain) {
                        lease.visit = null;
                        peer.view = null;
                        peer.wizardDraft = null;
                        peer.number = 0;
                        peer.generation++;
                        peer.answer(request.getRequest(), request.getOperation(), "CAREER_UNCERTAIN");
                    }
                }
                publish();
            }
            case "frame" -> {
                Visit visit = currentVisit(lease);
                if (request.getPlay().hasReceiptQuery()) {
                    peer.reply(world.play(visit, request.getPlay(), request.getRequest()).toBuilder().setOperation("frame").build());
                } else if (peer.pushed) {
                    peer.answer(request.getRequest(), request.getOperation(), "VIEW_PUSH_ACTIVE");
                } else {
                    world.confirmTravelView(visit);
                    var frame = peer.view == null ? world.frame(visit)
                            : world.personalFrame(visit, peer.view, request.getPlay().getBase());
                    peer.reply(base(request).setPlay(frame).build());
                }
            }
            default -> throw new IllegalArgumentException("INVALID_ORDER");
        }
    }

    /**
     * Run a wizard operation only while this exact attached account and its visit are currently authorized.
     * @param peer authenticated socket scope
     * @param request separately discriminated account command
     * @param lease verified current account attachment
     * @throws IOException if a confirmed wizard effect cannot be recovered
     */
    private void wizard(Peer peer, Account request, Lease lease) throws IOException {
        if (lease.visit == null || !accounts.active(lease.account).wizard() || !request.hasSpecial()
                || request.getAllFields().keySet().stream().anyMatch(field -> !Set.of(1, 2, 3, 18).contains(field.getNumber()))) {
            peer.wizardDraft = null;
            peer.answer(request.getRequest(), request.getOperation(), "WIZARD_UNAVAILABLE");
            return;
        }
        Visit visit = lease.visit;
        try {
            var result = wizardTools.execute(visit, lease.account, request.getSpecial(), peer.wizardDraft);
            peer.wizardDraft = result.draft();
            peer.reply(base(request).setMessage(result.status()).setSpecial(result.content()).build());
            publish();
        } catch (IllegalArgumentException | IllegalStateException rejected) {
            peer.wizardDraft = null;
            peer.answer(request.getRequest(), request.getOperation(), "WIZARD_UNAVAILABLE");
        } catch (TravelService.UncertainCommit uncertain) {
            withdrawUncertainWizard(peer, request, lease, visit);
        }
    }

    /**
     * Run the restricted desktop ground operation for the exact attached, currently privileged world visit.
     * @param peer authenticated socket scope
     * @param request separately discriminated generated account command
     * @param lease verified current account attachment
     * @throws IOException if a confirmed wizard effect cannot be recovered
     */
    private void wizardGround(Peer peer, Account request, Lease lease) throws IOException {
        if (!lease.inWorld || lease.visit == null || !accounts.active(lease.account).wizard()) {
            peer.wizardDraft = null;
            peer.answer(request.getRequest(), request.getOperation(), "WIZARD_UNAVAILABLE");
            return;
        }
        Visit visit = lease.visit;
        try {
            if (!request.hasWizardGround() || !request.getUnknownFields().asMap().isEmpty()
                    || request.getAllFields().keySet().stream()
                    .anyMatch(field -> !GROUND_REQUEST_FIELDS.contains(field.getNumber()))) {
                throw new IllegalArgumentException("Invalid ground request");
            }
            var result = wizardTools.executeGround(visit, lease.account, request.getWizardGround(), peer.wizardDraft);
            peer.wizardDraft = result.draft();
            peer.reply(base(request).setWizard(true).setMessage(result.status()).setWizardGroundView(result.content()).build());
            if (request.getWizardGround().getAction() == WizardGround.Action.CONFIRM) {
                publish();
            }
        } catch (IllegalArgumentException | IllegalStateException | NoSuchFileException rejected) {
            peer.wizardDraft = null;
            peer.reply(base(request).setWizard(true).setMessage("WIZARD_UNAVAILABLE").build());
        } catch (TravelService.UncertainCommit uncertain) {
            withdrawUncertainWizard(peer, request, lease, visit);
        } catch (IOException unavailable) {
            peer.wizardDraft = null;
            throw unavailable;
        }
    }

    /**
     * Fence privileged views after an ambiguous staged intervention.
     * @param peer authenticated socket scope
     * @param request correlated wizard request
     * @param lease verified attachment before withdrawal
     * @param visit previously active visit
     */
    private void withdrawUncertainWizard(Peer peer, Account request, Lease lease, Visit visit) {
        long withdrawn = peer.number;
        world.discardStaleRunVisit(visit);
        uncertainTravel(peer, request, lease, "WIZARD_UNCERTAIN");
        peer.send(Transport.newBuilder().setVisit(withdrawn).setRelease(withdrawn).setWithdraw(0).build());
        withdrawStaleRunViews(visit);
    }

    /**
     * Enforce one exact visit's run deadline from either the timer or the next input.
     * @param peer authenticated socket owner
     * @param request original correlated command, or null for a server-driven return
     * @param lease active authority
     * @param now authoritative deadline check time
     * @return whether the old private scope was retired or must wait for its return
     * @throws IOException if the current run deadline cannot be read
     */
    private boolean expireRun(Peer peer, Account request, Lease lease, Instant now) throws IOException {
        Visit visit = lease.visit;
        if (!world.pauseExpiredRun(visit, now)) {
            return false;
        }
        Account replyHeader = request == null ? Account.newBuilder().setOperation("run-return").build() : request;
        try {
            var result = world.expiredRun(visit, replyHeader);
            if (result.isPresent()) {
                var returned = result.orElseThrow();
                installTravel(peer, lease, visit, returned);
                if (request == null) {
                    peer.send(Transport.newBuilder().setVisit(peer.number).setRelease(peer.number)
                            .setUpdate(returned.response()).build());
                } else {
                    peer.reply(returned.response());
                }
                return true;
            }
        } catch (TravelService.UncertainCommit uncertain) {
            lease.visit = null;
        } catch (IOException | IllegalArgumentException | IllegalStateException unavailable) {
            // The serial timer may retry the same stopped world binding when the public return becomes available.
        }
        withdrawExpiredRun(peer);
        if (request != null) {
            peer.answer(request.getRequest(), request.getOperation(), lease.visit == null ? "RUN_UNCERTAIN" : "RUN_RETURN_PENDING");
        }
        return true;
    }

    /**
     * Revoke the original exact wire visit once while its private world binding is stopped.
     * @param peer client whose original private authorization ended
     */
    private static void withdrawExpiredRun(Peer peer) {
        long withdrawn = peer.number;
        if (withdrawn != 0) {
            peer.number = 0;
            peer.view = null;
            peer.wizardDraft = null;
            peer.generation++;
            peer.send(Transport.newBuilder().setVisit(withdrawn).setRelease(withdrawn).setWithdraw(0).build());
        }
    }

    /**
     * Handle a typed instance operation on the negotiated personal channel.
     * @param peer authenticated socket owner
     * @param request correlated generated command
     * @param lease exact active authority
     * @param visit current visit
     * @throws IOException if the original command cannot be completed
     */
    private void run(Peer peer, Account request, Lease lease, Visit visit) throws IOException {
        if (!peer.personal || peer.view == null) {
            peer.answer(request.getRequest(), request.getOperation(), "RUN_UNAVAILABLE");
            return;
        }
        try {
            travelReply(peer, lease, visit, world.run(visit, request.getPlay(), request.getRequest()));
        } catch (TravelService.UncertainCommit uncertain) {
            uncertainTravel(peer, request, lease, "RUN_UNCERTAIN");
            withdrawStaleRunViews(visit);
        }
    }

    /**
     * Revoke every attached scope that used a withdrawn private area load.
     * @param affected previous exact visit of the failed private booking
     */
    private void withdrawStaleRunViews(Visit affected) {
        AreaId area = affected.location().areaId();
        for (Peer peer : peers) {
            Lease lease = peer.lease;
            if (lease != null && lease.visit != null && lease.visit.location().areaId().equals(area)
                    && world.discardStaleRunVisit(lease.visit)) {
                long withdrawn = peer.number;
                lease.visit = null;
                peer.view = null;
                peer.wizardDraft = null;
                peer.number = 0;
                peer.generation++;
                peer.send(Transport.newBuilder().setVisit(withdrawn).setRelease(withdrawn).setWithdraw(0).build());
            }
        }
    }

    /**
     * Install only a proven arrival, revoking the source authorization if durable outcome is uncertain.
     * @param peer authenticated connection
     * @param request client journey request or receipt lookup
     * @param lease active account authority
     * @param visit exact pre-order visit
     * @throws IOException if the operation fails without replacing the source authorization
     */
    private void travel(Peer peer, Account request, Lease lease, Visit visit) throws IOException {
        try {
            travelReply(peer, lease, visit, world.travel(visit, request.getPlay(), request.getRequest()));
        } catch (TravelService.UncertainCommit uncertain) {
            uncertainTravel(peer, request, lease, "TRAVEL_UNCERTAIN");
        }
    }

    /**
     * Install exactly one proven replacement view for private or public transport.
     * @param peer authenticated connection
     * @param lease active authority
     * @param visit prior authorized visit
     * @param reply matched original or newly confirmed journey result
     */
    private void travelReply(Peer peer, Lease lease, Visit visit, AccountWorld.TravelReply reply) {
        installTravel(peer, lease, visit, reply);
        peer.reply(reply.response());
    }

    /**
     * Install a confirmed authorized replacement for both requested and autonomous travel.
     * @param peer authenticated owner
     * @param lease exact attached lease
     * @param previous previously admitted visit
     * @param reply complete original or newly confirmed journey
     */
    private void installTravel(Peer peer, Lease lease, Visit previous, AccountWorld.TravelReply reply) {
        if (reply.visit() != previous) {
            lease.visit = reply.visit();
            peer.wizardDraft = null;
            lease.inWorld = lease.visit != null;
            peer.view = peer.personal && lease.inWorld ? world.observe(lease.visit) : null;
            peer.number = lease.inWorld ? ++nextVisit : 0;
            peer.generation++;
        }
    }

    /**
     * Fence the old scope when the store cannot prove an operation outcome.
     * @param peer authenticated peer
     * @param request correlated operation
     * @param lease previously active authority
     * @param code bounded safe result
     */
    private static void uncertainTravel(Peer peer, Account request, Lease lease, String code) {
        lease.visit = null;
        peer.view = null;
        peer.wizardDraft = null;
        peer.number = 0;
        peer.generation++;
        peer.answer(request.getRequest(), request.getOperation(), code);
    }

    /**
     * Issue a finite challenge for one currently owned, out-of-world character.
     * @param account authenticated owner
     * @param character exact figure selected for deletion
     * @return private confirmation to hold in the current adapter session
     * @throws IllegalArgumentException if the figure is unavailable or still bound to the world
     */
    DeletionOffer previewDeletion(UUID account, UUID character) {
        accounts.hero(account, character);
        checkDeletionAvailable(account, character);
        return new DeletionOffer(character, UUID.randomUUID(), Instant.now().plus(WINDOW));
    }

    /**
     * Replay an existing receipt or confirm the exact current adapter's pending deletion.
     * @param account authenticated owner
     * @param character exact figure selected for deletion
     * @param order issued confirmation identifier
     * @param offer current adapter-specific pending deletion, if one exists
     * @throws IOException if the transaction or private receipt cannot be restored
     * @throws IllegalArgumentException if the authorization, state or challenge does not permit deletion
     */
    void confirmDeletion(UUID account, UUID character, UUID order, DeletionOffer offer) throws IOException {
        if (!accounts.deleted(account, character, order)) {
            if (offer == null || !offer.character().equals(character) || !offer.order().equals(order)
                    || !valid(offer.deadline(), Instant.now())) {
                throw new IllegalArgumentException("DELETION_UNAVAILABLE");
            }
            checkDeletionAvailable(account, character);
            accounts.delete(account, character, order);
        }
        Lease lease = leases.get(account);
        if (lease != null && character.equals(lease.selected)) {
            lease.selected = null;
        }
        if (browser != null) {
            browser.forgetCharacter(account, character);
        }
    }

    /**
     * Check game-side binding even for a request from an independently signed-in browser.
     * @param account authenticated owner
     * @param character exact figure requested for deletion
     * @throws IllegalArgumentException if the account is in-game or the character is still bound
     */
    private void checkDeletionAvailable(UUID account, UUID character) {
        if (accounts.clusterMode()) {
            throw new IllegalArgumentException("DELETION_CLUSTER_UNAVAILABLE");
        }
        Instant now = Instant.now();
        Lease lease = leases.get(account);
        if (lease != null && lease.inWorld && (lease.peer != null || valid(lease.deadline, now))
                || !finishDeparture(character, now)) {
            throw new IllegalArgumentException("CHARACTER_BUSY");
        }
    }

    /**
     * Extract the exact admitted world token for the already validated peer.
     * @param lease current lease
     * @return current visit
     */
    private static Visit currentVisit(Lease lease) {
        if (lease.visit == null) {
            throw new IllegalArgumentException("VISIT_REQUIRED");
        }
        return lease.visit;
    }

    /**
     * Keep roster edits outside an active visit.
     * @param lease current lease
     */
    private static void requireOutOfWorld(Lease lease) {
        if (lease.visit != null) {
            throw new IllegalArgumentException("INVALID_ORDER");
        }
    }

    /**
     * Project a foreign account for inspection without admitting or selecting any character.
     * @param peer authenticated requesting connection
     * @param request exact account name to inspect
     * @param lease active administrator candidate
     * @throws IllegalArgumentException if the current lease or request cannot authorize inspection
     */
    private void inspectRoster(Peer peer, Account request, Lease lease) {
        requireOutOfWorld(lease);
        if (!request.getUnknownFields().asMap().isEmpty()
                || request.getAllFields().keySet().stream().anyMatch(field -> !ADMIN_ROSTER_FIELDS.contains(field.getNumber()))) {
            throw new IllegalArgumentException("INVALID_ORDER");
        }
        var roster = AdminRoster.newBuilder();
        accounts.inspectRoster(lease.account, lease.authorization, request.getLogin()).forEach(hero ->
                roster.addHeroes(AdminHero.newBuilder().setName(hero.name()).setRace(hero.race())));
        peer.reply(base(request).setMessage("ADMIN_ROSTER").setAdminRoster(roster).build());
    }

    /**
     * Construct only the account's own roster and public playable race definitions.
     * @param request matched request
     * @param lease authenticated owner
     * @param status safe response code
     * @return private generated answer
     */
    private Account state(Account request, Lease lease, String status) {
        var user = accounts.active(lease.account);
        var answer = base(request).setMessage(status).setToken(lease.ticket).setChange(user.change()).setWizard(user.wizard())
                .setAccountAdmin(!user.change() && user.admin());
        if (!user.change()) {
            var roster = Roster.newBuilder().setLimit(LocalAccounts.HERO_LIMIT)
                    .addRaces(race("human", "Mensch")).addRaces(race("orc", "Ork"));
            accounts.heroes(lease.account).forEach(hero -> roster.addHeroes(Hero.newBuilder().setId(hero.id().toString())
                    .setName(hero.name()).setRace(hero.race()).setForm(hero.form()).setVocation(world.rosterVocation(hero))));
            if (lease.selected != null) {
                roster.setSelected(lease.selected.toString());
            }
            answer.setRoster(roster);
        }
        return answer.build();
    }

    /**
     * Encode catalogue values from the supported race definitions.
     * @param id stable race ID and model key
     * @param name displayed catalogue name
     * @return generated race
     */
    private static Race race(String id, String name) {
        return Race.newBuilder().setId(id).setLabel(name).setModel(id).setHeightCm(180).setRadiusCm(43)
                .setVision(100).setVisibility(100).setPlayable(true).addAllForms(LocalAccounts.forms()).build();
    }

    /**
     * Build the generated reply header for a request.
     * @param request matched request
     * @return reply builder
     */
    private static Account.Builder base(Account request) {
        return Account.newBuilder().setRequest(request.getRequest()).setVersion(AccountWire.VERSION)
                .setOperation(request.getOperation());
    }

    /** Send current views only for active, exact lease owners. */
    private void publish() {
        for (Peer peer : peers) {
            var lease = peer.lease;
            if (peer.closed || lease == null || lease.peer != peer || lease.visit == null) {
                continue;
            }
            if (!world.current(lease.visit)) {
                withdrawFencedVisit(peer, lease);
            } else if (peer.pushed) {
                peer.delivery.changed();
            } else if (!peer.personal && peer.number > 0) {
                try {
                    sessionUser(lease);
                    var view = world.frame(lease.visit);
                    peer.send(Transport.newBuilder().setVisit(peer.number).setRelease(peer.number)
                            .setUpdate(Account.newBuilder().setVersion(AccountWire.VERSION).setOperation("frame")
                                    .setPlay(view)).build());
                } catch (IllegalArgumentException | IllegalStateException unavailable) {
                    withdrawFencedVisit(peer, lease);
                }
            }
        }
    }

    /**
     * Use the account pulse to deliver coalesced observations with action traffic taking priority.
     * An unapplied observation or queued command prevents another observation from passing that command.
     * Projection and exploration persistence use the same authorized path as a legacy poll.
     */
    private void publishPersonalViews() {
        for (Peer peer : peers) {
            Lease lease = peer.lease;
            if (!peer.pushed || peer.closed || peer.number == 0 || lease == null || lease.peer != peer
                    || lease.visit == null || peer.view == null || peer.queued.get() != 0
                    || peer.outgoing.get() != 0 || !peer.delivery.ready(peer.number)) {
                continue;
            }
            try {
                try {
                    sessionUser(lease);
                } catch (IllegalArgumentException revoked) {
                    revokeGameLease(lease.account);
                    continue;
                }
                if (!world.current(lease.visit)) {
                    withdrawFencedVisit(peer, lease);
                    continue;
                }
                var frame = world.personalFrame(lease.visit, peer.view, peer.delivery.base());
                long visit = peer.number;
                peer.delivery.issued(frame.getSequence());
                peer.sendPersonal(Transport.newBuilder().setVisit(visit).setRelease(visit)
                        .setUpdate(Account.newBuilder().setVersion(AccountWire.VERSION)
                                .setOperation(ViewWire.OPERATION).setPlay(frame)).build(), frame.getSequence());
            } catch (IOException | java.io.UncheckedIOException unavailable) {
                // Retry a failed private observation without consuming the recipient's delivery credit.
            } catch (IllegalArgumentException | IllegalStateException stale) {
                withdrawFencedVisit(peer, lease);
            }
        }
    }

    /**
     * Withdraw only the exact network binding whose area is no longer authorized.
     * @param peer authenticated connection
     * @param lease previous active lease
     */
    private static void withdrawFencedVisit(Peer peer, Lease lease) {
        long previous = peer.number;
        lease.visit = null;
        lease.inWorld = false;
        peer.number = 0;
        peer.view = null;
        peer.generation++;
        if (previous != 0) {
            peer.send(Transport.newBuilder().setVisit(previous).setRelease(previous).setWithdraw(0).build());
        }
    }

    /**
     * Immediately remove revoked account authority in both adapters.
     * @param account account whose password or privileges changed
     */
    void revoke(UUID account) {
        if (browser != null) {
            browser.revoke(account);
        }
        revokeGameLease(account);
    }

    /**
     * Remove the exact game lease and stop its controls without disturbing independent browser sessions.
     * @param account account whose game lease is no longer authorized
     */
    private void revokeGameLease(UUID account) {
        Lease lease = leases.remove(account);
        if (lease != null) {
            if (lease.peer != null) {
                lease.peer.close();
            }
            detach(lease, Instant.now(), false);
            publish();
        }
    }

    /**
     * Stop controls on connection loss and retain only the time-bounded authorized resume.
     * @param peer closed connection
     */
    private void disconnected(Peer peer) {
        if (!peers.remove(peer) || peer.lease == null || peer.lease.peer != peer) {
            return;
        }
        Lease lease = peer.lease;
        Instant now = Instant.now();
        lease.deadline = now.plus(WINDOW);
        detach(lease, now, true);
        publish();
    }

    /** Advance the world and process disconnected or unresponsive connections. */
    private void tick() {
        try {
            long now = System.nanoTime();
            for (Peer peer : new ArrayList<>(peers)) {
                if (peer.closed || now - peer.lastPong > TimeUnit.SECONDS.toNanos(15)) {
                    peer.close();
                    disconnected(peer);
                } else if (now - peer.lastPing > TimeUnit.SECONDS.toNanos(5)) {
                    peer.lastPing = now;
                    peer.context.runOnContext(ignored -> {
                        if (!peer.closed) {
                            peer.socket.writePing(Buffer.buffer());
                        }
                    });
                }
            }
            Instant wall = Instant.now();
            revokeChangedAccounts(wall);
            leases.values().removeIf(lease -> lease.peer == null && !valid(lease.deadline, wall));
            boolean released = false;
            for (UUID character : List.copyOf(departures.keySet())) {
                released |= finishDeparture(character, wall);
            }
            for (Peer peer : List.copyOf(peers)) {
                var lease = peer.lease;
                if (!peer.closed && lease != null && lease.peer == peer && lease.visit != null
                        && lease.visit.location().areaId().zoneMapId().isEmpty()) {
                    try {
                        long generation = peer.generation;
                        expireRun(peer, null, lease, wall);
                        released |= generation != peer.generation;
                    } catch (IOException | IllegalStateException unavailable) {
                        // An affected visit is retried independently of the other connected characters.
                    }
                }
            }
            if (world.advance(now) || released) {
                publish();
            }
            publishPersonalViews();
        } catch (RuntimeException failure) {
            for (Peer peer : peers) {
                peer.close();
            }
        }
    }

    /**
     * Close stale cluster leases without waiting for the owner to send another command.
     * @param now current server time for scheduling the next shared register read
     */
    private void revokeChangedAccounts(Instant now) {
        if (!accounts.clusterMode() || leases.isEmpty() || now.isBefore(checkAuthorityAt)) {
            return;
        }
        checkAuthorityAt = now.plusSeconds(1);
        try {
            var authorized = accounts.activeAuthorizations();
            leases.values().stream().filter(lease -> authorized.getOrDefault(lease.account, -1L) != lease.authorization)
                    .map(lease -> lease.account).toList().forEach(this::revokeGameLease);
        } catch (java.io.UncheckedIOException unavailable) {
            // Normal commands still require the current shared register. Retry passive reconciliation on the next deadline.
        }
    }

    /**
     * Finish local visit cleanup before stopping the worker.
     * @param event Quarkus shutdown notification
     * @throws InterruptedException if shutdown is interrupted
     */
    void stop(@Observes ShutdownEvent event) throws InterruptedException {
        ScheduledThreadPoolExecutor closing;
        synchronized (lifecycle) {
            closing = worker;
            if (closing == null) {
                return;
            }
            worker = null;
            passwords.shutdownNow();
            passwords = null;
            closing.execute(() -> {
                for (Peer peer : new ArrayList<>(peers)) {
                    peer.close();
                    disconnected(peer);
                }
            });
            closing.shutdown();
        }
        if (!closing.awaitTermination(5, TimeUnit.SECONDS)) {
            closing.shutdownNow();
        }
    }

    /** Final authorization and publication on the serial worker. */
    @FunctionalInterface
    private interface Completion {
        /**
         * Finalize one completed credential check.
         * @throws IOException if a confirmed change cannot be saved
         */
        void apply() throws IOException;
    }

    /**
     * Confirmation tied to the exact previous lease.
     * @param id opaque identifier for this exact offer
     * @param lease observed lease
     * @param generation attachment generation when the offer was created
     * @param deadline last possible confirmation time
     */
    private record Offer(String id, Lease lease, long generation, Instant deadline) { }

    /** Session and selected character state independent of individual network connections. */
    private static final class Lease {
        /** Authenticated account identity. */
        private final UUID account;
        /** Persisted authorization when the session was issued or the owner changed its password. */
        private long authorization;
        /** Current owner connection, or null during the resume window. */
        private Peer peer;
        /** Current single-use resume token, rotated on attachment. */
        private String ticket;
        /** Previously selected owned character, if any. */
        private UUID selected;
        /** Whether a visit should be reopened on recovery. */
        private boolean inWorld;
        /** Currently admitted world token. */
        private Visit visit;
        /** Current attachment generation used to expire stale takeover offers. */
        private long generation;
        /** Deadline waiting for resume. */
        private Instant deadline;
        /** Uncommitted confirmation held by only the active game attachment. */
        private DeletionOffer deletion;

        /**
         * Start a lease for the verified account.
         * @param account authenticated identity
         * @param authorization persisted authorization of the verified account
         */
        private Lease(UUID account, long authorization) {
            this.account = account;
            this.authorization = authorization;
        }
    }

    /**
     * Exact world binding after its network authority was fenced.
     * @param lease formerly owning lease, eligible only while separately authorized for recovery
     * @param visit exact world binding
     * @param disconnectedAt original involuntary disconnect time, if the seat can be held
     * @param waitingForCombat whether the visit is held only by its confirmed quiet period
     */
    private record Departure(Lease lease, Visit visit, Instant disconnectedAt, boolean waitingForCombat) { }

    /**
     * One out-of-world confirmation tied to its exact character and adapter session.
     * @param character owned selected figure
     * @param order opaque deletion UUID
     * @param deadline latest time it may create a new booking
     */
    record DeletionOffer(UUID character, UUID order, Instant deadline) { }

    /** Worker-owned connection authority and bounded transport queues. */
    private static final class Peer {
        /** Local WebSocket. */
        private final ServerWebSocket socket;
        /** Vert.x event-loop owner of the socket. */
        private final Context context;
        /** Outstanding inbound messages. */
        private final AtomicInteger queued = new AtomicInteger();
        /** Outstanding outgoing messages. */
        private final AtomicInteger outgoing = new AtomicInteger();
        /** Whether a compatible greeting succeeded. */
        private boolean ready;
        /** Whether the client requested the complete personal-view capability pair. */
        private boolean personal;
        /** Whether the client and server negotiated bounded unsolicited personal views. */
        private boolean pushed;
        /** Credit for one unapplied personal observation on the exact current visit. */
        private final PersonalViewDelivery delivery = new PersonalViewDelivery();
        /** Private view scope bound to this peer's exact current visit. */
        private PersonalViews.Session view;
        /** Unconfirmed wizard change confined to this peer and its exact active visit. */
        private WizardTools.Draft wizardDraft;
        /** Whether a credential check is awaiting finalization. */
        private boolean pending;
        /** Whether the socket was fenced or disconnected. */
        private volatile boolean closed;
        /** Outbound generation used to discard earlier queued private data. */
        private volatile long generation;
        /** Last pong event read by the transport. */
        private volatile long lastPong = System.nanoTime();
        /** Last transport heartbeat dispatched. */
        private long lastPing = System.nanoTime();
        /** Last processed positive request. */
        private long lastRequest;
        /** Active visit and release wire number, zero outside the world. */
        private volatile long number;
        /** Confirmed authority bound to this peer. */
        private Lease lease;
        /** Explicit takeover challenge waiting for confirmation. */
        private Offer offer;

        /**
         * Bind to the transport's owning context.
         * @param socket upgraded connection
         * @param context event-loop owner
         */
        private Peer(ServerWebSocket socket, Context context) {
            this.socket = socket;
            this.context = context;
        }

        /**
         * Return an account result with this connection's current visit and release.
         * @param response generated private account payload
         */
        private void reply(Account response) {
            send(Transport.newBuilder().setVisit(number).setRelease(number).setResponse(response).build());
        }

        /**
         * Return a bounded status reply with no reflected user data.
         * @param request related request number
         * @param operation known discriminator
         * @param message public status
         */
        private void answer(long request, String operation, String message) {
            reply(Account.newBuilder().setRequest(request).setVersion(AccountWire.VERSION)
                    .setOperation(operation.length() <= 24 ? operation : "error").setMessage(message).build());
        }

        /**
         * Limit the outgoing queue and recheck the generation on the event loop.
         * @param message authorized generated envelope
         */
        private void send(Transport message) {
            if (message.getSerializedSize() > AccountWire.MAX_FRAME_BYTES) {
                close();
                return;
            }
            long stamp = generation;
            if (outgoing.incrementAndGet() > 16) {
                outgoing.decrementAndGet();
                close();
                return;
            }
            context.runOnContext(ignored -> {
                try {
                    if (!closed && stamp == generation) {
                        if (socket.writeQueueFull()) {
                            close();
                        } else {
                            socket.writeBinaryMessage(Buffer.buffer(message.toByteArray()));
                        }
                    }
                } finally {
                    outgoing.decrementAndGet();
                }
            });
        }

        /**
         * Send one personal observation without forcing a stalled view onto the account output.
         * The exact admission and output generation are checked on the socket's owning context.
         * @param message already filtered observation for this peer
         * @param sequence issued view event to release if it could not be written
         */
        private void sendPersonal(Transport message, long sequence) {
            if (message.getSerializedSize() > AccountWire.MAX_FRAME_BYTES) {
                close();
                return;
            }
            long stamp = generation;
            long visit = message.getVisit();
            context.runOnContext(ignored -> {
                if (closed || stamp != generation || visit != number || socket.writeQueueFull()) {
                    delivery.unsent(visit, sequence);
                } else {
                    socket.writeBinaryMessage(Buffer.buffer(message.toByteArray())).onFailure(failure -> close());
                }
            });
        }

        /** Fence queued input and output, then schedule native closure. */
        private void close() {
            closed = true;
            context.runOnContext(ignored -> {
                if (!socket.isClosed()) {
                    socket.close();
                }
            });
        }
    }
}
