package org.jadv.protocol.connection;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.codec.Wire;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the client listener against the packaged server after a change of visit. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class LateReceipt {

    /** Read the original receipt twice, travel with the piece, then simulate a delayed source reply.
     * @param address isolated account server
     * @param login test identity after a lost pickup reply and successful resume
     * @param request original pickup request key
     * @param item confirmed unique possession
     * @throws IOException on failed admission, travel or delivery */
    public static void travel(URI address,AccountPacket login,String request,String item) throws IOException {
        try (var client=new ClientTransport(address,true)) {
            assertEquals("ready",client.exchange(call("hello")).operation());
            assertEquals("account",client.exchange(login).operation());
            var hero=client.exchange(call("roster")).roster().heroes().getFirst().id();
            var origin=client.exchange(call("enter").withRoster(Roster.command("","",hero).choose("paladin")));
            assertEquals("roster",origin.operation(),origin.message());
            var query=call("frame").withPlay(Play.request(null,0).inventory(null,request,null));
            var receipt=client.exchange(query).play().result();
            assertEquals(item,receipt.item());
            var earlier=client.exchange(query);
            assertEquals(receipt,earlier.play().result());
            assertEquals(1,client.statistics().withdrawals());
            var trip=Roster.command(UUID.randomUUID().toString(),origin.roster().level(),hero);
            var arrival=client.exchange(call("journey").withRoster(trip));
            assertEquals("roster",arrival.operation(),arrival.message());
            assertNotEquals(origin.roster().level(),arrival.roster().level());
            assertNull(client.feed.latest());
            var current=client.exchange(call("frame").withPlay(Play.request(null,0))).play();
            assertEquals(0,current.base());
            assertNull(current.result());
            assertEquals(Set.of(item),current.frame().inventory());
            assertTrue(earlier.play().sequence()>current.sequence());
            replay(client,earlier);
            assertEquals("signedOut",client.exchange(call("logout")).operation());
        }
    }

    /** Create an empty command for the next operation.
     * @param action account operation
     * @return request without credentials */
    private static AccountPacket call(String action) { return AccountPacket.command(0,action,"","","",""); }

    /** Encode the reconstructed earlier response in its former scope. The listener must
     * discard the envelope before decoding its body. Hold other deliveries during this check.
     * @param client live listener after travel
     * @param earlier reconstructed reply carrying the original receipt from the first visit */
    private static void replay(ClientTransport client,AccountPacket earlier) {
        var old=new Wire.Scope(1,1).message(Wire.Kind.RESPONSE,0,0,ByteString.copyFrom(earlier.encode()));
        var bytes=old.encode();
        var demand=(WebSocket)Proxy.newProxyInstance(LateReceipt.class.getClassLoader(),new Class<?>[]{WebSocket.class},
                (proxy,method,args)->{
                    assertEquals("request",method.getName());
                    return null;
                });
        synchronized (client) {
            var before=client.statistics();
            var latest=client.feed.latest();
            assertNotNull(latest);
            client.onBinary(demand,ByteBuffer.wrap(bytes),true);
            assertFalse(client.closed());
            assertSame(latest,client.feed.latest());
            assertEquals(before.received()+bytes.length,client.statistics().received());
            assertEquals(before.applied(),client.statistics().applied());
            assertEquals(before.rebuilds(),client.statistics().rebuilds());
        }
    }
}
