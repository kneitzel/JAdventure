package org.jadv.protocol.codec;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.jadv.protocol.EncodingCheck;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Fixed version-three bytes, independent destinations and whole-message boundaries. */
@Tag("JADV-151")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class EncodingTest {
    /** Prepare a filtered view with an anonymous equipment key and private feedback.
     * @param name display label
     * @param x current position
     * @param revision personal revision
     * @return complete personal frame */
    private static Frame sample(String name,double x,long revision) {
        var actor=new Actor(name,x,2,-45,"walk",.2,Set.of("worn-sword"),null,123,-1);
        return new Frame(revision,List.of(actor),Map.of(),Map.of("worn-sword","sword"),
                Set.of(),"walk","Grüße","own-"+revision);
    }

    /** Exercise nested rows and equipment, a receipt, a terrain correction, and a client command.
     * Each collection has at most one element to fix iteration order across JVMs.
     * @return ordered compatibility examples for this version */
    static List<AccountPacket> examples() {
        var reply=AccountPacket.command(1,"frame","","","","");
        var id=new UUID(0,3).toString();
        var result=new InventoryResult("order","take",id,17,200,"Ja",Map.of(id,false),Map.of(id,200));
        var empty=ByteString.EMPTY;
        var layer=new TerrainDelta(0,0,-1,null,-1,ByteString.copyFrom(new byte[]{1,0,'g',0}),
                empty,empty,null,ByteString.copyFrom(new byte[]{2}),empty,empty,empty,empty);
        var change=new Play(null,sample("Ä🌲",.125,7),7,6,List.of("#29"),true,false,129,null,null,
                17L,null,result,layer,null,List.of("old"));
        return List.of(reply.withPlay(Play.request(null,0)),reply.withPlay(change),
                reply.withPlay(Play.request(new Command("move","go","",1.25,2),9).looking(new Point(18,16))),
                reply.withRoster(Roster.command("Ö","human",new UUID(0,2))));
    }

    /** Compare directly with bytes recorded from the previous encoder.
     * @throws IOException on an invalid reference payload */
    @Test void compatible() throws IOException {
        var expected=List.of(
                "080110031a056672616d658a0100",
                "080110031a056672616d658a01ab02b00111c2018d010a056f72646572120474616b651a2430303030303030302d3030"+
                "30302d303030302d303030302d303030303030303030303033201128c80132024a613a2430303030303030302d303030"+
                "302d303030302d303030302d3030303030303030303030334a290a2430303030303030302d303030302d303030302d30"+
                "3030302d30303030303030303030303310c801ca010d080010003a04010067005a010270066807da01036f6c647a0323"+
                "32398001019001810130073a0477616c6b42074772c3bcc39f654a056f776e2d375a130a0a776f726e2d73776f726412"+
                "0573776f726452424a0a776f726e2d73776f72640a06c384f09f8cb2507b580111000000000000c03f19000000000000"+
                "00402100000000008046c02a0477616c6b319a9999999999c93f",
                "080110031a056672616d658a013499010000000000003240a101000000000000304070090a046d6f76651202676f1a00"+
                "21000000000000f43f290000000000000040",
                "080110031a056672616d658201310a02c396120568756d616e1a2430303030303030302d303030302d303030302d3030"+
                "30302d303030303030303030303032");
        var packets=examples();
        assertEquals(expected.size(),packets.size());
        for (int i=0;i<packets.size();i++) {
            var bytes=HexFormat.of().parseHex(expected.get(i));
            assertArrayEquals(bytes,packets.get(i).encode());
            assertEquals(packets.get(i),AccountPacket.decode(bytes,i==1));
        }
    }

    /** Round-trip corrected coordinates, equipment and a long supplementary name.
     * @throws IOException on failed reconstruction */
    @Test void corrections() throws IOException {
        var tx=new Updates();
        var rx=new Updates();
        for (int i=1;i<=5;i++) {
            var frame=sample("🌲".repeat(64),i==4?1.875:i*.125,i);
            var change=tx.send(frame,i,rx.sequence());
            var packet=AccountPacket.command(i,"frame","","","","").withPlay(change);
            var bytes=packet.encode();
            assertEquals(frame,rx.apply(AccountPacket.decode(bytes,true).play()));
            assertArrayEquals(bytes,packet.encode());
        }
    }

    /** Restore the approved appearance across a predicted pose and remove it when sight drops.
     * @throws IOException on invalid encoding or reconstruction
     */
    @Test @Tag("JADV-174") void animalAppearance() throws IOException {
        var sender=new Updates();
        var recipient=new Updates();
        var seen=new Actor("Tier · 41",14,5,45,"run",.2,Set.of(),null,41,0,41,null,"",Map.of(),Map.of(),
                AnimalAppearance.ALPHA);
        var moving=new Actor(seen.name(),14,5,45,"run",.25,Set.of(),null,41,0,41,null,"",Map.of(),Map.of(),
                seen.animal());
        var outline=new Actor("Gestalt · 42",14,5,0,"idle",0,Set.of(),null,42,0);
        long step=0;
        for (var actor:List.of(seen,moving,outline)) {
            var frame=new Frame(++step,List.of(actor),Map.of(),Map.of(),Set.of(),"walk","","");
            var update=sender.send(frame,step,recipient.sequence());
            var wire=AccountPacket.command(step,"frame","","","","").withPlay(update);
            assertEquals(frame,recipient.apply(AccountPacket.decode(wire.encode(),true).play()));
        }
        assertFalse(seen.sameObservation(outline));
        assertThrows(IllegalArgumentException.class,()->new Actor("Gemeinsam",14,5,0,"idle",0,Set.of(),null,
                0,0,42,null,"",Map.of(),Map.of(),AnimalAppearance.ALPHA));
    }

    /** Fill the actor limit and the last byte of a legal personal envelope.
     * @throws IOException on unexpected rejection */
    @Test void boundary() throws IOException {
        var actors=new ArrayList<Actor>();
        for (int i=1;i<=Pieces.ACTORS;i++)
            actors.add(new Actor("A",1,1,1,"idle",0,Set.of(),null,i,0));
        var frame=new Frame(1,actors,Map.of(),Map.of(),Set.of(),"walk","","");
        var play=new Updates().send(frame,1,0);
        var reply=AccountPacket.command(1,"frame","","","","").withPlay(play);
        int padding=Wire.LIMIT-reply.encode().length-4;
        assertTrue(padding>=16384);
        var complete=padded(reply,padding);
        var bytes=complete.encode();
        assertEquals(Wire.LIMIT,bytes.length);
        var decoded=AccountPacket.decode(bytes,true);
        assertEquals(complete,decoded);
        assertEquals(frame,new Updates().apply(decoded.play()));
        assertThrows(IllegalArgumentException.class,()->padded(reply,padding+1).encode());
        assertThrows(IOException.class,()->AccountPacket.decode(Arrays.copyOf(bytes,bytes.length+1),true));
        var part=new Wire(Wire.Kind.BLOCK,3,7,9,1,ByteString.copyFrom(bytes,0,Wire.PART));
        assertEquals(part,Wire.decode(part.encode()));
    }

    /** Extend field eight to a chosen UTF-8 length.
     * @param packet source frame
     * @param length text size in ASCII bytes
     * @return account reply with a known envelope size */
    private static AccountPacket padded(AccountPacket packet,int length) {
        return new AccountPacket(packet.request(),packet.version(),packet.operation(),"","","","","x".repeat(length),
                false,false,false,Roster.EMPTY,packet.play(),null);
    }

    /** Reconstruct the maximum piece count with distinct public and private locations.
     * @throws IOException on invalid encoding */
    @Test void pieces() throws IOException {
        var actors=new ArrayList<Actor>();
        var types=new java.util.LinkedHashMap<String,String>();
        var ground=new java.util.LinkedHashMap<String,Point>();
        var bag=new java.util.LinkedHashSet<String>();
        for (int i=0;i<Pieces.LIMIT;i++) {
            var key="id-"+i;
            types.put(key,"sword");
            if (i<256) bag.add(key);
            else if (i<384) ground.put(key,new Point(i,5));
            else actors.add(new Actor("A",1,1,1,"idle",0,Set.of(key),null,i,0));
        }
        var frame=new Frame(1,actors,ground,types,bag,"walk","","");
        var packet=AccountPacket.command(1,"frame","","","","").withPlay(new Updates().send(frame,1,0));
        assertEquals(frame,new Updates().apply(AccountPacket.decode(packet.encode(),true).play()));
    }

    /** At the request limit the client can send the exact bytes but no extra character.
     * @throws IOException on unexpected rejection */
    @Test void request() throws IOException {
        var exact=AccountPacket.command(1,"login","x".repeat(4082),"","","");
        var bytes=exact.encode();
        assertEquals(4096,bytes.length);
        var request=new Wire(Wire.Kind.REQUEST,1,1,0,0,ByteString.copyFrom(bytes));
        assertEquals(exact,AccountPacket.decode(Wire.decode(request.encode()).body().toByteArray()));
        var large=ByteString.copyFrom(Arrays.copyOf(bytes,bytes.length+1));
        assertThrows(IllegalArgumentException.class,()->new Wire(Wire.Kind.REQUEST,1,1,0,0,large).encode());
    }

    /** Refuse truncated prefixes, declared lengths beyond the packet and inner truncation. */
    @Test void lengths() {
        for (var hex:List.of("8a0180","8a01ffffffff0f","8a010352020a","8a01045a030a01","8a0103ca0103"))
            assertThrows(IOException.class,()->AccountPacket.decode(HexFormat.of().parseHex(hex),true));
        var packet=examples().get(1);
        var bytes=packet.encode();
        assertThrows(IOException.class,()->AccountPacket.decode(Arrays.copyOf(bytes,bytes.length-1),true));
        assertArrayEquals(bytes,packet.encode());
    }

    /** Reject a length whose high bits would be lost during conversion to int.
     * @throws IOException on rejection of a real empty field */
    @Test void overflow() throws IOException {
        var hex=HexFormat.of();
        assertEquals(examples().getFirst(),AccountPacket.decode(hex.parseHex("080110031a056672616d658a0100")));
        for (String data:List.of("080110031a056672616d658a018080808010","8a01063a8080808010",
                "9201060a8080808010","1a8080808010"))
            assertThrows(IOException.class,()->AccountPacket.decode(hex.parseHex(data),true));
        for (String data:List.of("ca018080808010","fa0106108180828010","8202091080808080101a0141"))
            assertThrows(IOException.class,()->Wire.decode(hex.parseHex(data)));
    }

    /** Reject illegal declarations and body sizes on the sending side. */
    @Test void declarations() {
        var empty=ByteString.EMPTY;
        var large=ByteString.copyFrom(new byte[Wire.PART+1]);
        for (var wire:List.of(new Wire(Wire.Kind.START,1,1,9,Wire.LIMIT+1,empty),
                new Wire(Wire.Kind.START,1,1,9,Wire.PART,empty),
                new Wire(Wire.Kind.BLOCK,1,1,9,0,empty),
                new Wire(Wire.Kind.BLOCK,1,1,9,8,ByteString.copyFromUtf8("a")),
                new Wire(Wire.Kind.HELLO,0,0,0,0,large),new Wire(Wire.Kind.READY,0,0,0,0,large)))
            assertThrows(IllegalArgumentException.class,wire::encode);
    }

    /** Check fragment ownership after completion, cancellation and excessive input.
     * @throws IOException on an unexpected rejection */
    @Test void fragments() throws IOException {
        var reader=new Wire.Fragments();
        var original=examples().get(1).encode();
        var input=java.nio.ByteBuffer.allocateDirect(original.length);
        input.put(original).flip();
        assertNull(reader.append(input.slice(0,128),false));
        assertNull(reader.append(input.slice(128,1),false));
        var packet=reader.append(input.slice(129,original.length-129),true);
        assertArrayEquals(original,packet);
        assertNull(reader.append(input.duplicate(),false));
        reader.clear();
        assertArrayEquals(new byte[]{1},reader.append(java.nio.ByteBuffer.wrap(new byte[]{1}),true));
        assertNull(reader.append(java.nio.ByteBuffer.allocate(Wire.LIMIT),false));
        assertThrows(IOException.class,()->reader.append(input.duplicate(),true));
        assertArrayEquals(original,reader.append(input,true));
        assertArrayEquals(original,packet);
    }

    /** Exercise each complete measurement input and reject failed reconstructions.
     * @throws IOException on invalid encoding */
    @Test void fixtures() throws IOException {
        for (String scenario:EncodingCheck.SCENARIOS) {
            var packet=EncodingCheck.input(scenario,0);
            var decoded=AccountPacket.decode(packet.encode(),true);
            assertEquals(packet,decoded);
            assertEquals(packet.play().frame(),new Updates().apply(decoded.play()));
        }
    }

    /** Many senders keep private payloads even when a neighbour discards its output.
     * @throws Exception on failed parallel comparison */
    @Test void independent() throws Exception {
        try (var workers=Executors.newVirtualThreadPerTaskExecutor()) {
            var sent=new ArrayList<java.util.concurrent.Future<byte[]>>();
            for (int i=0;i<32;i++) {
                int guest=i;
                sent.add(workers.submit(()->{
                    var frame=sample("Besuch "+guest,1,1);
                    var reply=AccountPacket.command(guest,"frame","","","","").withPlay(new Updates().send(frame,1,0));
                    var saved=reply.encode();
                    for (int round=0;round<100;round++) {
                        var abandoned=reply.encode();
                        Arrays.fill(abandoned,(byte)0);
                        assertEquals(reply,AccountPacket.decode(saved,true));
                    }
                    return saved;
                }));
            }
            for (int i=0;i<sent.size();i++) {
                var reply=AccountPacket.decode(sent.get(i).get(),true);
                assertEquals(i,reply.request());
                assertEquals("Besuch "+i,reply.play().frame().actors().getFirst().name());
            }
        }
    }
}
