package de.jadventure.client;

import de.jadventure.client.view.PersonalViewState;
import de.jadventure.client.view.PersonalViewState.Scene;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.AccountWire;
import de.jadventure.facade.game.client.protocol.Greeting;
import de.jadventure.facade.game.client.protocol.InventoryResult;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.ViewWire;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Verify opt-in personal view delivery through two ordinary packaged-server account connections.
 *
 * <p>Use a wire peer instead of an automatically acknowledging desktop connection so the test can delay
 * acknowledgment and count every view released before an independent account reply. Apply delivered frames
 * through {@link PersonalViewState}, the desktop's actual scene reducer.</p>
 */
final class PushedPersonalAccountProbe {
    /** Disposable password unique to this temporary fixture. */
    private static final String PASSWORD = "Exercise-only-P86";
    /** Login used for the moving character, including a later polled reconnect. */
    private static final String EAST = "eastpush";
    /** Public name of the moving character. */
    private static final String MOVER = "Push East";
    /** Maximum time for one check of a real local exchange or confirmed movement. */
    private static final Duration WAIT = Duration.ofSeconds(6);

    /** Run only from the isolated package harness. */
    private PushedPersonalAccountProbe() { }

    /**
     * Check push, exact receipts, lost-basis replacement and legacy polling using the same two accounts.
     * @param arguments loopback listener port
     * @throws Exception if a connection, account command or observation fails
     */
    public static void main(String[] arguments) throws Exception {
        int port = Integer.parseInt(arguments[0]);
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
             var west = new Peer(client, port, AccountWire.pushedGreeting(false));
             var east = new Peer(client, port, AccountWire.pushedGreeting(false))) {
            admit(west, "westpush", "Push West");
            String eastId = admit(east, EAST, MOVER);

            var observer = new PersonalViewState();
            observer.enter(west.visit, west.release);
            Transport baseline = west.view(WAIT.toNanos());
            require(baseline.getUpdate().getPlay().getBase() == 0, "standing observer receives a full view without polling");
            require(observer.apply(baseline) == PersonalViewState.Outcome.APPLIED, "desktop accepts unsolicited baseline");
            require(observer.scene().orElseThrow().terrain().eyeX() == 1.5
                    && observer.scene().orElseThrow().terrain().eyeY() == 1.5, "west remains at the fixture entrance");
            require(observer.scene().orElseThrow().terrain().decorations().stream()
                            .anyMatch(part -> part.getCell() == ViewWire.pair(4, 1)
                                    && part.getArtwork().equals("door") && !part.getOpen()),
                    "initial unsolicited view reports the authored closed gate");
            west.applied(baseline);
            Transport visible = observe(west, observer, scene -> scene.actors().values().stream()
                    .anyMatch(actor -> MOVER.equals(actor.getName())), "second account enters the observer's sight");
            west.applied(visible);

            var mover = new PersonalViewState();
            mover.enter(east.visit, east.release);
            Transport eastBase = observe(east, mover, scene -> true, "moving profile receives an independent baseline");
            require(observer.apply(eastBase) == PersonalViewState.Outcome.IGNORED, "other account release cannot modify the observer");
            east.applied(eastBase);
            move(east, 2.5, 3.5);
            Transport delayed = observe(west, observer, scene -> at(scene, MOVER, 2.5, 3.5),
                    "standing observer receives the other character's confirmed move");
            require(delayed.getUpdate().getPlay().getBase() != 0, "confirmed movement updates the current scene with a delta");
            east.applied(observe(east, mover, scene -> eyeAt(scene, 2.5, 3.5), "moving profile confirms its first destination"));

            move(east, 6.5, 3.5);
            east.applied(observe(east, mover, scene -> eyeAt(scene, 6.5, 3.5), "second move runs while west withholds confirmation"));
            InventoryResult receipt = receiptDuringStall(west, observer);
            west.applied(delayed);

            observer.enter(west.visit, west.release);
            Transport fallenBehind = west.view(WAIT.toNanos());
            require(observer.apply(fallenBehind) == PersonalViewState.Outcome.REBUILD && observer.scene().isEmpty(),
                    "a real delta without its local base clears the desktop scene");
            west.send(west.signal().setRebuild(fallenBehind.getUpdate().getPlay().getSequence()));
            Transport rebuilt = west.view(WAIT.toNanos());
            require(rebuilt.getUpdate().getPlay().getBase() == 0
                            && observer.apply(rebuilt) == PersonalViewState.Outcome.APPLIED,
                    "an explicit rebuild returns a new unsolicited filtered baseline");
            require(observer.scene().orElseThrow().carried().contains(receipt.getItem()), "rebuilt scene restores confirmed owner inventory");
            west.applied(rebuilt);

            move(east, 6.5, 1.5);
            east.applied(observe(east, mover, scene -> eyeAt(scene, 6.5, 1.5), "mover reaches the far side of the closed gate"));
            Transport hidden = observe(west, observer, scene -> {
                        require(scene.actors().values().stream().noneMatch(actor -> actor.getX() == 6.5 && actor.getY() == 1.5),
                                "no accumulated frame exposes the opaque endpoint");
                        return scene.actors().values().stream().noneMatch(actor -> MOVER.equals(actor.getName()));
                    },
                    "standing observer loses the mover behind the closed gate");
            move(east, 7.5, 1.5);
            east.applied(observe(east, mover, scene -> eyeAt(scene, 7.5, 1.5),
                    "another confirmed move makes a view due while west still holds its prior observation"));
            int ahead = west.moveAfterFeedback(hidden, 1.5, 2.5);
            west.applied(observe(west, observer, scene -> eyeAt(scene, 1.5, 2.5),
                    "west's accepted move is confirmed by its subsequent observations"));
            System.out.println("PERSONAL_PUSH_READY_CREDIT_OK views_before_move_reply=" + ahead + " limit=2");

            west.expect(command("leave"), "LEFT");
            west.expect(command("enter"), "ENTERED");
            observer.enter(west.visit, west.release);
            require(observer.apply(hidden) == PersonalViewState.Outcome.IGNORED && observer.scene().isEmpty(),
                    "earlier release cannot resurrect a visible scene");
            west.applied(observe(west, observer, scene -> true, "replacement visit receives a new complete scene"));
            east.expect(command("leave"), "LEFT");
            east.expect(command("logout"), "SIGNED_OUT");
            legacy(client, port, eastId);
            west.expect(command("leave"), "LEFT");
        }
        System.out.println("PERSONAL_PUSH_OK peers=2 passive=move+closed-gate-filter credit=bounded receipt=exact rebuild=filtered legacy=poll");
    }

    /**
     * Confirm a real pickup and replay its original receipt while one unsolicited view is held unacknowledged.
     * @param west authenticated standing observer holding its view credit
     * @param observer current scene containing an exact ground handle
     * @return original confirmed pickup receipt
     * @throws Exception if an account reply or the delayed-sight assertion fails
     */
    private static InventoryResult receiptDuringStall(Peer west, PersonalViewState observer) throws Exception {
        String handle = observer.scene().orElseThrow().items().values().stream()
                .filter(item -> item.getX() == 1.5 && item.getY() == 2.5).findFirst().orElseThrow().getId();
        String id = UUID.randomUUID().toString();
        var action = Play.newBuilder().setAction("pickup").setActionId(id).setItem(handle).build();
        var original = west.request(command("play").setPlay(action));
        require(original.getPlay().hasReceipt(), "pickup has a separately correlated receipt");
        var receipt = original.getPlay().getReceipt();
        require("APPLIED".equals(receipt.getMessage()) && receipt.getRequest().equals(id)
                && !receipt.getItem().isBlank(), "receipt belongs to the exact approved order");
        require(west.request(command("play").setPlay(action)).getPlay().getReceipt().equals(receipt),
                "retry returns the original receipt before any later view");
        require(west.request(command("frame").setPlay(Play.newBuilder().setReceiptQuery(id)))
                .getPlay().getReceipt().equals(receipt), "negotiated delivery preserves exact receipt lookup");
        west.requireQuiet(Duration.ofMillis(300));
        return receipt;
    }

    /**
     * Reopen the second account through the original personal polling dialect.
     * @param client loopback-only HTTP session factory
     * @param port fixture listener port
     * @param hero selected character's exact roster identity
     * @throws Exception if the existing path does not return a correlated view
     */
    private static void legacy(HttpClient client, int port, String hero) throws Exception {
        try (var old = new Peer(client, port, AccountWire.personalGreeting(false))) {
            old.expect(command("login").setLogin(EAST).setPassword(PASSWORD), "SIGNED_IN");
            old.expect(command("select").setRoster(Roster.newBuilder().setSelected(hero)), "CHARACTER_SELECTED");
            old.expect(command("enter"), "ENTERED");
            old.requireQuiet(Duration.ofMillis(250));
            Account selected = old.request(command("frame").setPlay(Play.newBuilder().setBase(0)));
            require(selected.getRequest() > 0 && selected.getPlay().getBase() == 0
                    && selected.getPlay().getSequence() > 0, "legacy personal profile still polls on the ordered account stream");
            old.expect(command("leave"), "LEFT");
        }
    }

    /**
     * Apply each received view in order and leave the matching view awaiting acknowledgment.
     * @param peer authenticated subscriber
     * @param reducer ordinary desktop scene consumer for this exact scope
     * @param expected predicate over a confirmed scene
     * @param diagnosis failure label for the awaited observation
     * @return envelope producing the matched scene
     * @throws Exception if the deadline expires or reduction fails
     */
    private static Transport observe(Peer peer, PersonalViewState reducer, Predicate<Scene> expected, String diagnosis)
            throws Exception {
        long end = System.nanoTime() + WAIT.toNanos();
        for (;;) {
            Transport frame = peer.view(end - System.nanoTime());
            require(reducer.apply(frame) == PersonalViewState.Outcome.APPLIED, diagnosis + ": rejected view");
            if (expected.test(reducer.scene().orElseThrow())) {
                return frame;
            }
            peer.applied(frame);
            require(System.nanoTime() < end, diagnosis);
        }
    }

    /**
     * Submit a normal movement request using the existing account stream.
     * @param peer moving character
     * @param x target east coordinate
     * @param y target north coordinate
     * @throws Exception if the move intent is rejected
     */
    private static void move(Peer peer, double x, double y) throws Exception {
        peer.expect(command("play").setPlay(Play.newBuilder().setAction("move").setX(x).setY(y)), "ACCEPTED");
    }

    /**
     * Match an identified other character's confirmed cell centre.
     * @param scene confirmed authorized scene
     * @param name displayed character name
     * @param x expected east coordinate
     * @param y expected north coordinate
     * @return whether the authorized actor is visibly at that position
     */
    private static boolean at(Scene scene, String name, double x, double y) {
        return scene.actors().values().stream()
                .anyMatch(actor -> name.equals(actor.getName()) && actor.getX() == x && actor.getY() == y);
    }

    /**
     * Match the current character's own confirmed position.
     * @param scene confirmed authorized scene
     * @param x expected east coordinate
     * @param y expected north coordinate
     * @return whether the terrain origin confirms the requested eye position
     */
    private static boolean eyeAt(Scene scene, double x, double y) {
        return scene.terrain().eyeX() == x && scene.terrain().eyeY() == y;
    }

    /**
     * Create, authenticate and admit an independent synthetic account.
     * @param peer connection before sign-in
     * @param login test account name
     * @param hero public roster name
     * @return generated character identifier
     * @throws Exception if the ordinary account process fails
     */
    private static String admit(Peer peer, String login, String hero) throws Exception {
        peer.expect(command("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        peer.expect(command("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        String id = peer.expect(command("create").setRoster(Roster.newBuilder().setName(hero).setRace("human")),
                "CHARACTER_CREATED").getRoster().getHeroes(0).getId();
        peer.expect(command("select").setRoster(Roster.newBuilder().setSelected(id)), "CHARACTER_SELECTED");
        peer.expect(command("enter"), "ENTERED");
        return id;
    }

    /**
     * Start a generated account command with a discriminator.
     * @param operation user action or account query
     * @return builder that the peer later associates with a request number
     */
    private static Account.Builder command(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * Fail the standalone check with an expected property.
     * @param condition property that must hold
     * @param diagnosis precise failure context
     */
    private static void require(boolean condition, String diagnosis) {
        if (!condition) {
            throw new AssertionError(diagnosis);
        }
    }

    /**
     * Minimal ordered wire peer that records when each view arrives without acknowledging it automatically.
     * Socket callbacks own fragmented bytes and publish complete events to a bounded inbox. The calling
     * probe owns the current visit, request counter and queue of views arriving before a correlated reply.
     */
    private static final class Peer implements WebSocket.Listener, AutoCloseable {
        /** One WebSocket payload under construction on the callback thread. */
        private final ByteArrayOutputStream fragments = new ByteArrayOutputStream();
        /** Incoming view envelopes, account replies and terminal errors in listener order. */
        private final ArrayBlockingQueue<Object> inbox = new ArrayBlockingQueue<>(32);
        /** Complete view envelopes received while waiting for an ordinary request. */
        private final ArrayDeque<Transport> pendingViews = new ArrayDeque<>();
        /** Local account connection. */
        private final WebSocket socket;
        /** Next account request correlation number. */
        private long request;
        /** Active visit from the latest matching response, zero outside play. */
        private long visit;
        /** Active release from the latest matching response, zero outside play. */
        private long release;

        /**
         * Connect to the test process and require the expected negotiated dialect.
         * @param client configured local request factory
         * @param port loopback port of the packaged test server
         * @param greeting requested account capability declaration
         * @throws Exception if the connection or required compatibility check fails
         */
        private Peer(HttpClient client, int port, Greeting greeting) throws Exception {
            socket = client.newWebSocketBuilder().connectTimeout(WAIT)
                    .buildAsync(URI.create("ws://127.0.0.1:" + port + AccountWire.PATH), this)
                    .get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
            try {
                send(Transport.newBuilder().setHello(greeting));
                Transport response = next(WAIT.toNanos());
                require(response.hasReady() && AccountWire.personal(response.getReady())
                                && AccountWire.pushed(response.getReady()) == AccountWire.pushed(greeting),
                        "server echoes only the requested personal view dialect");
            } catch (Exception | AssertionError failure) {
                socket.abort();
                throw failure;
            }
        }

        /**
         * Send a feedback frame allowing the next view only after the actual reducer applied this one.
         * @param envelope consumed view in the current visit
         * @throws Exception if feedback cannot be written
         */
        private void applied(Transport envelope) throws Exception {
            requireScope(envelope);
            send(signal().setApplied(envelope.getUpdate().getPlay().getSequence()));
        }

        /**
         * Make an already due view eligible before submitting the next movement on this socket.
         * Count unsolicited views actually read ahead of the correlated move reply. Those views
         * remain queued for the normal scene reducer and are confirmed only after application.
         * @param held last observation applied locally with its confirmation withheld
         * @param x target east coordinate
         * @param y target north coordinate
         * @return the observed number of views ahead of the move reply
         * @throws Exception if a write, reply or ordering check fails
         */
        private int moveAfterFeedback(Transport held, double x, double y) throws Exception {
            require(pendingViews.isEmpty(), "start the ready-credit exchange without previously buffered views");
            applied(held);
            move(this, x, y);
            int ahead = pendingViews.size();
            require(ahead <= 2, "at most two views may precede the accepted movement reply, got " + ahead);
            return ahead;
        }

        /**
         * Start a transport message with the current visit and release.
         * @return envelope builder with the exact current authority
         */
        private Transport.Builder signal() {
            return Transport.newBuilder().setVisit(visit).setRelease(release);
        }

        /**
         * Send one whole generated transport message and await the local write.
         * @param envelope generated payload
         * @throws Exception if the send times out or fails
         */
        private void send(Transport.Builder envelope) throws Exception {
            socket.sendBinary(ByteBuffer.wrap(envelope.build().toByteArray()), true)
                    .get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        }

        /**
         * Read a view on the current negotiated stream without taking part in ordinary request matching.
         * @param remaining wait budget in nanoseconds
         * @return next view, left outstanding until acknowledged by the caller
         * @throws Exception if the socket ends or a required view does not arrive
         */
        private Transport view(long remaining) throws Exception {
            Transport envelope = pendingViews.isEmpty() ? next(remaining) : pendingViews.removeFirst();
            requireScope(envelope);
            return envelope;
        }

        /**
         * Check exact scope and distinct message identity before accepting a delivered personal view.
         * @param envelope complete incoming message
         */
        private void requireScope(Transport envelope) {
            require(envelope.hasUpdate() && envelope.getVisit() == visit && envelope.getRelease() == release
                    && envelope.getUpdate().getRequest() == 0 && envelope.getUpdate().getVersion() == AccountWire.VERSION
                    && ViewWire.OPERATION.equals(envelope.getUpdate().getOperation()) && envelope.getUpdate().hasPlay()
                    && envelope.getUpdate().getPlay().getSequence() > 0, "delivered view keeps its exact unsolicited scope");
        }

        /**
         * Correlate a reply while retaining any unsolicited view envelopes that precede it.
         * @param command ordinary account command
         * @return matched response body
         * @throws Exception if the expected reply fails to arrive or a received message violates the expected order
         */
        private Account request(Account.Builder command) throws Exception {
            long id = ++request;
            send(signal().setRequest(command.setVersion(AccountWire.VERSION).setRequest(id)));
            long end = System.nanoTime() + WAIT.toNanos();
            for (;;) {
                Transport frame = next(end - System.nanoTime());
                if (frame.hasUpdate()) {
                    requireScope(frame);
                    require(pendingViews.size() < 4, "bounded account view queue at ordinary reply");
                    pendingViews.addLast(frame);
                    continue;
                }
                require(frame.hasResponse() && frame.getResponse().getRequest() == id,
                        "matching ordinary account reply for " + command.getOperation());
                if (frame.getVisit() != visit || frame.getRelease() != release) {
                    pendingViews.clear();
                }
                visit = frame.getVisit();
                release = frame.getRelease();
                return frame.getResponse();
            }
        }

        /**
         * Receive a correlated ordinary reply and check its public result.
         * @param command generated account command
         * @param status expected exact public outcome
         * @return matched reply
         * @throws Exception if transport or the expected response fails
         */
        private Account expect(Account.Builder command, String status) throws Exception {
            Account response = request(command);
            require(status.equals(response.getMessage()), command.getOperation() + " returned " + response.getMessage());
            return response;
        }

        /**
         * Confirm that no later view arrived around a normal reply or during a quiet observation period.
         * @param duration additional wait after collecting known replies
         * @throws InterruptedException if waiting is interrupted
         */
        private void requireQuiet(Duration duration) throws InterruptedException {
            require(pendingViews.isEmpty(), "no additional view precedes the independently correlated reply");
            require(inbox.poll(duration.toNanos(), TimeUnit.NANOSECONDS) == null, "view stream honors its outstanding credit or legacy poll");
        }

        /**
         * Receive the next listener event within a bounded local wait.
         * @param remaining wait budget in nanoseconds
         * @return complete generated transport envelope
         * @throws IOException if the fixture reports closure, failure or a timeout
         * @throws InterruptedException if waiting is interrupted
         */
        private Transport next(long remaining) throws IOException, InterruptedException {
            Object event = remaining <= 0 ? null : inbox.poll(remaining, TimeUnit.NANOSECONDS);
            if (event instanceof Transport envelope) {
                return envelope;
            }
            throw new IOException("Packaged account socket timed out or closed", event instanceof Throwable error ? error : null);
        }

        /** {@inheritDoc} */
        @Override
        public void onOpen(WebSocket opened) {
            opened.request(1);
        }

        /** {@inheritDoc} */
        @Override
        public CompletionStage<?> onBinary(WebSocket opened, ByteBuffer bytes, boolean last) {
            try {
                if (fragments.size() + bytes.remaining() > AccountWire.MAX_FRAME_BYTES) {
                    throw new IOException("Oversized packaged account envelope");
                }
                byte[] part = new byte[bytes.remaining()];
                bytes.get(part);
                fragments.writeBytes(part);
                if (last) {
                    if (!inbox.offer(Transport.parseFrom(fragments.toByteArray()))) {
                        throw new IOException("Packaged account inbox is full");
                    }
                    fragments.reset();
                }
                opened.request(1);
            } catch (IOException error) {
                inbox.clear();
                inbox.offer(error);
                opened.abort();
            }
            return null;
        }

        /** {@inheritDoc} */
        @Override
        public CompletionStage<?> onClose(WebSocket opened, int status, String reason) {
            inbox.offer(new IOException("Account connection closed with status " + status));
            return null;
        }

        /** {@inheritDoc} */
        @Override
        public void onError(WebSocket opened, Throwable error) {
            inbox.offer(error);
        }

        /** Release the fixture transport even if an observation fails. */
        @Override
        public void close() {
            socket.abort();
        }
    }
}
