package de.jadventure.facade.meadow;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.MeadowProtocol;
import de.jadventure.facade.game.client.protocol.Transport;
import io.quarkus.runtime.ShutdownEvent;
import io.vertx.core.Context;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.ServerWebSocket;
import io.vertx.ext.web.Router;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Expose the opt-in IPv4 loopback endpoint for the packaged Fundwiese demo.
 *
 * <p>Startup requires the configured writable demo snapshot directory. Socket callbacks stay on their Vert.x context
 * and invoke mutable game work on the single demo worker. Drain accepted work and release admitted profiles when the
 * worker shuts down.</p>
 *
 * <p>The demo admits its approved local profiles through {@link MeadowGame}. The account endpoint is a separate mode
 * with its own authority.</p>
 */
@Singleton
final class MeadowSocket {
    /** Diagnostics exclude message bodies and input fields. */
    private static final Logger LOG = Logger.getLogger(MeadowSocket.class);
    /** Maximum simultaneous local socket upgrades, including unadmitted profiles. */
    private static final int CONNECTION_LIMIT = 4;
    /** Whether to register the dedicated route. */
    private final boolean enabled;
    /** Explicit file store configuration required for an opt-in run. */
    private final Optional<String> directory;
    /** Game entry, commands and projection. */
    private final MeadowGame game;
    /** Live connections, owned by the demo worker. */
    private final Set<Peer> peers = new LinkedHashSet<>();
    /** Outstanding upgrades and accepted sockets, counted across event loops. */
    private final AtomicInteger connections = new AtomicInteger();
    /** Serializes acceptance of asynchronous callbacks against worker shutdown. */
    private final Object lifecycle = new Object();
    /** Serializes world access and keeps disk IO away from HTTP event loops. Guarded by lifecycle. */
    private ScheduledThreadPoolExecutor worker;

    /**
     * Obtain configuration and the serial demo use case.
     * @param enabled explicit local opt-in
     * @param directory snapshot directory
     * @param game shared demo world
     */
    MeadowSocket(@ConfigProperty(name = "jadventure.v2.meadow.enabled", defaultValue = "false") boolean enabled,
                 @ConfigProperty(name = "jadventure.v2.persistence.directory") Optional<String> directory,
                 MeadowGame game) {
        this.enabled = enabled;
        this.directory = directory;
        this.game = game;
    }

    /**
     * Register only the explicitly enabled demo endpoint.
     * @param router Quarkus HTTP router
     * @throws IllegalStateException if opt-in lacks an existing writable snapshot directory
     */
    void route(@Observes Router router) {
        if (!enabled) {
            return;
        }
        Path snapshots = directory.filter(value -> !value.isBlank()).map(Path::of).orElseThrow(
                () -> new IllegalStateException("Local meadow requires an explicit V2 persistence directory"));
        if (!Files.isDirectory(snapshots) || !Files.isWritable(snapshots)) {
            throw new IllegalStateException("Local meadow snapshot directory must exist and be writable");
        }
        synchronized (lifecycle) {
            worker = new ScheduledThreadPoolExecutor(1, task -> new Thread(task, "local-meadow"));
            worker.scheduleWithFixedDelay(this::advance, 50, 50, TimeUnit.MILLISECONDS);
        }
        router.get(MeadowProtocol.PATH).handler(context -> {
            var request = context.request();
            String host = request.getHeader("Host");
            if (!"127.0.0.1".equals(request.remoteAddress().hostAddress()) || host == null
                    || !host.matches("127\\.0\\.0\\.1(?::[0-9]{1,5})?") || request.getHeader("Origin") != null) {
                context.response().setStatusCode(403).end();
                return;
            }
            if (connections.incrementAndGet() > CONNECTION_LIMIT) {
                connections.decrementAndGet();
                context.response().setStatusCode(503).end();
                return;
            }
            request.toWebSocket().onSuccess(this::connected).onFailure(failure -> connections.decrementAndGet());
        });
    }

    /**
     * Keep all socket callbacks on the owning Vert.x context and book mutable state on the single worker.
     * @param socket upgraded connection
     */
    private void connected(ServerWebSocket socket) {
        var peer = new Peer(socket, Vertx.currentContext());
        if (!submit(() -> peers.add(peer))) {
            connections.decrementAndGet();
            socket.close((short) 1001);
            return;
        }
        socket.closeHandler(ignored -> {
            connections.decrementAndGet();
            submit(() -> disconnected(peer));
        });
        socket.exceptionHandler(ignored -> socket.close());
        socket.textMessageHandler(ignored -> socket.close((short) 1003));
        socket.binaryMessageHandler(buffer -> {
            if (buffer.length() > MeadowProtocol.MAX_REQUEST_BYTES || peer.queued.incrementAndGet() > 8) {
                socket.close((short) 1008);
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
                peer.queued.decrementAndGet();
                socket.close((short) 1001);
            }
        });
    }

    /**
     * Queue accepted work in the same critical section used to drain and stop the worker.
     * @param task short asynchronous socket callback
     * @return whether the worker accepted the callback
     */
    private boolean submit(Runnable task) {
        synchronized (lifecycle) {
            if (worker == null) {
                return false;
            }
            worker.execute(task);
            return true;
        }
    }

    /**
     * Accept one correctly sequenced generated request from the bound visit.
     * @param peer sending socket state
     * @param data binary Protobuf message
     */
    private void receive(Peer peer, byte[] data) {
        if (!peers.contains(peer) || peer.finished) {
            return;
        }
        try {
            Transport message = Transport.parseFrom(data);
            if (!peer.ready) {
                if (!message.hasHello() || message.getVisit() != 0 || message.getRelease() != 0
                        || !MeadowProtocol.matches(message.getHello())) {
                    peer.reject();
                    return;
                }
                peer.ready = true;
                peer.send(Transport.newBuilder().setReady(MeadowProtocol.greeting()).build());
                return;
            }
            long visit = peer.profile == null ? 0 : 1;
            Account command = message.getRequest();
            if (!message.hasRequest() || message.getVisit() != visit || message.getRelease() != visit
                    || command.getRequest() <= peer.lastRequest || command.getVersion() != MeadowProtocol.VERSION
                    || !command.getLogin().isEmpty() || !command.getPassword().isEmpty()
                    || !command.getReplacement().isEmpty() || !command.getToken().isEmpty()) {
                peer.reject();
                return;
            }
            peer.lastRequest = command.getRequest();
            if (peer.profile == null) {
                if (!"enter".equals(command.getOperation())) {
                    peer.reject();
                    return;
                }
                String profile = command.getRoster().getSelected();
                String result = game.enter(profile);
                if ("ENTERED".equals(result)) {
                    peer.profile = profile;
                }
                peer.reply(MeadowGame.account(command.getRequest(), "enter").setMessage(result).build());
                if (peer.profile != null) {
                    publish();
                }
                return;
            }
            switch (command.getOperation()) {
                case "play" -> {
                    peer.reply(game.play(peer.profile, command.getPlay(), command.getRequest()));
                    publish();
                }
                case "leave" -> {
                    String profile = peer.release();
                    try {
                        game.leave(profile);
                    } finally {
                        publish();
                    }
                    peer.send(Transport.newBuilder().setVisit(1).setRelease(1).setResponse(
                            MeadowGame.account(command.getRequest(), "leave").setMessage("LEFT")).build());
                    peer.finish((short) 1000);
                }
                default -> peer.reject();
            }
        } catch (IOException | RuntimeException failure) {
            LOG.warn("Local meadow request failed", failure);
            peer.finish((short) 1011);
        }
    }

    /** Advance positions at bounded intervals; publish only new confirmed positions. */
    private void advance() {
        try {
            if (game.advance(System.nanoTime())) {
                publish();
            }
        } catch (RuntimeException failure) {
            LOG.error("Local meadow movement stopped", failure);
            peers.forEach(peer -> peer.finish((short) 1011));
        }
    }

    /** Deliver each connected profile its own view of the same confirmed state. */
    private void publish() {
        for (Peer peer : peers) {
            if (peer.profile != null && !peer.finished) {
                peer.send(Transport.newBuilder().setVisit(1).setRelease(1).setUpdate(game.frame(peer.profile)).build());
            }
        }
    }

    /**
     * Release an exact socket's profile and persist its last position.
     * @param peer closed socket
     */
    private void disconnected(Peer peer) {
        peers.remove(peer);
        String profile = peer.release();
        if (profile != null) {
            try {
                game.leave(profile);
            } catch (IOException | RuntimeException failure) {
                LOG.error("Could not save disconnected local profile", failure);
            }
            publish();
        }
    }

    /**
     * Flush visits before Quarkus closes the local snapshot store.
     * @param shutdown Quarkus shutdown notification
     * @throws InterruptedException if shutdown is interrupted while waiting for the worker
     */
    void stop(@Observes ShutdownEvent shutdown) throws InterruptedException {
        ScheduledThreadPoolExecutor closing;
        synchronized (lifecycle) {
            closing = worker;
            if (closing == null) {
                return;
            }
            worker = null;
            closing.execute(() -> {
                for (Peer peer : Set.copyOf(peers)) {
                    disconnected(peer);
                    peer.finish((short) 1001);
                }
            });
            closing.shutdown();
        }
        if (!closing.awaitTermination(5, TimeUnit.SECONDS)) {
            LOG.error("Timed out saving the local meadow during shutdown");
            closing.shutdownNow();
        }
    }

    /** Socket-owned send context and worker-owned admission state. */
    private static final class Peer {
        /** Upgraded local socket. */
        private final ServerWebSocket socket;
        /** Socket's event-loop context. */
        private final Context context;
        /** Number of incoming requests waiting for the worker. */
        private final AtomicInteger queued = new AtomicInteger();
        /** Outgoing send callbacks queued on the owning event loop. */
        private final AtomicInteger outgoing = new AtomicInteger();
        /** Whether a compatible greeting was accepted. */
        private boolean ready;
        /** Whether the connection has been scheduled to close. */
        private boolean finished;
        /** Admitted demo profile. */
        private String profile;
        /** Last processed positive request number. */
        private long lastRequest;

        /**
         * Store the socket and its event-loop context for ordered sends.
         * @param socket raw WebSocket
         * @param context Vert.x owner
         */
        private Peer(ServerWebSocket socket, Context context) {
            this.socket = socket;
            this.context = context;
        }

        /**
         * Drop this socket's claim before the world releases the profile.
         * @return admitted profile or null if already released
         */
        private String release() {
            String claimed = profile;
            profile = null;
            return claimed;
        }

        /**
         * Send a reply in the current visit.
         * @param account response
         */
        private void reply(Account account) {
            long visit = profile == null ? 0 : 1;
            send(Transport.newBuilder().setVisit(visit).setRelease(visit).setResponse(account).build());
        }

        /**
         * Queue a generated frame on its socket's owner.
         * @param message complete wire envelope
         */
        private void send(Transport message) {
            if (outgoing.incrementAndGet() > 16) {
                outgoing.decrementAndGet();
                reject();
                return;
            }
            context.runOnContext(ignored -> {
                try {
                    if (!socket.isClosed()) {
                        if (socket.writeQueueFull()) {
                            socket.close((short) 1008);
                        } else {
                            socket.writeBinaryMessage(Buffer.buffer(message.toByteArray()));
                        }
                    }
                } finally {
                    outgoing.decrementAndGet();
                }
            });
        }

        /** Close a connection which did not honor the dedicated demo protocol. */
        private void reject() {
            finish((short) 1008);
        }

        /**
         * Schedule a close after pending sends on the event loop.
         * @param status WebSocket close code
         */
        private void finish(short status) {
            finished = true;
            context.runOnContext(ignored -> {
                if (!socket.isClosed()) {
                    socket.close(status);
                }
            });
        }
    }
}
