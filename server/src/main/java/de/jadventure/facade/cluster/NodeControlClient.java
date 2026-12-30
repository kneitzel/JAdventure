package de.jadventure.facade.cluster;

import de.jadventure.facade.game.client.protocol.NodeControlFence;
import de.jadventure.facade.game.client.protocol.NodeControlReply;
import de.jadventure.facade.game.client.protocol.NodeControlRequest;
import de.jadventure.facade.game.client.protocol.NodeControlReserveRequest;
import de.jadventure.facade.game.client.protocol.NodeControlStatusRequest;

import javax.net.ssl.SSLSocket;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;

/**
 * Send one generated status or reservation request to a configured exact private node.
 *
 * <p>JSSE checks the endpoint address and certificate trust during the mutual handshake.
 * The application checks the authenticated node URI before submitting a request. A fresh
 * connection per command keeps its failure and authority separate from gameplay.</p>
 */
public final class NodeControlClient {
    /** Operator-supplied identity and trust used only by the private control connection. */
    private final NodeTls.Profile profile;

    /**
     * Load the local private node configuration before opening any connection.
     * @param config local identity, trust and peer settings
     * @throws IOException if configuration or the TLS material cannot be loaded
     */
    public NodeControlClient(Path config) throws IOException {
        profile = NodeTls.load(config);
    }

    /**
     * Send one request after confirming address and stable peer identity.
     * @param host explicit private IP literal
     * @param port private listener port
     * @param expected stable name from the selected peer configuration
     * @param request typed generated request
     * @return the bounded, versioned response from that exact peer
     * @throws IOException if the peer is not configured, cannot be authenticated, or cannot complete the exchange
     */
    public NodeControlReply request(String host, int port, String expected, NodeControlRequest request) throws IOException {
        if (!profile.peers().contains(expected)) {
            throw new IOException("Private node peer is not configured");
        }
        var endpoint = new InetSocketAddress(NodeTls.privateAddress(host), port);
        try (var connection = new Socket()) {
            connection.connect(endpoint, NodeControlWire.TIMEOUT_MILLIS);
            try (var socket = (SSLSocket) profile.context().getSocketFactory().createSocket(connection, host, port, true)) {
                socket.setSoTimeout(NodeControlWire.TIMEOUT_MILLIS);
                var parameters = socket.getSSLParameters();
                parameters.setProtocols(new String[]{"TLSv1.3"});
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                socket.setSSLParameters(parameters);
                socket.startHandshake();
                if (!expected.equals(NodeTls.peer(socket))) {
                    throw new IOException("Private TLS peer identity differs from the selected node");
                }
                NodeControlWire.send(new DataOutputStream(socket.getOutputStream()), request);
                var reply = NodeControlWire.receive(new DataInputStream(socket.getInputStream()), NodeControlReply.parser());
                if (reply.getVersion() != NodeControlWire.VERSION
                        || reply.hasStatus() && !expected.equals(reply.getStatus().getNode())) {
                    throw new IOException("Private node response differs from the selected protocol or peer");
                }
                return reply;
            }
        }
    }

    /**
     * Run a local diagnosis using only configuration paths and stable coordination identifiers.
     * @param args configuration path, peer address, control port, peer name, then status or reserve arguments
     * @throws IOException if a configured control exchange fails
     */
    public static void main(String[] args) throws IOException {
        if (args.length < 5) {
            throw new IllegalArgumentException("Expected CONFIG HOST PORT NODE status|reserve");
        }
        var request = NodeControlRequest.newBuilder().setVersion(NodeControlWire.VERSION);
        switch (args[4]) {
            case "status" -> {
                if (args.length > 6) {
                    throw new IllegalArgumentException("Expected status [AREA]");
                }
                var status = NodeControlStatusRequest.newBuilder();
                if (args.length == 6) {
                    status.setArea(args[5]);
                }
                request.setStatus(status);
            }
            case "reserve" -> {
                if (args.length != 12) {
                    throw new IllegalArgumentException("Expected reserve ORDER SOURCE REVISION ACTIVATION DESTINATION REVISION ACTIVATION");
                }
                request.setReserve(NodeControlReserveRequest.newBuilder().setOrder(args[5])
                        .setSource(fence(args[6], args[7], args[8])).setDestination(fence(args[9], args[10], args[11])));
            }
            default -> throw new IllegalArgumentException("Expected status or reserve");
        }
        var client = new NodeControlClient(Path.of(args[0]));
        System.out.print(client.request(args[1], NodeTls.port(args[2]), args[3], request.build()));
    }

    /**
     * Translate one operator-provided scope into the generated wire representation.
     * @param area exact area address
     * @param revision decimal revision
     * @param activation current process UUID
     * @return request fence rechecked by the destination
     */
    private static NodeControlFence fence(String area, String revision, String activation) {
        return NodeControlFence.newBuilder().setArea(area).setRevision(Long.parseLong(revision)).setActivation(activation).build();
    }
}
