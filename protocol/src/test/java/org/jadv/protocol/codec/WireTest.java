package org.jadv.protocol.codec;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.connection.Capacity;
import org.jadv.protocol.connection.Heartbeat;
import org.jadv.protocol.connection.Transfers;
import org.jadv.protocol.connection.ViewFeed;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.sync.ViewWindow;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.codec.Wire.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Direction, negotiation, bounded assembly and recipient-only resynchronisation. */
@Tag("JADV-137") @Tag("JADV-42") @Tag("JADV-51")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class WireTest {
    /** Build an untrusted greeting for negotiation checks.
     * @param hex selected greeting bytes
     * @return test request with exact features */
    private static Wire hello(String hex) {
        return new Wire(HELLO,0,0,0,0,ByteString.copyFrom(HexFormat.of().parseHex(hex)));
    }

    /** Verify capability agreement and reject incompatible or ambiguous input.
     * @throws IOException on an incompatible valid handshake */
    @Test void negotiation() throws IOException {
        var greeting=Wire.greeting(false,true,false);
        assertEquals("aa01060803103f183f",HexFormat.of().formatHex(greeting.encode()));
        assertEquals(greeting,Wire.decode(greeting.encode()));
        assertTrue(greeting.agree().push());
        assertFalse(Wire.greeting(true,false,true).agree().push());
        assertTrue(Wire.greeting(true,false,true).agree().registrations());
        assertTrue(hello("0803103f187f6001").agree().push());
        for (String invalid:List.of("0801100f180f","0802100f180f","0803100f181f","0803101f183f","0803107f187f",
                "0803101f180f","08031000181f","08030803101f181f"))
            assertThrows(IOException.class,()->hello(invalid).agree());
        assertThrows(IOException.class,()->Wire.decode(AccountPacket.command(1,"hello","","","","").encode()));
        assertThrows(IOException.class,()->Wire.decode(HexFormat.of().parseHex("aa0100b20100")));
        assertThrows(IOException.class,()->Wire.decode(new byte[Wire.LIMIT+1]));
        var large=ByteString.copyFrom(new byte[Wire.PART+1]);
        assertThrows(IllegalArgumentException.class,()->new Wire(RESPONSE,1,1,0,0,large).encode());
        assertThrows(IllegalArgumentException.class,()->new Wire(BLOCK,1,1,0,0,large).encode());
    }

    /** Return permission is a server response and relocation advances the controlling visit.
     * @throws IOException on invalid encoding */
    @Test @Tag("JADV-158") void privateReturn() throws IOException {
        var frame=new Frame(1,List.of(),Map.of(),Map.of(),Set.of(),"walk","","");
        var view=new Updates().send(frame,1,0).returnEnabled(true);
        assertTrue(Play.decode(view.encode(),true).returnEnabled());
        assertFalse(Play.decode(view.returnEnabled(false).encode(),true).returnEnabled());
        assertThrows(IOException.class,()->Play.decode(Protobuf.encode(out->out.writeBool(28,true)),false));
        var old=new Wire.Scope(3,5);
        var successor=old.next(Wire.Loss.RELOCATION.travel());
        var reset=Wire.decode(successor.control(WITHDRAW,Wire.Loss.RELOCATION.getCode()).encode());
        assertEquals(new Wire.Scope(4,1),reset.scope());
        assertEquals(Wire.Loss.RELOCATION,Wire.Loss.from(reset.value()));
    }

    /** Round-trip a transfer message through its binary form.
     * @param kind start or data
     * @param number declared length or block number
     * @param bytes part contents
     * @return validated transfer
     * @throws IOException on invalid input */
    private static Wire part(Wire.Kind kind,int number,byte[] bytes) throws IOException {
        return Wire.decode(new Wire(kind,1,1,9,number,ByteString.copyFrom(bytes)).encode());
    }

    /** Reject incomplete or expired transfers and release their reservations.
     * @throws IOException on valid assembly failure */
    @Test void completeOnly() throws IOException {
        var quota=new Capacity();
        var original=AccountPacket.command(9,"resource","","","","").special(Wizard.data("bytes","x".repeat(90_000)));
        var bytes=original.encode();
        var start=part(START,bytes.length,new byte[0]);
        var end=Wire.control(FINISH,1,1,9);
        try (var transfers=new Transfers(quota)) {
            assertNull(transfers.read(start,0));
            assertEquals(bytes.length,quota.bytes());
            for (int i=0;i<bytes.length;i+=Wire.PART)
                assertNull(transfers.read(part(BLOCK,i/Wire.PART,
                        java.util.Arrays.copyOfRange(bytes,i,Math.min(bytes.length,i+Wire.PART))),1));
            assertEquals(original,transfers.read(end,2));
            assertEquals(0,quota.bytes());
            for (var bad:List.of(start,end,part(BLOCK,1,new byte[Wire.PART]),part(BLOCK,0,new byte[12]))) {
                transfers.read(start,0);
                assertThrows(IOException.class,()->transfers.read(bad,1));
                assertEquals(0,quota.bytes());
            }
            transfers.read(start,0);
            assertThrows(IOException.class,()->transfers.check(5_000_000_000L));
            assertEquals(0,quota.bytes());
            for (int i=1;i<=4;i++) transfers.read(new Wire(START,1,1,i,bytes.length,ByteString.EMPTY),0);
            assertThrows(IOException.class,()->transfers.read(start,0));
            assertEquals(0,quota.bytes());
            transfers.read(start,0);
        }
        assertEquals(0,quota.bytes());
    }

    /** Proto3 omits default transfer and block numbers outside a oneof.
     * @throws IOException on a valid block for the autonomous view */
    @Test void implicitZeros() throws IOException {
        var block=Wire.decode(HexFormat.of().parseHex("8202031a0141"));
        assertEquals(BLOCK,block.kind());
        assertEquals(0,block.value());
        assertEquals(0,block.number());
        assertEquals("A",block.body().toStringUtf8());
        var start=Wire.decode(HexFormat.of().parseHex("fa010410818002"));
        assertEquals(START,start.kind());
        assertEquals(0,start.value());
        assertEquals(32769,start.number());
    }

    /** A view withdrawal cannot reissue group coordinates or remove unrelated private chat. */
    @Test void messages() {
        var whisper=Wizard.data("channel","WHISPER","body","Post");
        var team=Wizard.data("channel","GROUP","body","Ziel");
        var packet=AccountPacket.command(8,"social","","","","").special(Wizard.data(
                "messages",List.of(whisper,team),"logging","","members",List.of(Wizard.data("x",17,"y",15)),
                "symbol","Marker"));
        var refresh=packet.messagesOnly(false).special();
        assertTrue(Wizard.rows(refresh,"members").isEmpty());
        assertTrue(Wizard.text(refresh,"symbol").isEmpty());
        assertEquals(List.of(whisper,team),Wizard.rows(refresh,"messages"));
        assertEquals(List.of(whisper),Wizard.rows(packet.messagesOnly(true).special(),"messages"));
    }

    /** Normal pressure leaves control room. Every return is idempotent. */
    @Test void pressure() {
        var quota=new Capacity();
        var slots=new ArrayList<Capacity.Reservation>();
        try {
            for (int i=0;i<48;i++) slots.add(java.util.Objects.requireNonNull(quota.take(10,false)));
            assertNull(quota.take(1,false));
            slots.add(java.util.Objects.requireNonNull(quota.take(128,true)));
            slots.getFirst().close();
        } finally { slots.forEach(Capacity.Reservation::close); }
        assertEquals(0,quota.bytes());
        slots.clear();
        try {
            for (int i=0;i<6;i++) slots.add(java.util.Objects.requireNonNull(quota.take(Wire.LIMIT,false)));
            assertNull(quota.take(1,false));
            slots.add(java.util.Objects.requireNonNull(quota.take(Wire.LIMIT,true)));
        } finally { slots.forEach(Capacity.Reservation::close); }
        assertEquals(0,quota.bytes());
    }

    /** A cumulative acknowledgement can release only a contiguous, already sent prefix. */
    @Test void credit() {
        var window=new ViewWindow();
        var cursor=new Updates();
        for (int i=1;i<=40;i++) {
            window.sent(cursor.send(view(i),i,i-1),100,0);
            assertTrue(window.applied(i));
        }
        for (int i=41;i<=44;i++) window.sent(cursor.send(view(i),i,i-1),100,1);
        assertTrue(window.full(1));
        assertThrows(IllegalStateException.class,()->window.sent(cursor.fork().send(view(45),45,44),100,2));
        assertFalse(window.applied(45));
        assertTrue(window.applied(42));
        assertFalse(window.applied(41));
        assertEquals(2,window.outstanding());
        assertTrue(window.expired(2_000_000_001L));
        window.invalidate();
        assertFalse(window.applied(44));
        window.sent(cursor.send(view(45),45,0),Wire.LIMIT,4);
        window.sent(cursor.send(view(46),46,45),Wire.LIMIT,4);
        assertTrue(window.full(1));
    }

    /** Build an increasing synthetic projection.
     * @param step simulated time
     * @return stationary projection with only a changing animation clock */
    private static Frame view(int step) {
        var actor=new Actor("Arno",17,15,0,"idle",step/20.0,Set.of(),null);
        return new Frame(step,List.of(actor),Map.of(),Map.of(),Set.of(),"walk","","");
    }

    /** Wrap a private projection as an unsolicited view.
     * @param projection next private delta
     * @return typed automatic response */
    private static AccountPacket push(Play projection) {
        return AccountPacket.command(0,"frame","","","","").withPlay(projection.inventory(2L,null,null));
    }

    /** Build a social response containing both location and independent chat.
     * @return test group packet */
    private static AccountPacket locations() {
        return AccountPacket.command(11,"social","","","","").special(Wizard.data(
                "members",List.of(Wizard.data("x",17)),"logging","",
                "messages",List.of(Wizard.data("channel","GROUP","body","Post"))));
    }

    /** Exercise a missing delta and reject a stale replacement.
     * @throws IOException on rejected valid view */
    @Test void lostBase() throws IOException {
        var sender=new Updates();
        var visitor=new ViewFeed();
        var other=new ViewFeed();
        var initial=push(sender.send(view(1),1,0));
        assertNotNull(visitor.apply(initial));
        assertNotNull(other.apply(initial));
        var candidate=sender.fork();
        assertFalse(sender.changed(candidate.send(view(2),2,1)));
        assertEquals(1,sender.sequence());
        sender.send(view(2),2,1);
        var third=push(sender.send(view(3),3,2));
        var group=locations();
        assertSame(group,visitor.group(group));
        assertEquals(11,visitor.social());
        assertNull(visitor.apply(third));
        assertEquals(0,visitor.social());
        var hidden=visitor.group(group).special();
        assertTrue(Wizard.rows(hidden,"members").isEmpty());
        assertEquals("Post",Wizard.text(Wizard.rows(hidden,"messages").getFirst(),"body"));
        assertEquals(0,visitor.social());
        assertNull(visitor.latest());
        assertEquals(1,other.latest().play().sequence());
        assertThrows(IOException.class,()->visitor.apply(initial));
        sender.invalidate();
        var baseline=push(sender.send(view(4),4,3));
        assertEquals(0,baseline.play().base());
        visitor.clear(false,true);
        assertTrue(Wizard.rows(visitor.group(group).special(),"members").isEmpty());
        assertEquals(4,visitor.apply(baseline).play().sequence());
        assertSame(group,visitor.group(group));
        visitor.clear(false,true);
        assertNull(visitor.latest());
        visitor.clear(true,true);
        assertEquals(1,visitor.apply(initial).play().sequence());
    }

    /** An old callback cannot restore a revoked view even when its successor is already queued. */
    @Test @Tag("JADV-147") void delayedPull() {
        var sender=new Updates();
        var visitor=new ViewFeed();
        var initial=sender.send(view(1),1,0);
        visitor.received(initial);
        assertTrue(visitor.permits(initial));
        var group=locations();
        assertSame(group,visitor.group(group));
        visitor.lost();
        assertEquals(0,visitor.social());
        var hidden=visitor.group(group).special();
        assertTrue(Wizard.rows(hidden,"members").isEmpty());
        assertEquals("Post",Wizard.text(Wizard.rows(hidden,"messages").getFirst(),"body"));
        assertFalse(visitor.permits(initial));
        var delta=sender.send(view(2),2,1);
        visitor.received(delta);
        assertFalse(visitor.permits(delta));
        var fresh=sender.send(view(3),3,0);
        visitor.received(fresh);
        assertTrue(Wizard.rows(visitor.group(group).special(),"members").isEmpty());
        assertFalse(visitor.confirm(initial));
        assertEquals(0,visitor.social());
        assertTrue(visitor.confirm(fresh));
        assertSame(group,visitor.group(group));
        assertTrue(visitor.permits(fresh));
        assertFalse(visitor.permits(initial));
    }

    /** Idle challenges and liveness are independent of delivery acknowledgement. */
    @Test void idle() {
        var clock=new Heartbeat(0);
        assertEquals(0,clock.check(4_999_999_999L));
        long ping=clock.check(5_000_000_000L);
        assertTrue(ping>0);
        clock.heard(6_000_000_000L,ping+1);
        assertEquals(0,clock.check(14_999_999_999L));
        assertEquals(-1,clock.check(15_000_000_000L));
        clock.heard(15_000_000_000L,ping);
        assertEquals(0,clock.check(19_999_999_999L));
        assertTrue(clock.check(20_000_000_000L)>ping);
    }

    /** Only contiguous releases with monotonic public and private versions consume credit. */
    @Test @Tag("JADV-150") void ledger() {
        var window=new ViewWindow();
        var writer=new Updates();
        window.sent(writer.send(view(1),5,0).inventory(8L,null,null),70,0);
        assertThrows(IllegalStateException.class,()->window.sent(writer.fork().send(view(2),4,1).inventory(8L,null,null),1,0));
        assertThrows(IllegalStateException.class,()->window.sent(writer.fork().send(view(0),5,1).inventory(8L,null,null),1,0));
        assertThrows(IllegalStateException.class,()->window.sent(writer.fork().send(view(2),5,1).inventory(7L,null,null),1,0));
        assertEquals(70,window.bytes());
        window.invalidate();
        assertThrows(IllegalStateException.class,()->window.sent(writer.fork().send(view(2),6,1).inventory(8L,null,null),1,0));
        assertEquals(0,window.outstanding());
        window.sent(writer.send(view(2),6,0).inventory(8L,null,null),50,1);
        assertTrue(window.applied(2));
        assertEquals(0,window.bytes());
    }
}
