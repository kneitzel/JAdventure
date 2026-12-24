package org.jadv.server;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.AccountConnection;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Roster;

import static org.junit.jupiter.api.Assertions.*;

/** The listener requests only the initial rejection and then stops consuming replies. */
final class SlowProbe implements WebSocket.Listener {
    /** First complete message. */
    private final CompletableFuture<byte[]> first = new CompletableFuture<>();
    /** One small version diagnostic. */
    private final java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();

    /** Constructed only for a disposable server. */
    private SlowProbe() {}

    @Override public void onOpen(WebSocket socket) { socket.request(1); }

    @Override public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer bytes, boolean last) {
        while (bytes.hasRemaining()) body.write(bytes.get());
        if (last) first.complete(body.toByteArray());
        else socket.request(1);
        return null;
    }

    /** @param address packaged loopback server
     * @throws Exception on wrong handshake or stalled independent client */
    static void exercise(URI address) throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            var listener = new SlowProbe();
            var socket = http.newWebSocketBuilder().buildAsync(address.resolve("/account"), listener)
                    .get(5, TimeUnit.SECONDS);
            try {
                var old = new AccountPacket(1,AccountPacket.VERSION+1,"hello","","","","","",
                        false,false,false,Roster.EMPTY,null,null);
                socket.sendBinary(ByteBuffer.wrap(old.encode()), true).get(5, TimeUnit.SECONDS);
                var rejection = AccountPacket.decode(listener.first.get(5, TimeUnit.SECONDS), true);
                assertEquals("error", rejection.operation());
                assertTrue(rejection.message().contains("Protokollversion"));
                for (int i=2; i<=34; i++) {
                    var request = AccountPacket.command(i, i==2 ? "hello" : "state","","","","");
                    socket.sendBinary(ByteBuffer.wrap(request.encode()), true).get(5, TimeUnit.SECONDS);
                }
                try (var active = new AccountConnection(address)) {
                    assertEquals("ready", active.send("hello").operation());
                    assertEquals("account", active.send("login","claimA","test-claim-secret","","").operation());
                    var id = active.send("roster").roster().heroes().getFirst().id();
                    active.send("enter", Roster.command("","",id).choose("paladin"));
                    var start = active.send("frame").play();
                    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    while (active.send("frame").play().tick() <= start.tick())
                        if (System.nanoTime() >= until) fail("Simulation blocked");
                    active.send("leave",Roster.EMPTY);
                    active.send("logout");
                }
            } finally {
                socket.abort();
            }
        }
    }
}
