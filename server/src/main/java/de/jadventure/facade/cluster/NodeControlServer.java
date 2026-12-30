package de.jadventure.facade.cluster;

import de.jadventure.application.cluster.ClusterAccess;
import de.jadventure.application.cluster.ClusterAccess.ControlFence;
import de.jadventure.application.cluster.ClusterAccess.ControlRejection;
import de.jadventure.application.cluster.ClusterAccess.ReservationOrder;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.facade.game.client.protocol.NodeControlArea;
import de.jadventure.facade.game.client.protocol.NodeControlReply;
import de.jadventure.facade.game.client.protocol.NodeControlRequest;
import de.jadventure.facade.game.client.protocol.NodeControlReservation;
import de.jadventure.facade.game.client.protocol.NodeControlStatus;

import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Serve the optional private cluster protocol on its own mutually authenticated TLS socket.
 *
 * <p>Start after activation using {@link #open(ClusterAccess, Path)}. The server authenticates and
 * authorizes each peer before reading its generated request. It scopes only status and exact journey
 * acknowledgments to this listener. Actual reservation authority and idempotence belong to
 * {@link ClusterAccess}. The configured account listener and account capabilities are independent.</p>
 */
public final class NodeControlServer implements AutoCloseable {
    /** Bound concurrent short-lived control negotiations separately from account connections. */
    private static final int CLIENTS = 8;
    /** Original database authority of this runtime. */
    private final ClusterAccess cluster;
    /** Configured, authenticated remote node names. */
    private final Set<String> peers;
    /** Exact separate listening socket. */
    private final SSLServerSocket listener;
    /** Each admitted connection handles one bounded exchange. */
    private final ExecutorService workers = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("private-node-control-", 0).factory());
    /** Scope authenticated and pending sockets to this server lifetime. */
    private final Set<SSLSocket> sockets = ConcurrentHashMap.newKeySet();
    /** Admission permits including sockets pending the mutual handshake. */
    private final Semaphore permits = new Semaphore(CLIENTS);
    /** Whether the listener has been closed or is shutting down. */
    private final AtomicBoolean closed = new AtomicBoolean();
    /** Dedicated accept loop, independent of the account worker. */
    private final Thread acceptor;

    /**
     * Hold the already bound TLS configuration for one activation.
     * @param cluster original database authority
     * @param profile approved peer identities and trust
     * @param listener already bound private TLS socket
     */
    private NodeControlServer(ClusterAccess cluster, NodeTls.Profile profile, SSLServerSocket listener) {
        this.cluster = cluster;
        peers = profile.peers();
        this.listener = listener;
        acceptor = Thread.ofVirtual().name("private-node-listener").unstarted(this::accept);
    }

    /**
     * Check the configured identity and start the independent private listener.
     * @param cluster active PostgreSQL directory supplying authority
     * @param config local operator-supplied TLS settings file
     * @return running owner to close at shutdown
     * @throws IOException if the local node, private interface or TLS settings cannot be used
     */
    public static NodeControlServer open(ClusterAccess cluster, Path config) throws IOException {
        var profile = NodeTls.load(config);
        var status = cluster.controlStatus(Optional.empty());
        if (!status.ready() || !profile.local().equals(status.node())) {
            throw new IOException("Private TLS identity does not match a ready local node");
        }
        var listener = (SSLServerSocket) profile.context().getServerSocketFactory().createServerSocket();
        try {
            listener.setEnabledProtocols(new String[]{"TLSv1.3"});
            listener.setNeedClientAuth(true);
            listener.bind(profile.bind(), CLIENTS);
            var server = new NodeControlServer(cluster, profile, listener);
            server.acceptor.start();
            return server;
        } catch (IOException | RuntimeException failure) {
            listener.close();
            throw failure;
        }
    }

    /** Accept bounded exchanges while the original private socket is active. */
    private void accept() {
        try {
            while (!closed.get()) {
                var socket = (SSLSocket) listener.accept();
                if (closed.get() || !permits.tryAcquire()) {
                    closeSocket(socket);
                    continue;
                }
                sockets.add(socket);
                if (closed.get()) {
                    release(socket);
                    continue;
                }
                try {
                    workers.execute(() -> exchange(socket));
                } catch (RejectedExecutionException stopped) {
                    release(socket);
                }
            }
        } catch (IOException unavailable) {
            close();
        }
    }

    /**
     * Authenticate one peer and handle one bounded request, without logging payloads or unverified identities.
     * @param socket exact accepted client socket
     */
    private void exchange(SSLSocket socket) {
        try {
            socket.setSoTimeout(NodeControlWire.TIMEOUT_MILLIS);
            socket.startHandshake();
            String peer = NodeTls.peer(socket);
            if (peers.contains(peer) && !closed.get()) {
                var request = NodeControlWire.receive(new DataInputStream(socket.getInputStream()), NodeControlRequest.parser());
                if (!closed.get()) {
                    NodeControlWire.send(new DataOutputStream(socket.getOutputStream()), handle(peer, request));
                }
            }
        } catch (IOException unavailable) {
            // Closing the exchange denies malformed or failed peers without logging their connection data.
        } finally {
            release(socket);
        }
    }

    /**
     * Dispatch the small generated control protocol using the identity authenticated by mutual TLS.
     * @param peer validated and allowlisted certificate node
     * @param request complete generated request
     * @return safe generated result to the same authenticated peer
     */
    private NodeControlReply handle(String peer, NodeControlRequest request) {
        var reply = NodeControlReply.newBuilder().setVersion(NodeControlWire.VERSION);
        if (request.getVersion() != NodeControlWire.VERSION) {
            return reply.setResult(NodeControlReply.Result.UNSUPPORTED_VERSION).build();
        }
        if (!request.getUnknownFields().asMap().isEmpty()) {
            return reply.setResult(NodeControlReply.Result.INVALID_REQUEST).build();
        }
        try {
            switch (request.getOperationCase()) {
                case STATUS -> {
                    var status = request.getStatus();
                    if (!status.getUnknownFields().asMap().isEmpty()) {
                        throw new IllegalArgumentException("Invalid private node request");
                    }
                    var area = status.hasArea() ? Optional.of(new AreaId(status.getArea())) : Optional.<AreaId>empty();
                    reply.setStatus(status(cluster.controlStatus(area)));
                }
                case RESERVE -> {
                    var requestBody = request.getReserve();
                    if (!requestBody.hasSource() || !requestBody.hasDestination()
                            || !requestBody.getUnknownFields().asMap().isEmpty()) {
                        throw new IllegalArgumentException("Invalid private reservation request");
                    }
                    var order = new ReservationOrder(NodeControlWire.exactUuid(requestBody.getOrder()),
                            NodeControlWire.fromWire(requestBody.getSource()), NodeControlWire.fromWire(requestBody.getDestination()));
                    var reserved = cluster.acknowledge(peer, order);
                    reply.setReservation(NodeControlReservation.newBuilder().setOrder(reserved.order().toString())
                            .setReceipt(reserved.receipt().toString()).setDestination(NodeControlWire.toWire(reserved.destination()))
                            .setX(reserved.cell().x()).setY(reserved.cell().y()).setReservedUntilMs(reserved.until().toEpochMilli()));
                }
                case OPERATION_NOT_SET -> throw new IllegalArgumentException("Expected a private node operation");
            }
            return reply.setResult(NodeControlReply.Result.OK).build();
        } catch (ControlRejection rejected) {
            return reply.setResult(NodeControlReply.Result.valueOf(rejected.refusal().name())).build();
        } catch (IllegalArgumentException invalid) {
            return reply.setResult(NodeControlReply.Result.INVALID_REQUEST).build();
        } catch (IOException unavailable) {
            return reply.setResult(NodeControlReply.Result.UNAVAILABLE).build();
        }
    }

    /**
     * Encode the bounded, informational snapshot without exposing backend or credential details.
     * @param status current application status
     * @return bounded generated private result
     */
    private static NodeControlStatus status(ClusterAccess.ControlStatus status) {
        var view = NodeControlStatus.newBuilder().setNode(status.node()).setActivation(status.activation().toString())
                .setReady(status.ready()).setTruncated(status.truncated());
        status.maintenance().ifPresent(window -> view.setMaintenanceId(window.id().toString())
                .setBookingCutoffMs(window.cutoff().toEpochMilli()).setBookingsClosed(window.closed()));
        for (var area : status.areas()) {
            area.activation().ifPresent(activation -> view.addAreas(NodeControlArea.newBuilder().setReady(area.ready())
                    .setFence(NodeControlWire.toWire(new ControlFence(area.area(), area.revision(), activation)))));
        }
        return view.build();
    }

    /**
     * Return the permit only after this connection's socket is gone.
     * @param socket admitted connection
     */
    private void release(SSLSocket socket) {
        closeSocket(socket);
        sockets.remove(socket);
        permits.release();
    }

    /**
     * Close a socket without logging transport details from an unverified peer.
     * @param socket exact socket owned by this listener
     */
    private static void closeSocket(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // The exchange has no further application operation.
        }
    }

    /** Stop admissions, close all admitted sockets and interrupt unfinished worker tasks. */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                listener.close();
            } catch (IOException ignored) {
                // All further exchanges remain fenced by the local flag.
            }
            sockets.forEach(NodeControlServer::closeSocket);
            workers.shutdownNow();
        }
    }
}
