package org.jadv.protocol.connection;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;

import static org.junit.jupiter.api.Assertions.*;

/** Pause the real client handshake after the public target probe and before the fare. */
public final class DelayedDeparture implements AutoCloseable {
    /** Source connection with the ordinary account transport. */
    private final ClientTransport source;
    /** Original request and held response without any persistence or logging. */
    private final AccountPacket departure;

    /** Authenticate a synthetic visitor and obtain the target reply.
     * @param address isolated meadow listener
     * @param hero visitor already at the gate
     * @throws IOException on an incomplete handshake */
    public DelayedDeparture(URI address,UUID hero) throws IOException {
        source=new ClientTransport(address,false);
        try {
            assertEquals("ready",source.exchange(AccountPacket.command(0,"hello","","","","")).operation());
            assertEquals("account",source.exchange(AccountPacket.command(0,"login","Walker","walker-test-only","","")).operation());
            assertEquals("roster",source.exchange(AccountPacket.command(0,"enter","","","","")
                    .withRoster(Roster.command("","",hero))).operation());
            var trip=Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero);
            var route=source.exchange(new AccountPacket(0,AccountPacket.VERSION,"prepareTrip","","","","","1",
                    false,false,false,trip,null,null));
            assertEquals("route",route.operation(),route.message());
            try (var target=new AccountConnection(URI.create(route.message()))) {
                assertEquals("ready",target.send("hello").operation());
                var probe=target.send("probe","","","",route.token());
                assertEquals("reachable",probe.operation());
                departure=new AccountPacket(0,AccountPacket.VERSION,"depart","","","",probe.token(),"1",
                        false,false,false,trip,null,null);
            }
        } catch (IOException | RuntimeException | Error failure) {
            source.close();
            throw failure;
        }
    }

    /** Submit the held response while the original seat deadline is still open.
     * @throws IOException on unexpected loss of the source */
    public void reject() throws IOException {
        assertEquals("error",source.exchange(departure).operation());
        assertEquals("frame",source.exchange(AccountPacket.command(0,"frame","","","","")
                .withPlay(Play.request(null,0))).operation());
        assertEquals("signedOut",source.exchange(AccountPacket.command(0,"logout","","","","")).operation());
    }

    @Override public void close() { source.close(); }
}
