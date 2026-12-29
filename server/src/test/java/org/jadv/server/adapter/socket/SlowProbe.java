package org.jadv.server.adapter.socket;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.server.ProbeTasks;
import org.jadv.server.session.facade.Sessions;

import static org.junit.jupiter.api.Assertions.*;

/** The listener requests only the initial rejection and then stops consuming replies. */
public final class SlowProbe implements WebSocket.Listener {
    /** First complete message. */
    public final CompletableFuture<byte[]> first = new CompletableFuture<>();
    /** One small version diagnostic. */
    private final java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();

    /** Constructed only for a disposable server. */
    public SlowProbe() {}

    @Override public void onOpen(WebSocket socket) { socket.request(1); }

    @Override public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer bytes, boolean last) {
        if (first.isDone()) return null;
        if (bytes.remaining()>262144-body.size()) {
            first.completeExceptionally(new java.io.IOException("Oversized version reply"));
            socket.abort();
            return null;
        }
        while (bytes.hasRemaining()) body.write(bytes.get());
        if (last) first.complete(body.toByteArray());
        else socket.request(1);
        return null;
    }

    /** @param address packaged loopback server
     * @throws Exception on wrong handshake or stalled independent client */
    public static void exercise(URI address) throws Exception {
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
                    var entered=active.send("enter",Roster.command("","",id).choose("paladin"));
                    assertFalse(entered.operation().equals("error"),entered::message);
                    var start=frame(active);
                    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    while (frame(active).tick() <= start.tick())
                        if (System.nanoTime() >= until) fail("Simulation blocked");
                    active.send("leave",Roster.EMPTY);
                    active.send("logout");
                }
            } finally {
                socket.abort();
            }
        }
    }

    /** Require a valid game reply before inspecting its tick.
     * @param active healthy client
     * @return actual frame
     * @throws Exception if the transport fails */
    private static org.jadv.protocol.codec.Play frame(AccountConnection active) throws Exception {
        var reply=active.send("frame");
        assertEquals("frame",reply.operation(),reply::message);
        assertNotNull(reply.play());
        return reply.play();
    }

    /** Block the consumer at the binary reply boundary after handling a real frame.
     * @param sessions isolated server under test
     * @param token authenticated stalled client
     * @param other independent connection
     * @throws Exception on blocked simulation or lost response */
    public static void blocked(Sessions sessions,String token,String other) throws Exception {
        var stalled=new AccountSocket.State();
        stalled.ready=true;
        stalled.token=token;
        var request=AccountPacket.command(1,"frame","","","","");
        var writing=new java.util.concurrent.CountDownLatch(1);
        var sink=new java.util.concurrent.SynchronousQueue<byte[]>();
        try (var workers=new ProbeTasks()) {
            var writer=workers.submit(()->{
                byte[] bytes=stalled.apply(request,sessions);
                writing.countDown();
                return sink.offer(bytes,10,TimeUnit.SECONDS);
            });
            assertTrue(writing.await(5,TimeUnit.SECONDS));
            var reader=workers.submit(()->{
                var updates=new org.jadv.protocol.sync.Updates();
                long tick=sessions.play(other,request,updates).tick();
                sessions.tick();
                return sessions.play(other,request,updates).tick()>tick;
            });
            assertTrue(reader.get(5,TimeUnit.SECONDS));
            assertFalse(writer.isDone());
            assertNotNull(sink.poll(2,TimeUnit.SECONDS));
            assertTrue(writer.get(2,TimeUnit.SECONDS));
        }
    }
}
