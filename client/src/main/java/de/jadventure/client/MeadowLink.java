package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.MeadowProtocol;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.Account;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Queue received frames and send commands for one loopback meadow WebSocket.
 *
 * <p>The JDK callbacks assemble binary frames and enqueue decoded envelopes or
 * terminal signals. The desktop consumes them with {@link #poll()} on its own
 * thread. Enter only after the scoped greeting has been accepted. Movement and
 * possession messages request a server change and do not update the scene directly.
 * See {@link MeadowSession} for the owner that drives these stages.</p>
 */
final class MeadowLink implements WebSocket.Listener {
    /** Bound on one projected scene message, independent of WebSocket fragmentation. */
    private static final int MAX_FRAME_BYTES = 64 * 1024;
    /** Local profile selected before opening the window. */
    private final String profile;
    /** Inbound events forwarded from the network callbacks to the render thread. */
    private final ConcurrentLinkedQueue<Object> events = new ConcurrentLinkedQueue<>();
    /** Accumulator for split binary WebSocket messages, used by network callbacks. */
    private final ByteArrayOutputStream fragments = new ByteArrayOutputStream();
    /** Asynchronous sends that have not completed. */
    private final AtomicInteger pending = new AtomicInteger();
    /** Next client request sequence, used by the desktop owner. */
    private long sequence;
    /** Established socket, reported by the network callback. */
    private volatile WebSocket socket;
    /** Completion of the latest outgoing message, used by the desktop owner only. */
    private CompletionStage<?> sent;

    /**
     * Connect directly to the chosen local development port.
     * @param profile Robin or Mira
     * @param port loopback TCP port
     */
    MeadowLink(String profile, int port) {
        this.profile = profile;
        HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(4))
                .buildAsync(URI.create("ws://127.0.0.1:" + port + MeadowProtocol.PATH), this)
                .exceptionally(failure -> {
                    events.add(new End("CONNECTION_FAILED"));
                    return null;
                });
    }

    /** {@inheritDoc} */
    @Override
    public void onOpen(WebSocket opened) {
        socket = opened;
        events.add(Opened.INSTANCE);
        opened.request(1);
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<?> onBinary(WebSocket opened, ByteBuffer data, boolean last) {
        if (fragments.size() + data.remaining() > MAX_FRAME_BYTES) {
            fail(opened, "FRAME_TOO_LARGE");
            return null;
        }
        byte[] part = new byte[data.remaining()];
        data.get(part);
        fragments.writeBytes(part);
        if (last) {
            try {
                events.add(Transport.parseFrom(fragments.toByteArray()));
            } catch (com.google.protobuf.InvalidProtocolBufferException invalid) {
                fail(opened, "PROTOCOL_ERROR");
                return null;
            }
            fragments.reset();
        } else {
            opened.request(1);
        }
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<?> onText(WebSocket opened, CharSequence data, boolean last) {
        fail(opened, "PROTOCOL_ERROR");
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<?> onClose(WebSocket opened, int status, String reason) {
        events.add(new End("CONNECTION_CLOSED"));
        return null;
    }

    /** {@inheritDoc} */
    @Override
    public void onError(WebSocket opened, Throwable error) {
        events.add(new End("CONNECTION_FAILED"));
    }

    /**
     * End an invalid connection without passing its raw payload into the desktop UI.
     * @param opened current socket
     * @param status local diagnosis
     */
    private void fail(WebSocket opened, String status) {
        events.add(new End(status));
        opened.abort();
    }

    /**
     * Read the next network event once from the render thread.
     * @return the next event or null
     */
    Object poll() {
        Object event = events.poll();
        if (event instanceof Transport) {
            socket.request(1);
        }
        return event;
    }

    /** Begin the demo dialect after the open event has reached the render thread. */
    void greet() {
        send(Transport.newBuilder().setHello(MeadowProtocol.greeting()));
    }

    /** Request the configured profile after the server's affirmative greeting. */
    void enter() {
        send(Transport.newBuilder().setRequest(command("enter")
                .setRoster(Roster.newBuilder().setSelected(profile))));
    }

    /**
     * Submit a ground position from the renderer.
     * @param point pointer's intended destination
     */
    void move(CameraRig.Point point) {
        play(Play.newBuilder().setAction("move").setX(point.x()).setY(point.y()));
    }

    /**
     * Submit an ownership intent using the authoritative piece identity.
     * @param action pickup or equip
     * @param item piece ID released by the server
     */
    void possess(String action, String item) {
        play(Play.newBuilder().setAction(action).setItem(item).setActionId(UUID.randomUUID().toString()));
    }

    /**
     * Address the current visit.
     * @param play one intent
     */
    private void play(Play.Builder play) {
        send(Transport.newBuilder().setVisit(1).setRelease(1).setRequest(command("play").setPlay(play)));
    }

    /** Leave the current visit and wait for confirmation before quitting. */
    void leave() {
        send(Transport.newBuilder().setVisit(1).setRelease(1).setRequest(command("leave")));
    }

    /** Close the socket on window destruction, if still connected. */
    void close() {
        if (socket != null) {
            socket.abort();
        }
    }

    /**
     * Make a versioned request with a fresh sequence.
     * @param operation command name
     * @return account payload builder
     */
    private Account.Builder command(String operation) {
        return Account.newBuilder().setRequest(++sequence).setVersion(MeadowProtocol.VERSION).setOperation(operation);
    }

    /**
     * Serialize outgoing messages in submission order, even during delayed network writes.
     * @param envelope one generated binary frame
     */
    private void send(Transport.Builder envelope) {
        WebSocket opened = socket;
        if (pending.incrementAndGet() > 8) {
            pending.decrementAndGet();
            fail(opened, "CONNECTION_BACKLOG");
            return;
        }
        var bytes = ByteBuffer.wrap(envelope.build().toByteArray());
        var previous = sent;
        sent = previous == null ? opened.sendBinary(bytes, true)
                : previous.thenCompose(ignored -> opened.sendBinary(bytes, true));
        sent.whenComplete((response, failure) -> {
            pending.decrementAndGet();
            if (failure != null) {
                events.add(new End("CONNECTION_FAILED"));
            }
        });
    }

    /** The WebSocket may now send a greeting. */
    enum Opened {
        /** Event singleton. */
        INSTANCE
    }

    /**
     * Visibly closed or failed network connection.
     * @param status displayable outcome
     */
    record End(String status) { }
}
