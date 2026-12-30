package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.AccountWire;
import de.jadventure.facade.game.client.protocol.Greeting;
import de.jadventure.facade.game.client.protocol.Transport;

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
 * the reply queue so replies are applied to the commands that produced them. Use
 * try-with-resources to close the socket. Permission to act is determined by the
 * server replies, including when a previously issued visit or release is withdrawn.</p>
 */
public final class AccountLink implements WebSocket.Listener, AutoCloseable {
    /** Monotonic correlation and single caller request sequencing. */
    private long sequence;
    /** Current transport authority as published in server message order. */
    private volatile Authority authority = new Authority(0, 0);
    /** Whether the network owner has ended the socket and its view authority. */
    private volatile boolean closed;
    /** Magier role from a matched authenticated roster or wizard response. */
    private volatile boolean wizard;
    /** Latest authorized update. */
    private volatile Transport view;
    /** Received transport messages and close markers. */
    private final ArrayBlockingQueue<Object> messages = new ArrayBlockingQueue<>(64);
    /** Fragment accumulator owned by WebSocket callbacks. */
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    /** Whether the transport negotiated the complete personal scene dialect. */
    private final boolean personal;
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
     * Connect with a supplied greeting for compatibility checks.
     * @param port local account port
     * @param greeting first generated message
     * @throws IOException if the local peer rejects the connection
     * @throws InterruptedException if waiting was interrupted
     */
    AccountLink(int port, Greeting greeting) throws IOException, InterruptedException {
        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException("Invalid local port");
        }
        try {
            socket = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build().newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(4)).buildAsync(
                            URI.create("ws://127.0.0.1:" + port + AccountWire.PATH), this).get(5, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException unavailable) {
            throw new IOException("Local account connection failed", unavailable);
        }
        personal = AccountWire.personal(greeting);
        try {
            send(Transport.newBuilder().setHello(greeting).build());
            Transport hello = receive(TimeUnit.SECONDS.toNanos(6));
            if (!hello.hasReady() || !compatible(greeting, hello.getReady())) {
                throw new IOException("Incompatible local account protocol");
            }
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
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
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
        long id = ++sequence;
        send(Transport.newBuilder().setVisit(current.visit()).setRelease(current.release())
                .setRequest(command.setRequest(id).setVersion(AccountWire.VERSION)).build());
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

    /** {@return most recently observed update for the current authorized visit, or null} */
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
        try {
            socket.sendBinary(ByteBuffer.wrap(message.toByteArray()), true).get(5, TimeUnit.SECONDS);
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
                    if (frame.getVisit() > 0 && frame.getVisit() == frame.getRelease()
                            && "run-return".equals(frame.getUpdate().getOperation()) && "RUN_ENDED".equals(frame.getUpdate().getMessage())) {
                        authority = new Authority(frame.getVisit(), frame.getRelease());
                    }
                    view = frame;
                } else {
                    if (frame.hasResponse()) {
                        authority = new Authority(frame.getVisit(), frame.getRelease());
                    } else if (frame.hasWithdraw() && frame.getWithdraw() == 0 && authority.matches(frame)) {
                        authority = new Authority(0, 0);
                        view = null;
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
