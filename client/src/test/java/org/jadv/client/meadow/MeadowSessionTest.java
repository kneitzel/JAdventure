package org.jadv.client.meadow;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.jadv.client.session.Commands;
import org.jadv.client.session.facade.WorldVisit;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.Message;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise the production JSON transport against a disposable loopback peer. */
@Tag("JADV-06")
@Timeout(15)
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class MeadowSessionTest {
    /** One save per test, separate from the user's profiles. */
    @TempDir Path home;

    /** Keep server commands, admission and private status on the single selected connection.
     * @throws Exception on loopback or simulation failure
     */
    @Test @Tag("JADV-09") @Tag("JADV-20") void play() throws Exception {
        try (var zone = MeadowProjectionTest.zone(home); var session = new MeadowSession("Robin");
             var peer = connect(session)) {
            zone.join("Robin");
            zone.join("Mira");
            send(peer, new Message(zone.welcome("Robin"), null, null));
            await(session, () -> session.welcome() != null);
            assertNull(session.world());
            assertFalse(session.play(Commands.action("block", null)));
            zone.tick();
            send(peer, new Message(null, zone.view("Robin"), null));
            await(session, () -> session.world() != null);
            assertEquals("2 von 2 online", session.status());
            assertEquals("Robin", WorldVisit.self(session.hero(), session.world()).name());
            assertFalse(session.play(Commands.action("sprint", null)));
            assertFalse(session.play(Commands.action("attack", "1")));
            assertFalse(session.play(Commands.action("take", "nicht-gueltig")));
            assertFalse(session.play(new Command("move", "m", null, Double.NaN, 0)));
            var move = new Command("move", "move-1", "", 22, 10);
            assertTrue(session.play(move));
            assertEquals(move, read(peer));
            zone.command("Robin", move);
            zone.tick();
            send(peer, new Message(null, zone.view("Robin"), null));
            await(session, () -> move.requestId().equals(session.world().frame().replyId()));
            assertEquals("Ziel nicht erreichbar · 2 von 2 online", session.status());
            String shield = session.world().frame().ground().keySet().iterator().next();
            for (var operation : List.of("walk", "run", "attack", "block", "take", "equip", "unequip")) {
                var item = switch (operation) {
                    case "take", "equip", "unequip" -> shield;
                    default -> null;
                };
                var request = Commands.action(operation, item);
                assertTrue(session.play(request));
                assertEquals(request, read(peer));
            }
            send(peer, new Message(zone.welcome("Robin"), null, null));
            await(session, session::failed);
            assertNull(session.world());
            assertNull(session.welcome());
            assertFalse(session.play(move));
        }
    }

    /** Preserve the first rejection even when the server closes directly afterwards.
     * @throws Exception on loopback failure
     */
    @Test void duplicate() throws Exception {
        try (var session = new MeadowSession("Mira")) {
            try (var peer = connect(session)) {
                send(peer, new Message(null, null, "Mira ist bereits angemeldet."));
            }
            await(session, session::failed);
            assertEquals("Mira ist bereits angemeldet.", session.status());
            assertNull(session.world());
            assertNull(session.welcome());
        }
    }

    /** Unknown profiles, credentials and late callbacks cannot grant admission.
     * @throws Exception on loopback failure
     */
    @Test void departure() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new MeadowSession("Anna"));
        try (var invalid = new MeadowSession("Robin")) {
            invalid.connect("ws://Geheim@127.0.0.1");
            invalid.tick();
            assertTrue(invalid.failed());
            assertFalse(invalid.status().contains("Geheim"));
        }
        try (var session = new MeadowSession("Robin"); var peer = connect(session)) {
            send(peer, new Message(null, null, "Robin ist bereits angemeldet."));
            session.close();
            session.tick();
            assertFalse(session.failed());
            assertNull(session.world());
            assertThrows(IllegalStateException.class, () -> session.connect("ws://127.0.0.1"));
        }
    }

    /** Advance only the game thread while asynchronous socket events arrive.
     * @param session current connection
     * @param complete desired visible state
     * @throws InterruptedException on test timeout
     */
    private static void await(MeadowSession session, BooleanSupplier complete) throws InterruptedException {
        while (!complete.getAsBoolean()) {
            if (session.failed()) fail(session.status());
            Thread.sleep(2);
            session.tick();
        }
    }

    /** Accept one JDK client on a fresh port and verify its local profile path.
     * @param session client being tested
     * @return upgraded socket
     * @throws Exception on invalid handshake or transport failure
     */
    private static Socket connect(MeadowSession session) throws Exception {
        try (var listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            listener.setSoTimeout(5000);
            session.connect("ws://127.0.0.1:" + listener.getLocalPort());
            var socket = listener.accept();
            try {
                socket.setSoTimeout(5000);
                var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), US_ASCII));
                assertEquals("GET /play/" + session.hero().name() + " HTTP/1.1", input.readLine());
                String key = null;
                for (String line; !(line = input.readLine()).isEmpty();) {
                    if (line.startsWith("Sec-WebSocket-Key:")) key = line.substring(line.indexOf(':') + 1).strip();
                }
                assertNotNull(key);
                var digest = MessageDigest.getInstance("SHA-1");
                var value = digest.digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(US_ASCII));
                String handshake = "HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n"
                        + "Sec-WebSocket-Accept: " + Base64.getEncoder().encodeToString(value) + "\r\n\r\n";
                socket.getOutputStream().write(handshake.getBytes(US_ASCII));
                return socket;
            } catch (Exception | AssertionError failure) {
                socket.close();
                throw failure;
            }
        }
    }

    /** Transmit one short unmasked JSON envelope.
     * @param peer upgraded server endpoint
     * @param message response
     * @throws IOException on write failure
     */
    private static void send(Socket peer, Message message) throws IOException {
        var out = new DataOutputStream(peer.getOutputStream());
        var bytes = Game.JSON.writeValueAsBytes(message);
        assertTrue(bytes.length <= 65535);
        out.writeByte(0x81);
        if (bytes.length < 126) out.writeByte(bytes.length);
        else {
            out.writeByte(126);
            out.writeShort(bytes.length);
        }
        out.write(bytes);
    }

    /** Decode one masked text command from the game.
     * @param peer upgraded server endpoint
     * @return local intention
     * @throws IOException on transport or JSON failure
     */
    private static Command read(Socket peer) throws IOException {
        var input = new DataInputStream(peer.getInputStream());
        assertEquals(0x81, input.readUnsignedByte());
        int header = input.readUnsignedByte();
        assertTrue(header >= 128 && header < 255);
        int size = header == 254 ? input.readUnsignedShort() : header - 128;
        var mask = input.readNBytes(4);
        var bytes = input.readNBytes(size);
        for (int i = 0; i < size; i++) bytes[i] ^= mask[i % 4];
        return Game.JSON.readValue(bytes, Command.class);
    }
}
