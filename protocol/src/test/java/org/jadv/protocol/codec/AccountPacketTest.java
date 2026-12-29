package org.jadv.protocol.codec;

import java.io.IOException;
import java.net.URI;
import java.util.HexFormat;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.sync.Updates;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Stable bytes for compatibility with the independent protoc encoder. */
@Tag("JADV-42")
final class AccountPacketTest {
    /** Created by JUnit. */
    AccountPacketTest() {}

    /** JADV-69 · P64. Reject malformed or insecure endpoints before connecting. */
    @Test @Tag("JADV-69")
    void endpoints() {
        for (String endpoint:java.util.List.of("ws://localhost:1","ws://[::1]:65535/","wss://example.invalid")) {
            assertEquals(URI.create(endpoint),AccountConnection.endpoint(" "+endpoint+" "));
        }
        for (String input:java.util.List.of("broken","ws://localhost:0","ws://localhost:65536","ws://localhost:",
                "ws://example.invalid","wss://user:secret@example.invalid","wss://bad host","wss://localhost/?secret")) {
            var failure=assertThrows(IllegalArgumentException.class,()->AccountConnection.endpoint(input));
            assertFalse(failure.getMessage().contains(input));
            assertNull(failure.getCause());
        }
    }

    /**
     * Checks handshake bytes, bounded parsing and the cleartext boundary.
     * @throws IOException if a valid fixture cannot be read
     */
    @Test
    void contract() throws IOException {
        var hello = AccountPacket.command(1,"hello","","","","");
        byte[] fixture = HexFormat.of().parseHex("080110031a0568656c6c6f");
        assertArrayEquals(fixture,hello.encode());
        assertEquals(hello,AccountPacket.decode(fixture));
        assertEquals(hello,AccountPacket.decode(HexFormat.of().parseHex("080110031a0568656c6c6f6001")));
        assertThrows(IOException.class, () -> AccountPacket.decode(new byte[]{8,1,8,2}));
        assertThrows(IOException.class, () -> AccountPacket.decode(new byte[]{26,1,-1}));
        assertThrows(IOException.class, () -> AccountPacket.decode(new byte[4097]));
        assertThrows(IllegalArgumentException.class, () -> new AccountConnection(URI.create("ws://example.invalid")));
        assertFalse(AccountPacket.command(1,"login","name","secret","","").toString().contains("secret"));
    }

    /** Reconstruct the two explicitly distinguished hand items on one identified actor.
     * @throws IOException on invalid response encoding
     */
    @Test @Tag("JADV-168") void equipmentSlots() throws IOException {
        var binds = java.util.Map.of("main", "worn-dagger-main", "off", "worn-dagger-off");
        var actor = new Actor("Mira", 1, 1, 0, "idle", 0, java.util.Set.copyOf(binds.values()), null,
                1, 0, 1, BodyForm.HUMAN_FEMALE, "rogue", binds);
        var frame = new Frame(1, java.util.List.of(actor), java.util.Map.of(), java.util.Map.of(),
                java.util.Set.of(), "walk", "", "");
        var release = new Updates().send(frame, 1, 0);
        assertEquals(binds, Play.decode(release.encode(), true).frame().actors().getFirst().slots());
        assertThrows(IllegalArgumentException.class, () -> new Actor("Mira", 1, 1, 0, "idle", 0,
                java.util.Set.of(), null, 1, 0, 1, BodyForm.HUMAN_FEMALE, "rogue", binds));
    }

    /** Keep distinct item grades with the already authorised pair, including unchanged deltas.
     * @throws IOException if a confirmed response is invalid
     */
    @Test @Tag("JADV-170") void equipmentGrades() throws IOException {
        var slots = java.util.Map.of("main", "dagger-a", "off", "dagger-b");
        var grades = java.util.Map.of("dagger-a", ItemGrade.EPIC, "dagger-b", ItemGrade.POOR);
        var actor = new Actor("Mira", 1, 1, 0, "idle", 0, java.util.Set.copyOf(slots.values()), null,
                1, 0, 1, BodyForm.HUMAN_FEMALE, "rogue", slots, grades);
        var types = java.util.Map.of("dagger-a", "dagger", "dagger-b", "dagger");
        var frame = new Frame(1, java.util.List.of(actor), java.util.Map.of(), types,
                java.util.Set.of(), "walk", "", "");
        var tx = new Updates();
        var rx = new Updates();
        assertEquals(grades, rx.apply(Play.decode(tx.send(frame, 1, 0).encode(), true)).actors().getFirst().gearGrades());
        assertEquals(grades, rx.apply(Play.decode(tx.send(frame, 2, rx.sequence()).encode(), true)).actors().getFirst().gearGrades());
    }

    /** Optional body forms round-trip without changing legacy creation bytes.
     * @throws IOException if a valid fixture cannot be read
     */
    @Test @Tag("JADV-166") void forms() throws IOException {
        var explicit = Roster.command("Mira", "orc", null).choose("mage").withForm(BodyForm.ORC_FEMALE);
        assertEquals(explicit, Roster.decode(explicit.encode()));
        var badKey = new byte[] {74, 3, 'b', 'a', 'd'};
        assertThrows(IOException.class, () -> Roster.decode(badKey));
        var mismatch = new Hero(java.util.UUID.randomUUID(), "Mira", "human", "mage", BodyForm.ORC_FEMALE);
        var roster = new Roster("", "", null, java.util.List.of(mismatch), java.util.List.of(), "");
        assertThrows(IOException.class, () -> Roster.decode(roster.encode()));
    }

    /**
     * Checks a protoc fixture and duplicate character fields.
     * @throws IOException if a valid fixture cannot be read
     */
    @Test
    void creation() throws IOException {
        var request = AccountPacket.command(2,"create","","","","").withRoster(Roster.command("Luna","human",null));
        var hex = HexFormat.of();
        String fixture = "080210031a0663726561746582010d0a044c756e61120568756d616e";
        assertEquals(fixture,hex.formatHex(request.encode()));
        assertEquals(request,AccountPacket.decode(hex.parseHex(fixture)));
        assertEquals(5,Roster.decode(new byte[0]).limit());
        var roster=new Roster("","",null,java.util.List.of(new Hero(java.util.UUID.randomUUID(),"Luna","human")),
                java.util.List.of(),"","",5);
        assertTrue(hex.formatHex(roster.encode()).startsWith("4005"));
        assertEquals(roster,Roster.decode(roster.encode()));
        var playable=new Roster("","",null,java.util.List.of(),
                java.util.List.of(new Race("human","Mensch","",180,43,100,100,"human",true)),"","",5);
        var wire=playable.encode();
        assertEquals(1,wire[wire.length-1]);
        wire[wire.length-1]=2;
        assertEquals(playable,Roster.decode(wire));
        assertThrows(IOException.class, () -> AccountPacket.decode(hex.parseHex(fixture+"820100")));
        assertThrows(IOException.class, () -> Roster.decode(hex.parseHex("0a01410a0142")));
        assertThrows(IOException.class, () -> Roster.decode(hex.parseHex("1a0130")));
    }
}
