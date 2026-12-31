package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.AccountWire;
import de.jadventure.facade.game.client.protocol.Greeting;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.ViewWire;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/**
 * Exchange bounded generated account messages with the local V2 WebSocket.
 *
 * <p>Construct the narrow profile with {@link #AccountLink(int)} or request the complete
 * personal projection with {@link #personal(int)}. The opening handshake selects the
 * profile for the lifetime of the connection. A compatible response carries the
 * request correlation and the current visit and release generations.
 * Use {@link #request(Account.Builder)} for a blocking command, or
 * {@link #requestEnvelope(Account.Builder)} if the caller also needs its envelope.
 * {@link #submit(Account.Builder)} sends without consuming the reply, allowing a caller
 * to retain a durable order ID for a later receipt lookup. {@link #view()} reads the
 * latest scoped observation independently of request replies. Keep one owner of
 * the reply queue so replies are applied to the commands that produced them.
 * The desktop negotiates {@link #desktop(int) push} and confirms an observation
 * only after applying it on the render thread. Its one-slot observation mailbox
 * keeps deltas independent from correlated account replies. Use
 * try-with-resources to close the socket. Permission to act is determined by the
 * server replies, including when a previously issued visit or release is withdrawn.</p>
 */
public final class AccountLink implements WebSocket.Listener, AutoCloseable {
    /** Maximum time for each socket write. */
    private static final long WRITE_TIMEOUT = TimeUnit.SECONDS.toNanos(5);
    /** Maximum time for the matching ready or command response after writing. */
    private static final long REPLY_TIMEOUT = TimeUnit.SECONDS.toNanos(6);
    /** Maximum asynchronous wait for the local socket to open. */
    private static final long OPEN_TIMEOUT = TimeUnit.SECONDS.toNanos(5);
    /** Monotonic correlation and single caller request sequencing. */
    private long sequence;
    /** Current transport authority as published in server message order. */
    private volatile Authority authority = new Authority(0, 0);
    /** Highest admission seen by the socket listener, including revoked admissions. */
    private long latestVisit;
    /** Whether the network owner has ended the socket and its view authority. */
    private volatile boolean closed;
    /** Magier role from a matched authenticated roster or wizard response. */
    private volatile boolean wizard;
    /** Latest authorized update. */
    private volatile Transport view;
    /** One unapplied personal delta, independent of the command response queue. */
    private final PersonalViewMailbox personalUpdates = new PersonalViewMailbox();
    /** Received transport messages and close markers. */
    private final ArrayBlockingQueue<Object> messages = new ArrayBlockingQueue<>(64);
    /** Fragment accumulator owned by WebSocket callbacks. */
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    /** Whether the transport negotiated the complete personal scene dialect. */
    private final boolean personal;
    /** Whether both peers offered delivery of unsolicited personal views. */
    private volatile boolean pushed;
    /** Established socket for the bound loopback endpoint. */
    private final WebSocket socket;

    /**
     * Open the scoped local account endpoint and negotiate before sending account fields.
     * @param port loopback port of the explicit V2 account profile
     * @throws IOException if handshake or connection fails
     * @throws InterruptedException if waiting for the local server was interrupted
     */
    public AccountLink(int port) throws IOException, InterruptedException {
        this(port, AccountWire.greeting(false));
    }

    /**
     * Negotiate an account connection that requires personal view capability support.
     * @param port loopback port of the explicit V2 account profile
     * @return negotiated connection with no admitted visit yet
     * @throws IOException if the server rejects or downgrades the handshake
     * @throws InterruptedException if waiting for the local server was interrupted
     */
    public static AccountLink personal(int port) throws IOException, InterruptedException {
        return new AccountLink(port, AccountWire.personalGreeting(false));
    }

    /**
     * Open the native account connection with push when the server also offers it.
     * @param port loopback port of the explicit V2 account profile
     * @return negotiated personal connection, with polling available to older servers
     * @throws IOException if the server rejects the personal profile or cannot be reached
     * @throws InterruptedException if waiting for the local server was interrupted
     */
    static AccountLink desktop(int port) throws IOException, InterruptedException {
        return new AccountLink(port, AccountWire.pushedGreeting(false));
    }

    /**
     * Negotiate the desktop profile within the current recovery budget.
     * @param port loopback port of the previously selected endpoint
     * @param budget maximum time for socket opening and READY in nanoseconds
     * @return negotiated connection with no admitted visit yet
     * @throws IOException if the handshake fails or the budget is spent
     * @throws InterruptedException if waiting for the local server was interrupted
     */
    static AccountLink desktop(int port, long budget) throws IOException, InterruptedException {
        return new AccountLink(port, AccountWire.pushedGreeting(false), budget);
    }

    /**
     * Negotiate the same native protocol over the selected private TLS endpoint.
     * @param endpoint endpoint with its independently trusted certificate
     * @param budget maximum connection and READY time, or zero for the normal initial budget
     * @return negotiated protected account connection
     * @throws IOException if TLS or the account handshake fails
     * @throws InterruptedException if waiting for the local server was interrupted
     */
    static AccountLink desktop(TlsAccountEndpoint endpoint, long budget) throws IOException, InterruptedException {
        return new AccountLink(endpoint.port(), endpoint, AccountWire.pushedGreeting(false),
                budget == 0 ? OPEN_TIMEOUT + WRITE_TIMEOUT + REPLY_TIMEOUT : budget);
    }

    /**
     * Connect with a supplied greeting for compatibility checks.
     * @param port local account port
     * @param greeting first generated message
     * @throws IOException if the local peer rejects the connection
     * @throws InterruptedException if waiting was interrupted
     */
    AccountLink(int port, Greeting greeting) throws IOException, InterruptedException {
        this(port, greeting, OPEN_TIMEOUT + WRITE_TIMEOUT + REPLY_TIMEOUT);
    }

    /**
     * Connect an explicit WSS profile using the supplied normal generated account mode.
     * @param endpoint selected local address and leaf certificate
     * @param greeting first negotiated message
     * @throws IOException if the account service or TLS peer cannot be confirmed
     * @throws InterruptedException if waiting was interrupted
     */
    AccountLink(TlsAccountEndpoint endpoint, Greeting greeting) throws IOException, InterruptedException {
        this(endpoint.port(), endpoint, greeting, OPEN_TIMEOUT + WRITE_TIMEOUT + REPLY_TIMEOUT);
    }

    /**
     * Connect and consume READY before the overall negotiation budget is spent.
     * @param port local account port
     * @param greeting first generated message
     * @param budget total negotiation time in nanoseconds
     * @throws IOException if the local peer rejects the connection or the budget expires
     * @throws InterruptedException if waiting was interrupted
     */
    private AccountLink(int port, Greeting greeting, long budget) throws IOException, InterruptedException {
        this(port, null, greeting, budget);
    }

    /**
     * Open the exact selected transport and negotiate READY within the same connection budget.
     * @param port local port
     * @param endpoint selected TLS profile, or null for the existing IPv4 loopback service
     * @param greeting first generated account message
     * @param budget maximum negotiation time
     * @throws IOException if the configured peer cannot confirm the handshake
     * @throws InterruptedException if waiting was interrupted
     */
    private AccountLink(int port, TlsAccountEndpoint endpoint, Greeting greeting, long budget) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + budget;
        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException("Invalid local port");
        }
        var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY);
        URI address = URI.create("ws://127.0.0.1:" + port + AccountWire.PATH);
        if (endpoint != null) {
            endpoint.configure(client);
            address = endpoint.address();
        }
        var opening = client.build().newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .buildAsync(address, this);
        try {
            socket = opening.get(Math.min(OPEN_TIMEOUT, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException cancelled) {
            opening.thenAccept(WebSocket::abort);
            throw cancelled;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException unavailable) {
            opening.thenAccept(WebSocket::abort);
            throw new IOException("Local account connection failed", unavailable);
        }
        personal = AccountWire.personal(greeting);
        try {
            send(Transport.newBuilder().setHello(greeting).build(), deadline - System.nanoTime());
            Transport hello = receive(Math.min(REPLY_TIMEOUT, deadline - System.nanoTime()));
            if (!hello.hasReady() || !compatible(greeting, hello.getReady())) {
                throw new IOException("Incompatible local account protocol");
            }
            pushed = AccountWire.pushed(greeting) && AccountWire.pushed(hello.getReady());
        } catch (IOException | InterruptedException failure) {
            close();
            throw failure;
        }
    }

    /**
     * Check the selected response matches exactly the profile that the caller required.
     * @param requested client-supplied greeting
     * @param confirmed server-ready greeting
     * @return whether the server confirmed the requested profile without a downgrade
     */
    static boolean compatible(Greeting requested, Greeting confirmed) {
        return AccountWire.matches(requested) && AccountWire.matches(confirmed)
                && confirmed.getRequiredFeatures() == requested.getRequiredFeatures();
    }

    /**
     * Submit one generated command using the authorized response's visit and release.
     * @param command generated account request
     * @return matched response
     * @throws IOException if communication fails
     * @throws InterruptedException if waiting for the next message was interrupted
     */
    public Account request(Account.Builder command) throws IOException, InterruptedException {
        return requestEnvelope(command).getResponse();
    }

    /**
     * Submit and match one account request inside a single remaining recovery budget.
     * @param command the generated resume request
     * @param budget maximum time for writing and receiving its reply in nanoseconds
     * @return its matched generated response
     * @throws IOException if communication fails or the reply exceeds that budget
     * @throws InterruptedException if the exchange is interrupted
     */
    Account requestWithin(Account.Builder command, long budget) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + budget;
        Authority sent = authority;
        long id = submit(command, sent, deadline - System.nanoTime());
        long now = System.nanoTime();
        return awaitResponse(id, sent, now + Math.min(REPLY_TIMEOUT, deadline - now)).getResponse();
    }

    /**
     * Return the exact matched generated response with its wire visit and release.
     * @param command generated account request
     * @return matched response envelope
     * @throws IOException if communication fails
     * @throws InterruptedException if the reply wait was interrupted
     */
    public Transport requestEnvelope(Account.Builder command) throws IOException, InterruptedException {
        return requestEnvelope(command, authority);
    }

    /**
     * Send a command already bound to the exact visit and release that displayed its controls.
     * @param command generated account request
     * @param visit current visit expected by the local controller
     * @param release current release expected by the local controller
     * @return the correlated response envelope
     * @throws IOException if the authority changed or communication fails
     * @throws InterruptedException if waiting for the reply was interrupted
     */
    Transport requestEnvelope(Account.Builder command, long visit, long release) throws IOException, InterruptedException {
        Authority sent = authority;
        if (sent.visit() != visit || sent.release() != release) {
            throw new IOException("Account view was replaced");
        }
        return requestEnvelope(command, sent);
    }

    /**
     * Send and match the account request under one captured transport authority.
     * @param command generated account request
     * @param sent exact authority used to encode the request and match a withdrawal
     * @return the correlated response envelope
     * @throws IOException if communication fails
     * @throws InterruptedException if waiting for the reply was interrupted
     */
    private Transport requestEnvelope(Account.Builder command, Authority sent) throws IOException, InterruptedException {
        long id = submit(command, sent);
        return awaitResponse(id, sent, System.nanoTime() + REPLY_TIMEOUT);
    }

    /**
     * Match one reply or a withdrawal within the current exchange deadline.
     * @param id outstanding request correlation number
     * @param sent exact authority captured for that request
     * @param deadline monotonic end of the current exchange
     * @return matching response envelope
     * @throws IOException if authority is withdrawn or the reply is unavailable
     * @throws InterruptedException if waiting for the reply is interrupted
     */
    private Transport awaitResponse(long id, Authority sent, long deadline) throws IOException, InterruptedException {
        for (;;) {
            Transport frame = receive(deadline - System.nanoTime());
            if (frame.hasWithdraw() && sent.visit() > 0 && sent.matches(frame)) {
                throw new IOException("Account view was withdrawn");
            }
            if (frame.hasResponse() && frame.getResponse().getRequest() == id) {
                wizard = wizardRole(wizard, frame.getResponse());
                return frame;
            }
        }
    }

    /**
     * Apply the role asserted by a matching authenticated response, preserving it on generic operation failures.
     * @param previous role from the most recent authoritative account response
     * @param reply matched response of the current account exchange
     * @return whether the account still has a confirmed role
     */
    static boolean wizardRole(boolean previous, Account reply) {
        String status = reply.getMessage();
        if ("SIGNED_OUT".equals(status) || "ACCOUNT_REQUIRED".equals(status)) {
            return false;
        }
        if (reply.hasRoster() || WizardDesktopState.OPERATION.equals(reply.getOperation())
                && (reply.hasWizardGroundView() || "WIZARD_UNAVAILABLE".equals(status))) {
            return reply.getWizard();
        }
        return previous;
    }

    /**
     * Send a command without consuming its reply so callers can retain its durable order ID independently.
     * @param command generated account request
     * @return request correlation number
     * @throws IOException if the request cannot be sent
     * @throws InterruptedException if sending was interrupted
     */
    public long submit(Account.Builder command) throws IOException, InterruptedException {
        return submit(command, authority);
    }

    /**
     * Send with the same authority that will match any withdrawal while the reply is outstanding.
     * @param command generated account request
     * @param current authority observed when preparing this request
     * @return request correlation number
     * @throws IOException if sending fails
     * @throws InterruptedException if waiting for the write is interrupted
     */
    private long submit(Account.Builder command, Authority current) throws IOException, InterruptedException {
        return submit(command, current, WRITE_TIMEOUT);
    }

    /**
     * Send with the same authority and an explicit budget for the socket write.
     * @param command generated account request
     * @param current authority observed when preparing this request
     * @param remaining maximum write time in nanoseconds
     * @return request correlation number
     * @throws IOException if sending fails or the budget is spent
     * @throws InterruptedException if waiting for the write is interrupted
     */
    private long submit(Account.Builder command, Authority current, long remaining) throws IOException, InterruptedException {
        long id = ++sequence;
        send(Transport.newBuilder().setVisit(current.visit()).setRelease(current.release())
                .setRequest(command.setRequest(id).setVersion(AccountWire.VERSION)).build(), remaining);
        return id;
    }

    /** {@return positive authorized visit or zero outside the world} */
    public long visit() {
        return authority.visit();
    }

    /** {@return positive authorized release or zero outside the world} */
    public long release() {
        return authority.release();
    }

    /** {@return whether the network owner still has an open connection} */
    public boolean available() {
        return !closed;
    }

    /** {@return whether the matched account state grants the Magier role on this open connection} */
    boolean wizard() {
        return !closed && wizard;
    }

    /** {@return whether the connection requires the personal view capability pair} */
    public boolean personal() {
        return personal;
    }

    /** {@return whether the server will send personal views without account polls} */
    boolean pushed() {
        return pushed;
    }

    /**
     * Remove the waiting observation on the graphical owner for the exact view it owns.
     * @param visit current visit of the graphical owner
     * @param release current release of the graphical owner
     * @return next observation for that still-current authority, or null
     */
    Transport takePersonalView(long visit, long release) {
        Transport next = personalUpdates.take(visit, release);
        return next != null && authority.matches(next) ? next : null;
    }

    /**
     * Report application or loss of one issued observation on the sole network worker.
     * Feedback has an exact visit and release but consumes no account request number.
     * @param visit visit of the graphical owner that consumed the observation
     * @param release release of that observation
     * @param observation positive sequence received from the server
     * @param rebuild whether the scene needs a full filtered baseline
     * @throws IOException if feedback could not be written
     * @throws InterruptedException if writing was interrupted
     */
    void personalFeedback(long visit, long release, long observation, boolean rebuild)
            throws IOException, InterruptedException {
        if (!pushed || observation <= 0 || !authority.equals(new Authority(visit, release))) {
            return;
        }
        var feedback = Transport.newBuilder().setVisit(visit).setRelease(release);
        send((rebuild ? feedback.setRebuild(observation) : feedback.setApplied(observation)).build());
    }

    /**
     * Read the last asynchronous update outside the negotiated personal-view mailbox.
     * Use {@link #takePersonalView(long, long)} for pushed observations that need acknowledgment.
     * @return the latest still-authorized update, such as a run-return notification, or null
     */
    public Transport view() {
        Transport current = view;
        return current != null && authority.matches(current) ? current : null;
    }

    /**
     * Send one bounded request.
     * @param message generated envelope
     * @throws IOException if the socket fails to write
     * @throws InterruptedException if the send was interrupted
     */
    private void send(Transport message) throws IOException, InterruptedException {
        send(message, WRITE_TIMEOUT);
    }

    /**
     * Write one generated message while the current exchange still permits a send.
     * @param message generated envelope
     * @param remaining maximum write time in nanoseconds
     * @throws IOException if writing fails or the budget is spent
     * @throws InterruptedException if waiting for the write is interrupted
     */
    private void send(Transport message, long remaining) throws IOException, InterruptedException {
        if (remaining <= 0) {
            throw new IOException("Local account write deadline passed");
        }
        try {
            socket.sendBinary(ByteBuffer.wrap(message.toByteArray()), true)
                    .get(Math.min(WRITE_TIMEOUT, remaining), TimeUnit.NANOSECONDS);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
            throw new IOException("Local account write failed", failure);
        }
    }

    /**
     * Wait for one bounded reply or connection failure.
     * @param remaining remaining response time in nanoseconds
     * @return received message
     * @throws IOException if the connection did not provide a valid reply in time
     * @throws InterruptedException if the wait was interrupted
     */
    private Transport receive(long remaining) throws IOException, InterruptedException {
        Object message = remaining <= 0 ? null : messages.poll(remaining, TimeUnit.NANOSECONDS);
        if (message instanceof Transport frame) {
            return frame;
        }
        throw new IOException("Local account reply unavailable");
    }

    /** {@inheritDoc} */
    @Override
    public void onOpen(WebSocket opened) {
        opened.request(1);
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<?> onBinary(WebSocket opened, ByteBuffer bytes, boolean last) {
        if (buffer.size() + bytes.remaining() > AccountWire.MAX_FRAME_BYTES) {
            fail(opened);
            return null;
        }
        byte[] part = new byte[bytes.remaining()];
        bytes.get(part);
        buffer.writeBytes(part);
        if (last) {
            try {
                Transport frame = Transport.parseFrom(buffer.toByteArray());
                if (frame.hasUpdate()) {
                    if (!receiveUpdate(frame)) {
                        fail(opened);
                        return null;
                    }
                } else {
                    if (frame.hasResponse()) {
                        publishAuthority(new Authority(frame.getVisit(), frame.getRelease()));
                    } else if (frame.hasWithdraw() && frame.getWithdraw() == 0 && authority.matches(frame)) {
                        publishAuthority(new Authority(0, 0));
                    }
                    if (!messages.offer(frame)) {
                        fail(opened);
                        return null;
                    }
                }
            } catch (com.google.protobuf.InvalidProtocolBufferException badFrame) {
                fail(opened);
                return null;
            }
            buffer.reset();
        }
        opened.request(1);
        return null;
    }

    /**
     * Route an unsolicited message without changing authority for ordinary observations.
     * A private run return is the established asynchronous admission handoff.
     * @param frame parsed server update
     * @return whether the update fit its bounded mailbox or was irrelevant to this visit
     */
    private boolean receiveUpdate(Transport frame) {
        Account update = frame.getUpdate();
        if (frame.getVisit() > latestVisit && frame.getVisit() == frame.getRelease()
                && "run-return".equals(update.getOperation()) && "RUN_ENDED".equals(update.getMessage())) {
            publishAuthority(new Authority(frame.getVisit(), frame.getRelease()));
        }
        if (!authority.matches(frame) || frame.getVisit() == 0) {
            return true;
        }
        if (pushed && ViewWire.OPERATION.equals(update.getOperation())) {
            return update.getRequest() == 0 && update.getVersion() == AccountWire.VERSION
                    && update.hasPlay() && update.getPlay().getSequence() > 0 && personalUpdates.offer(frame);
        }
        view = frame;
        return true;
    }

    /**
     * Install a new authority and discard any observation from a previous scope.
     * @param next exact wire visit and release received on the connection
     */
    private void publishAuthority(Authority next) {
        if (!authority.equals(next)) {
            personalUpdates.clear();
            view = null;
            latestVisit = Math.max(latestVisit, next.visit());
            authority = next;
        }
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<?> onText(WebSocket opened, CharSequence bytes, boolean last) {
        fail(opened);
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<?> onClose(WebSocket opened, int status, String reason) {
        fail(opened);
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public void onError(WebSocket opened, Throwable failure) {
        fail(opened);
    }

    /**
     * Remove any queued authorization on connection loss and wake a waiting caller.
     * @param opened failed socket
     */
    private void fail(WebSocket opened) {
        closed = true;
        authority = new Authority(0, 0);
        view = null;
        personalUpdates.clear();
        messages.clear();
        messages.offer(Boolean.FALSE);
        opened.abort();
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        closed = true;
        authority = new Authority(0, 0);
        view = null;
        personalUpdates.clear();
        socket.abort();
    }
    /**
     * Exact transport address and release carried together as one published value.
     * @param visit current visit number, or zero when withdrawn
     * @param release current release number, or zero when withdrawn
     */
    private record Authority(long visit, long release) {
        /**
         * Match an envelope to the same authority without consulting independently updated fields.
         * @param frame incoming server envelope
         * @return whether the exact visit and release match
         */
        private boolean matches(Transport frame) {
            return visit == frame.getVisit() && release == frame.getRelease();
        }
    }

}
