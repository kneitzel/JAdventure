package org.jadv.server.cluster.adapter;

import com.google.protobuf.Struct;
import com.sun.net.httpserver.HttpsExchange;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.jadv.server.cluster.ClusterNode;
import org.jadv.server.cluster.Placement;
import org.jadv.server.cluster.Registry;
import org.jadv.server.config.NodeSettings;

import static org.jadv.protocol.extension.Wizard.*;

/** Best-effort live social channel. No database payload, retries, offline inbox or public route. */
@lombok.RequiredArgsConstructor
final class LiveFeed implements ClusterNode.Channel {
    /** Separate internal endpoint with the same two certificate pins as placement. */
    static final String PATH="/v1/social";
    /** One small projection per recipient. */
    private static final int LIMIT=16384;
    /** Local owner. */
    private final ClusterNode node;
    /** Local credentials, never serialized. */
    private final PeerKeys keys;
    /** Approved destinations. */
    private final NodeSettings nodes;
    /** Bounded dispatch outside all simulation locks. */
    private final java.util.concurrent.ThreadPoolExecutor sender=new java.util.concurrent.ThreadPoolExecutor(2,2,10,
            java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.ArrayBlockingQueue<>(64),
            Thread.ofPlatform().daemon().name("live-",0).factory(),new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());
    /** Reuse one pinned client per configured server. */
    private final java.util.Map<UUID,HttpClient> clients=new java.util.HashMap<>();

    /** Submit only immutable authorization coordinates and projected public fields.
     * @param from sending activation
     * @param to receiving activation
     * @param body single approved projection */
    @Override public void offer(Registry.Owner from,Registry.Owner to,Struct body) {
        if (from==null || to==null || from.equals(to) || !nodes.peers().containsKey(to.server())) return;
        var request=new Placement.Request(UUID.randomUUID(),System.currentTimeMillis()+3000,from,to);
        sender.execute(()->{
            try {
                var header=Base64.getEncoder().encodeToString(PlacementWire.encode(request,null));
                var bytes=data("header",header,"items",java.util.List.of(body)).toByteArray();
                if (bytes.length>LIMIT || request.until()<=System.currentTimeMillis()) return;
                var peer=nodes.peers().get(to.server());
                var call=HttpRequest.newBuilder(peer.internal().resolve(PATH)).timeout(Duration.ofSeconds(2))
                        .header("Content-Type",PlacementServer.TYPE).POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
                var response=client(peer).send(call,HttpResponse.BodyHandlers.discarding());
                keys.verify(peer.id(),response.sslSession().orElseThrow(IOException::new));
            } catch (IOException | RuntimeException ignored) {
                // A failed observation is dropped. A future status sample requires a fresh grant.
            } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        });
    }

    /** Open a connection only to an approved endpoint.
     * @param peer remote process
     * @return pinned client
     * @throws IOException on revoked communication */
    private synchronized HttpClient client(NodeSettings.Node peer) throws IOException {
        if (sender.isShutdown()) throw new IOException();
        var client=clients.get(peer.id());
        if (client==null) {
            client=HttpClient.newBuilder().sslContext(keys.context(peer.id())).connectTimeout(Duration.ofSeconds(2))
                    .version(HttpClient.Version.HTTP_1_1).build();
            clients.put(peer.id(),client);
        }
        return client;
    }

    /** Authenticate the writer before accepting any body into session state.
     * @param exchange internal TLS request
     * @throws IOException on closed socket */
    void handle(HttpsExchange exchange) throws IOException {
        try (exchange) {
            try {
                if (!"POST".equals(exchange.getRequestMethod()) || !PATH.equals(exchange.getRequestURI().toString())
                        || !PlacementServer.TYPE.equals(exchange.getRequestHeaders().getFirst("Content-Type"))) throw new IOException();
                var bytes=exchange.getRequestBody().readNBytes(LIMIT+1);
                if (bytes.length>LIMIT) throw new IOException();
                var envelope=Struct.parseFrom(bytes);
                var request=PlacementWire.decode(Base64.getDecoder().decode(text(envelope,"header")));
                keys.verify(request.sender().server(),exchange.getSSLSession());
                var items=rows(envelope,"items");
                if (items.size()!=1) throw new IOException();
                node.receive(request,items.getFirst());
            } catch (IOException | RuntimeException rejected) {
                exchange.sendResponseHeaders(409,-1);
                return;
            }
            exchange.sendResponseHeaders(204,-1);
        }
    }

    /** Discard unpublished packets on ownership loss. */
    @Override public Runnable listen() throws IOException {
        return new PlacementServer(nodes.self(),keys,node,this)::close;
    }

    @Override public synchronized void close() {
        sender.shutdownNow();
        clients.values().forEach(HttpClient::shutdownNow);
        clients.clear();
    }
}
