package org.jadv.server.cluster.adapter;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsExchange;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.jadv.server.cluster.Placement;
import org.jadv.server.config.ListenerLimits;
import org.jadv.server.config.NodeSettings;

/** Bounded internal listener. The public socket and account web server have no placement route. */
public final class PlacementServer implements AutoCloseable {
    /** Operation path on the separate private listener. */
    public static final String PATH="/v1/reserve";
    /** Fixed binary format. */
    public static final String TYPE="application/x-protobuf";
    /** Bound mutual TLS listener. */
    private final HttpsServer server;
    /** Limit blocked registry calls and TLS handlers. */
    private final java.util.concurrent.ExecutorService workers=java.util.concurrent.Executors.newFixedThreadPool(4);

    /** Bind only the configured internal address and require client authentication.
     * @param node local endpoint
     * @param keys approved certificates
     * @param service same business operation as local callers
     * @param feed authorized social delivery for this node
     * @throws IOException on invalid credentials or unavailable address */
    PlacementServer(NodeSettings.Node node,PeerKeys keys,Placement service,LiveFeed feed) throws IOException {
        ListenerLimits.boundListeners();
        var tls=new HttpsConfigurator(keys.context(null)) {
            @Override public void configure(HttpsParameters parameters) {
                var defaults=getSSLContext().getDefaultSSLParameters();
                defaults.setNeedClientAuth(true);
                parameters.setSSLParameters(defaults);
            }
        };
        var address=node.internal();
        server=HttpsServer.create(new InetSocketAddress(address.getHost(),address.getPort()),16);
        server.setHttpsConfigurator(tls);
        server.setExecutor(workers);
        server.createContext(PATH,exchange->handle((HttpsExchange)exchange,keys,service));
        server.createContext(LiveFeed.PATH,exchange->feed.handle((HttpsExchange)exchange));
        server.start();
    }

    /** Accept exactly one command per bounded request. Never return driver or identity diagnostics.
     * @param exchange secured request
     * @param keys local certificate pins
     * @param service ownership-checked operation
     * @throws IOException if the connection is unavailable */
    private static void handle(HttpsExchange exchange,PeerKeys keys,Placement service) throws IOException {
        try (exchange) {
            byte[] answer;
            try {
                if (!"POST".equals(exchange.getRequestMethod()) || !PATH.equals(exchange.getRequestURI().toString())
                        || !TYPE.equals(exchange.getRequestHeaders().getFirst("Content-Type"))) throw new IOException();
                var command=PlacementWire.decode(exchange.getRequestBody().readNBytes(PlacementWire.LIMIT+1));
                keys.verify(command.sender().server(),exchange.getSSLSession());
                answer=PlacementWire.encode(command,service.reserve(command));
            } catch (IOException | RuntimeException rejected) {
                exchange.sendResponseHeaders(409,-1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type",TYPE);
            exchange.sendResponseHeaders(200,answer.length);
            exchange.getResponseBody().write(answer);
        }
    }

    /** Call only a locally approved origin. Redirects and transparent operation retries are forbidden.
     * @param peer approved recipient
     * @param keys local client identity
     * @return remote implementation */
    public static Placement remote(NodeSettings.Node peer,PeerKeys keys) {
        return request->{
            if (!peer.id().equals(request.target().server())) throw new IOException("Ziel erneut auflösen.");
            var call=HttpRequest.newBuilder(peer.internal().resolve(PATH)).timeout(Duration.ofSeconds(4))
                    .header("Content-Type",TYPE).POST(HttpRequest.BodyPublishers.ofByteArray(PlacementWire.encode(request,null))).build();
            try (var client=HttpClient.newBuilder().sslContext(keys.context(peer.id()))
                    .connectTimeout(Duration.ofSeconds(2)).version(HttpClient.Version.HTTP_1_1).build()) {
                var response=client.send(call,HttpResponse.BodyHandlers.limiting(
                        HttpResponse.BodyHandlers.ofByteArray(),PlacementWire.LIMIT));
                keys.verify(peer.id(),response.sslSession().orElseThrow(IOException::new));
                if (response.statusCode()!=200 || !TYPE.equals(response.headers().firstValue("Content-Type").orElse(""))
                        || request.until()<=System.currentTimeMillis()) throw new IOException("Ziel erneut auflösen.");
                return PlacementWire.result(request,response.body());
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Reservierung unterbrochen.");
            }
        };
    }

    @Override public void close() {
        server.stop(0);
        workers.shutdownNow();
    }
}
