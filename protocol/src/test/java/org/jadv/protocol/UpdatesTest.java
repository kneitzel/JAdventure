package org.jadv.protocol;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Per-recipient change stream, including missed and repeated packets. */
@Tag("JADV-51")
final class UpdatesTest {
    /** @throws IOException if a retired target cannot be represented */
    @Test @Tag("JADV-77")
    void mergedReceipt() throws IOException {
        var old=java.util.UUID.randomUUID().toString();
        var target=java.util.UUID.randomUUID().toString();
        var result=new InventoryResult("fill","take",old,1,1000,"Aufgenommen",Map.of(target,false),Map.of(target,20));
        assertEquals(result,InventoryResult.decode(result.encode()));
        var ammo=new InventoryResult("fill","take",old,1,1000,"Aufgenommen",Map.of(target,true),Map.of(target,40));
        assertEquals(ammo,InventoryResult.decode(ammo.encode()));
        assertThrows(IllegalArgumentException.class,()->new InventoryResult("bad","take",target,1,1000,"",
                Map.of(target,true),Map.of(target,40)));
        assertThrows(IllegalArgumentException.class,()->new InventoryResult("fill","take",old,1,1000,"",
                Map.of(target,false),Map.of(old,20)));
        assertThrows(IllegalArgumentException.class,()->new InventoryResult("fill","take",old,1,1000,"",
                Map.of(target,true),Map.of(target,0)));
    }

    /** Created by JUnit. */
    UpdatesTest() {}

    /**
     * @param tick animation time
     * @param carrying whether the bag holds the single sword
     * @return projected fixture
     */
    private Frame sample(int tick,boolean carrying) {
        var actor=new Actor("Arno",17,15,0,"idle",tick/20.0,Set.of(),null,17,-2);
        return new Frame(tick,List.of(actor),Map.of(),carrying ? Map.of("a","sword"):Map.of(),
                carrying ? Set.of("a"):Set.of(),"walk","","");
    }

    /** @throws IOException if a valid update cannot be decoded */
    @Test
    void gap() throws IOException {
        var sender=new Updates();
        var receiver=new Updates();
        var start=sender.send(sample(3,true),3,0);
        assertEquals(sample(3,true),receiver.apply(Play.decode(start.encode(),true)));
        var delta=sender.send(sample(5,true),5,receiver.sequence());
        var actor=sample(5,true).actors().getFirst();
        var duplicate=new Frame(5,List.of(actor,actor),Map.of(),Map.of(),Set.of(),"walk","","");
        assertNull(receiver.apply(new Play(null,duplicate,2,1,List.of(),false,false,5,null,null,null,null,null)));
        assertNull(receiver.apply(new Play(null,sample(5,true),2,1,List.of("Arno"),false,false,5,null,null,null,null,null)));
        assertEquals(1,receiver.sequence());
        assertNull(receiver.apply(new Play(null,sample(5,true),2,1,List.of(),true,false,5,null,null,null,null,null)));
        var ground=new Frame(5,List.of(),Map.of(),Map.of("b","sword"),Set.of(),"walk","","");
        assertNull(receiver.apply(new Play(null,ground,2,1,List.of(),false,true,5,null,null,null,null,null)));
        assertEquals(1,receiver.sequence());
        assertTrue(delta.frame().actors().isEmpty());
        assertFalse(delta.items());
        assertFalse(delta.bag());
        assertTrue(delta.encode().length<start.encode().length);
        assertEquals(sample(5,true),receiver.apply(Play.decode(delta.encode(),true)));
        assertNull(receiver.apply(delta));
        assertNull(receiver.apply(start));
        var skipped=sender.send(sample(7,false),7,receiver.sequence());
        var invalid=sender.send(sample(8,false),8,skipped.sequence());
        assertNull(receiver.apply(invalid));
        assertEquals(2,receiver.sequence());
        var repair=sender.send(sample(9,false),9,receiver.sequence());
        assertEquals(0,repair.base());
        assertEquals(sample(9,false),receiver.apply(Play.decode(repair.encode(),true)));
        assertThrows(IOException.class,() -> Play.decode(delta.encode(),false));
        var added=sender.send(sample(10,true),10,receiver.sequence());
        assertEquals(sample(10,true),receiver.apply(added));
        var empty=sender.send(sample(11,false),11,receiver.sequence());
        assertTrue(empty.bag());
        assertEquals(sample(11,false),receiver.apply(Play.decode(empty.encode(),true)));
    }

    /** @throws IOException if a compatible optional inventory extension fails */
    @Test @Tag("JADV-73")
    void inventoryWire() throws IOException {
        String id = java.util.UUID.randomUUID().toString();
        assertThrows(IllegalArgumentException.class,()->new InventoryResult("key","equip",id,6,1,"",Map.of(id,false)));
        assertThrows(IllegalArgumentException.class,()->new InventoryResult("key","unequip",id,6,1,"",Map.of(id,true)));
        var result = new InventoryResult("key","equip",id,6,12345,"Angelegt",Map.of(id,true));
        var query=Play.request(null,17).inventory(null,"key",null);
        var decoded=Play.decode(query.encode(),false);
        assertEquals(query,decoded);
        assertNull(decoded.intention());
        var input = Play.request(new Command("equip","key",id,0,0),3);
        assertNull(Play.decode(input.encode(), false).inventoryRevision());
        var expected = input.inventory(5L, null, null);
        assertEquals(expected, Play.decode(expected.encode(), false));
        var response = new Updates().send(sample(7,false),7,0).inventory(8L, null, result);
        assertEquals(response, Play.decode(response.encode(),true));
        var extended = new java.io.ByteArrayOutputStream();
        extended.write(response.encode());
        var out = com.google.protobuf.CodedOutputStream.newInstance(extended);
        out.writeString(25,"future");
        out.flush();
        assertEquals(response, Play.decode(extended.toByteArray(),true));
        out.writeUInt64(22,9);
        out.flush();
        assertThrows(IOException.class, () -> Play.decode(extended.toByteArray(),true));
        assertThrows(IOException.class, () -> Play.decode(input.inventory(null,"key",null).encode(),false));
        assertThrows(IOException.class, () -> Play.decode(input.inventory(null,null,result).encode(),false));
        assertThrows(IOException.class, () -> Play.decode(input.inventory(-1L,null,null).encode(),false));
        var many = new java.util.HashMap<>(result.owned());
        for (int i=0; i<256; i++) many.put(new java.util.UUID(0, i).toString(), false);
        assertThrows(IllegalArgumentException.class, () -> new InventoryResult("key","equip",id,6,1,"",many));
    }

    /** Full and incremental views must agree on monotonicity within one visit. */
    @Test void fullRollback() {
        var sender=new Updates();
        var receiver=new Updates();
        var window=new Patch(0,0,"g".repeat(Patch.SIDE*Patch.SIDE));
        receiver.apply(sender.send(sample(10,true),10,0,window));
        var old=sender.send(sample(9,false),11,0,null);
        assertNull(receiver.apply(old));
        assertEquals(1,receiver.sequence());
        assertEquals(window,receiver.terrain());
        assertEquals(sample(10,true),receiver.apply(sender.send(sample(10,true),12,0,window)));
        receiver.clear();
        assertEquals(sample(9,false),receiver.apply(old));
    }

    /** Original callers cannot change the baseline through the equipment set. */
    @Test void isolatedEquipment() {
        var worn=new java.util.HashSet<>(Set.of("sword"));
        var actor=new Actor("Arno",1,1,0,"idle",0,worn,null);
        worn.clear();
        assertEquals(Set.of("sword"),actor.equipped());
        assertThrows(UnsupportedOperationException.class,()->actor.equipped().clear());
    }

    /** Keep command feedback out of the replacement baseline. */
    @Test void correlatedFeedback() {
        var fresh=sample(6,true);
        var prior=new Frame(5,List.of(),Map.of(),Map.of(),Set.of(),"run","blockiert","go");
        var intent=new Command("move","go","",2,3);
        var result=AccountConnection.feedback(fresh,prior,intent);
        assertEquals("go",result.replyId());
        assertEquals("blockiert",result.notice());
        assertEquals(fresh.actors(),result.actors());
        assertEquals(fresh.revision(),result.revision());
        assertEquals("",fresh.replyId());
        assertSame(fresh,AccountConnection.feedback(fresh,prior,null));
        assertSame(fresh,AccountConnection.feedback(fresh,prior,new Command("move","other","",1,1)));
        assertSame(result,AccountConnection.feedback(result,prior,intent));
        var paused=new Frame(6,List.of(),Map.of(),Map.of(),Set.of(),"run","Speicherung unterbrochen.","go");
        assertEquals("blockiert",AccountConnection.feedback(paused,prior,intent).notice());
        var silent=new Frame(5,List.of(),Map.of(),Map.of(),Set.of(),"run","","go");
        assertSame(paused,AccountConnection.feedback(paused,silent,intent));
    }

    /** Validate correlation for both direct and requested receipts.
     * @throws IOException if a matching direct or historical result is rejected */
    @Test @Tag("JADV-73")
    void correlatedReceipt() throws IOException {
        var id=java.util.UUID.randomUUID().toString();
        var other=java.util.UUID.randomUUID().toString();
        var frame=AccountPacket.command(1,"frame","","","","");
        var play=AccountPacket.command(1,"play","","","","");
        for (String action:List.of("take","equip","unequip")) {
            var receipt=new InventoryResult("key",action,id,4,42,"",Map.of(id,action.equals("equip")));
            var reply=frame.withPlay(new Updates().send(sample(5,true),5,0).inventory(4L,null,receipt));
            var replacement=reply.play().inventory(6L,null,null);
            var recovered=AccountConnection.recovered(replacement,receipt);
            var remapped=reply.withPlay(recovered).forRequest(73L);
            assertEquals(73L,remapped.request());
            assertSame(recovered,remapped.play());
            assertEquals(reply.operation(),remapped.operation());
            assertEquals(6L,recovered.inventoryRevision());
            assertEquals(receipt,recovered.result());
            assertEquals(receipt,AccountConnection.recovered(reply.play(),receipt).result());
            var conflict=new InventoryResult("key",action,id,4,43,"",receipt.owned());
            assertThrows(IOException.class,()->AccountConnection.recovered(reply.play(),conflict));
            var intent=Play.request(new Command(action,"key",id,0,0),1);
            AccountConnection.validateReceipt(play.withPlay(intent),reply);
            var nonFrame=AccountPacket.command(1,"signedOut","","","","").withPlay(reply.play());
            assertThrows(IOException.class,()->AccountConnection.validateReceipt(play.withPlay(intent),nonFrame));
            AccountConnection.validateReceipt(frame.withPlay(Play.request(null,0).inventory(null,"key",null)),reply);
            for (var wrong:List.of(new Command(action,"wrong",id,0,0),new Command(action,"key",other,0,0),
                    new Command(action.equals("equip")?"unequip":"equip","key",id,0,0),
                    new Command("move","key","",1,1)))
                assertThrows(IOException.class,()->AccountConnection.validateReceipt(play.withPlay(Play.request(wrong,1)),reply));
            assertThrows(IOException.class,()->AccountConnection.validateReceipt(frame.withPlay(Play.request(null,0)),reply));
            assertThrows(IOException.class,()->AccountConnection.validateReceipt(
                    frame.withPlay(Play.request(null,0).inventory(null,"wrong",null)),reply));
        }
    }

    /** Reject nonfinite coordinates and animation inputs before applying updates. */
    @Test void finiteProjection() {
        for (double bad:new double[]{Double.NaN,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY}) {
            for (int field:new int[]{2,3,4,6,7,8}) {
                var actor=new Actor("Arno",field==2?bad:1,field==3?bad:1,field==4?bad:1,"idle",
                        field==6?bad:1,Set.of(),new Point(field==7?bad:1,field==8?bad:1),17,-2);
                var view=new Frame(1,List.of(actor),Map.of(),Map.of(),Set.of(),"walk","","");
                assertThrows(IOException.class,()->Play.decode(new Updates().send(view,1,0).encode(),true));
            }
            for (var point:List.of(new Point(bad,0),new Point(0,bad))) {
                var view=new Frame(1,List.of(),Map.of("x",point),Map.of("x","sword"),Set.of(),"walk","","");
                assertThrows(IOException.class,()->Play.decode(new Updates().send(view,1,0).encode(),true));
            }
        }
    }

    /** A missing delta patch retains terrain. A missing full patch clears it. */
    @Test void removal() {
        var sender=new Updates();
        var receiver=new Updates();
        var window=new Patch(0,0,"g".repeat(Patch.SIDE*Patch.SIDE));
        receiver.apply(sender.send(sample(3,true),3,0,window));
        var delta=sender.send(sample(4,true),4,receiver.sequence(),window);
        assertNull(delta.patch());
        assertNotNull(receiver.apply(delta));
        assertEquals(window,receiver.terrain());
        var clear=sender.send(sample(5,true),5,receiver.sequence(),null);
        assertEquals(0,clear.base());
        assertNotNull(receiver.apply(clear));
        assertNull(receiver.terrain());
    }
}
