package org.jadv.protocol.sync;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.InventoryResult;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Protobuf;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.connection.ViewFeed;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Per-recipient change stream, including missed and repeated packets. */
@Tag("JADV-51")
final class UpdatesTest {
    /** Resolve a receipt after merging inventory entries.
     * @throws IOException if a retired target cannot be represented */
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
     * Make a snapshot with an optional sword.
     * @param tick animation time
     * @param carrying whether the bag holds the single sword
     * @return projected fixture
     */
    private Frame sample(int tick,boolean carrying) {
        var actor=new Actor("Arno",17,15,0,"idle",tick/20.0,Set.of(),null,17,-2);
        return new Frame(tick,List.of(actor),Map.of(),carrying ? Map.of("a","sword"):Map.of(),
                carrying ? Set.of("a"):Set.of(),"walk","","");
    }

    /** Reject a change of coordinate space before exposing any part of the frame. */
    @Test @Tag("JADV-147")
    void extentChange() {
        var sender=new Updates();
        var receiver=new Updates();
        var window=new Patch(0,0,"w".repeat(9216));
        var smaller=new Patch(0,0,window.cells(),window.memory(),128,256);
        assertNotNull(receiver.apply(sender.send(sample(3,true),3,0,window)));
        assertNull(receiver.apply(sender.send(sample(4,false),4,1,smaller)));
        assertSame(window,receiver.terrain());
        assertEquals(1,receiver.sequence());
        assertNotNull(receiver.apply(sender.send(sample(5,false),5,0,window)));
    }

    /** Reject a gap and accept a fresh baseline.
     * @throws IOException if a valid update cannot be decoded */
    @Test
    void gap() throws IOException {
        var sender=new Updates();
        var receiver=new Updates();
        var start=sender.send(sample(3,true),3,0);
        assertEquals(sample(3,true),receiver.apply(Play.decode(start.encode(),true)));
        var delta=sender.send(sample(5,true),5,receiver.sequence());
        var actor=sample(5,true).actors().getFirst();
        var duplicate=new Frame(5,List.of(actor,actor),Map.of(),Map.of(),Set.of(),"walk","","");
        assertNull(receiver.apply(new Play(null,duplicate,2,1,List.of(),false,false,5,null,null,null,null,null,null,null,List.of())));
        assertNull(receiver.apply(new Play(null,sample(5,true),2,1,List.of("Arno"),false,false,5,null,null,null,null,null,null,null,List.of())));
        assertEquals(1,receiver.sequence());
        assertNull(receiver.apply(new Play(null,sample(5,true),2,1,List.of(),true,false,5,null,null,null,null,null,null,null,List.of())));
        var ground=new Frame(5,List.of(),Map.of(),Map.of("b","sword"),Set.of(),"walk","","");
        assertNull(receiver.apply(new Play(null,ground,2,1,List.of(),false,true,5,null,null,null,null,null,null,null,List.of())));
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

    /** Reconstruct an identified grade, an older row without the field, and a withdrawal.
     * @throws IOException if a valid packet cannot be decoded */
    @Test @Tag("JADV-169")
    void groundGrade() throws IOException {
        var sender=new Updates();
        var receiver=new Updates();
        String id=java.util.UUID.randomUUID().toString();
        String alias="view-17-APPEARANCE";
        var ground=Map.of(id,new Point(17.5,15.5));
        var types=Map.of(id,"sword");
        var released=new Frame(3,List.of(),ground,types,Set.of(),"walk","","",Map.of(),
                Map.of(id,ItemGrade.RARE));
        var legacy=new Frame(4,List.of(),ground,types,Set.of(),"walk","","");
        var shadow=new Frame(7,List.of(),Map.of(alias,ground.get(id)),Map.of(alias,"sword"),Set.of(),"walk","","");
        var full=sender.send(released,3,0);
        assertEquals(released,receiver.apply(Play.decode(full.encode(),true)));
        var without=sender.send(legacy,4,receiver.sequence());
        assertTrue(without.items());
        assertEquals(legacy,receiver.apply(Play.decode(without.encode(),true)));
        var restored=sender.send(new Frame(6,List.of(),ground,types,Set.of(),"walk","","",Map.of(),
                Map.of(id,ItemGrade.RARE)),6,receiver.sequence());
        assertEquals(ItemGrade.RARE,receiver.apply(Play.decode(restored.encode(),true)).groundGrades().get(id));
        var hidden=sender.send(shadow,7,receiver.sequence());
        var revoked=receiver.apply(Play.decode(hidden.encode(),true));
        assertEquals(shadow.ground(),revoked.ground());
        assertTrue(revoked.groundGrades().isEmpty());
        assertThrows(IllegalArgumentException.class,()->new Frame(3,List.of(),shadow.ground(),shadow.types(),
                Set.of(),"walk","","",Map.of(),Map.of(alias,ItemGrade.RARE)));
    }

    /** VisibleItem field 6 accepts exactly one supported grade on an identified ground row.
     * @throws IOException if a valid fixture cannot be decoded */
    @Test @Tag("JADV-169")
    void invalidGroundGrade() throws IOException {
        String id=java.util.UUID.randomUUID().toString();
        assertEquals(ItemGrade.POOR,Play.decode(groundGradeRow(id,true,1),true).frame().groundGrades().get(id));
        assertThrows(IOException.class,()->Play.decode(groundGradeRow(id,true,0),true));
        assertThrows(IOException.class,()->Play.decode(groundGradeRow(id,true,7),true));
        assertThrows(IOException.class,()->Play.decode(groundGradeRow(id,true,0x100000001L),true));
        assertThrows(IOException.class,()->Play.decode(groundGradeRow(id,true,1,1),true));
        assertThrows(IOException.class,()->Play.decode(groundGradeRow(id,false,1),true));
        assertThrows(IOException.class,()->Play.decode(groundGradeRow("view-17-APPEARANCE",true,1),true));
    }

    /** @param id transmitted observation key
     * @param loose transmit both ground coordinates
     * @param grades field 6 inputs
     * @return encoded item nested in Play */
    private static byte[] groundGradeRow(String id,boolean loose,long... grades) {
        return Protobuf.encode(out->out.nested(11,item->{
            item.writeString(1,id);
            item.writeString(2,"sword");
            if (loose) {
                item.writeDouble(3,17.5);
                item.writeDouble(4,15.5);
            }
            for (long grade:grades) item.writeUInt64(6,grade);
        }));
    }

    /** Check the optional inventory result on both wire paths.
     * @throws IOException if a compatible optional inventory extension fails */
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
        out.writeString(31,"future");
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

    /** An interrupted release cannot revive borrowed symbols, including via an older replacement.
     * @throws IOException if a valid packet cannot be decoded */
    @Test @Tag("JADV-148")
    void revokedTerrain() throws IOException {
        var sender=new Updates();
        var receiver=new Updates();
        var none=new Patch(0,0,"?".repeat(9216));
        var borrowed=new Patch(0,0,"w"+"?".repeat(9215));
        var eye=new Point(.5,.5);
        var shared=new TerrainSurvey(eye,0,none,borrowed,borrowed);
        var personal=new TerrainSurvey(eye,0,none,none,none);
        var first=sender.project(sample(10,true),10,0,shared,null);
        assertNotNull(receiver.apply(Play.decode(first.encode(),true)));
        assertEquals(borrowed,receiver.terrain());
        var lost=sender.project(sample(11,true),11,1,personal,null);
        assertTrue(receiver.critical(lost));
        assertNull(receiver.apply(sender.project(sample(12,true),12,2,personal,null)));
        receiver.invalidate();
        assertNull(receiver.terrain());
        assertNull(receiver.apply(sender.project(sample(9,true),13,0,shared,null)));
        var empty=sender.project(sample(14,true),14,1,personal,null);
        assertEquals(0,empty.base());
        assertEquals(0,empty.terrain().count());
        assertNotNull(receiver.apply(Play.decode(empty.encode(),true)));
        assertEquals(none,receiver.terrain());
        assertNull(receiver.apply(lost));
        assertNull(receiver.apply(first));
        assertEquals(none,receiver.terrain());
        assertNull(receiver.apply(sender.send(sample(10,false),15,0)));
        receiver.clear();
        assertNotNull(receiver.apply(first));
        assertEquals(borrowed,receiver.terrain());
    }

    /** A camera-only update, a queried receipt and a new level share a transport but no private baseline.
     * @throws IOException on invalid encoding or an unexpected receipt */
    @Test @Tag("JADV-148") void visits() throws IOException {
        var sender=new Updates();
        var visitor=new ViewFeed();
        var request=AccountPacket.command(1,"frame","","","","");
        var first=new Patch(0,0,"w"+"?".repeat(9215));
        var away=new Patch(504,8,"?".repeat(9216));
        var eye=new Point(.5,.5);
        var here=new TerrainSurvey(eye,0,first,first,first);
        var there=new TerrainSurvey(eye,0,first,first,away);
        var start=sender.project(sample(10,true),10,0,here,null).inventory(4L,null,null);
        var initial=AccountPacket.decode(request.withPlay(start).encode(),true);
        assertEquals(first,visitor.apply(initial).play().patch());
        var id=new java.util.UUID(0,5).toString();
        var receipt=new InventoryResult("mine","take",id,3,42,"",Map.of(id,false));
        var query=request.withPlay(Play.request(null,1).looking(new Point(544,48)).inventory(null,"mine",null));
        var next=sender.project(sample(11,true),11,1,there,null).inventory(4L,null,receipt);
        var reply=AccountPacket.decode(request.withPlay(next).encode(),true);
        var other=query.withPlay(query.play().inventory(null,"other",null));
        assertThrows(IOException.class,()->AccountConnection.validateReceipt(other,reply));
        assertEquals(first,visitor.latest().play().patch());
        AccountConnection.validateReceipt(query,reply);
        var accepted=visitor.apply(reply).play();
        assertEquals(1,next.base());
        assertEquals(0,next.terrain().count());
        assertEquals(away,accepted.patch());
        assertSame(accepted,visitor.display().packet().play());
        assertEquals(first,visitor.display().map().window(eye));
        assertEquals(away,visitor.display().map().window(query.play().camera()));
        assertEquals(receipt,accepted.result());
        assertEquals(sample(11,true),accepted.frame());
        var stale=sender.project(sample(9,false),12,0,here,null).inventory(5L,null,null);
        assertNull(visitor.apply(request.withPlay(stale)));
        assertNull(visitor.latest());
        assertNull(visitor.display());
        assertThrows(IOException.class,()->visitor.apply(initial));
        var replacement=sender.project(sample(12,true),13,0,here,null).inventory(5L,null,receipt);
        visitor.apply(request.withPlay(replacement));
        for (int visit=0;visit<2;visit++) {
            var previous=visitor.latest().play();
            assertEquals('w',previous.patch().cells().charAt(0));
            assertEquals(Set.of("a"),previous.frame().inventory());
            assertEquals(receipt,previous.result());
            visitor.clear(true,true);
            sender.clear();
            assertNull(visitor.latest());
            assertNull(visitor.display());
            assertNull(visitor.missing());
            assertNull(sender.terrain());
            var destination=new Patch(0,0,"?".repeat(9216),com.google.protobuf.ByteString.EMPTY,128,128);
            var survey=new TerrainSurvey(eye,0,destination,destination,destination);
            var arrival=sender.project(sample(1,false),1,0,survey,null).inventory(1L,null,null);
            assertEquals(0,arrival.base());
            var received=visitor.apply(AccountPacket.decode(request.withPlay(arrival).encode(),true));
            assertEquals(destination,received.play().patch());
            assertEquals(destination,visitor.display().map().window(eye));
            assertNull(received.play().result());
            assertTrue(received.play().frame().inventory().isEmpty());
            if (visit==0) {
                var cell=new Patch(0,0,first.cells(),destination.memory(),128,128);
                var local=new TerrainSurvey(eye,0,cell,cell,cell);
                var acquired=sender.project(sample(2,true),2,1,local,null).inventory(4L,null,receipt);
                visitor.apply(request.withPlay(acquired));
            }
        }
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

    /** Create one of two identically labelled guards.
     * @param id observer-local key
     * @param x current confirmed position
     * @param phase animation ticks
     * @param action approved animation
     * @return one of two identically labelled guards */
    private static Actor guard(long id,double x,int phase,String action) {
        return new Actor("Wache",x,4,0,action,phase/20.0,Set.of(),null,id,-1);
    }

    /** Build an actor-only view.
     * @param revision increasing view revision
     * @param actors authorised observations
     * @return actor-only test projection */
    private static Frame patrol(long revision,Actor... actors) {
        return new Frame(revision,List.of(actors),Map.of(),Map.of(),Set.of(),"walk","","");
    }

    /** A cut preserves the existing stride rules for an older receiver, while recovery remains a separate grant.
     * @throws IOException if a confirmed observation cannot be encoded */
    @Test @Tag("JADV-188") void recoversThroughSparseCorrection() throws IOException {
        var sender=new Updates();
        var receiver=new Updates();
        var previousReader=new Updates();
        var away=returningGuard(2,0,0,null);
        var baseline=sender.send(patrol(1,away),0,0);
        assertEquals(patrol(1,away),receiver.apply(Play.decode(baseline.encode(),true)));
        assertEquals(patrol(1,away),previousReader.apply(Play.decode(baseline.encode(),true)));

        var recovered=returningGuard(2.5,1,7,new Actor.Recovery(35));
        var proposal=sender.fork();
        var cut=proposal.send(patrol(2,recovered),1,receiver.sequence());
        assertEquals(List.of(recovered),cut.frame().actors());
        assertTrue(sender.critical(cut));
        assertFalse(recovered.harmfulTarget());
        assertEquals(patrol(2,recovered),receiver.apply(Play.decode(cut.encode(),true)));
        var stripped=olderActorFields(cut.frame().actors().getFirst());
        var oldCut=new Play(null,patrol(2,stripped),cut.sequence(),cut.base(),cut.removed(),cut.items(),cut.bag(),cut.tick(),
                null,null,null,null,null,null,null,List.of());
        assertEquals(patrol(2,stripped),previousReader.apply(Play.decode(oldCut.encode(),true)));

        var steady=returningGuard(3,2,7,new Actor.Recovery(35));
        var clock=proposal.send(patrol(3,steady),2,receiver.sequence());
        assertTrue(clock.frame().actors().isEmpty());
        assertEquals(patrol(3,steady),receiver.apply(Play.decode(clock.encode(),true)));
        assertEquals(patrol(3,olderActorFields(steady)),previousReader.apply(Play.decode(clock.encode(),true)));
        var healed=returningGuard(3,3,7,null);
        var resume=proposal.send(patrol(4,healed),3,receiver.sequence());
        assertEquals(patrol(4,healed),receiver.apply(Play.decode(resume.encode(),true)));
        assertTrue(healed.harmfulTarget());
        assertEquals(away.key(),healed.key());
    }

    /** A personal quest marker survives an ordinary sparse clock and can be revoked independently.
     * @throws IOException if a confirmed observation cannot be encoded */
    @Test @Tag("JADV-191") void personalServiceMarkers() throws IOException {
        var sender=new Updates();
        var receiver=new Updates();
        var cook=new Actor("Köchin",2,4,0,"idle",0,Set.of(),null,11,1,11,null,"",Map.of(),Map.of(),
                null,null,0,null,Actor.ServiceRole.COOK,null);
        var offered=cook.withQuestHint(Actor.QuestHint.OFFER);
        var initial=sender.send(patrol(1,offered),0,0);
        assertEquals(patrol(1,offered),receiver.apply(Play.decode(initial.encode(),true)));
        var ready=cook.withQuestHint(Actor.QuestHint.READY);
        var change=sender.send(patrol(2,ready),1,receiver.sequence());
        assertEquals(List.of(ready),change.frame().actors());
        assertEquals(patrol(2,ready),receiver.apply(Play.decode(change.encode(),true)));
        var cleared=sender.send(patrol(3,cook),2,receiver.sequence());
        assertEquals(List.of(cook),cleared.frame().actors());
        assertEquals(patrol(3,cook),receiver.apply(Play.decode(cleared.encode(),true)));
        assertTrue(offered.sameObservation(ready));
        assertThrows(IllegalArgumentException.class,()->olderActorFields(cook).withQuestHint(Actor.QuestHint.OFFER));
    }

    /** @param x confirmed position @param phase elapsed ticks @param correction position marker
     * @param recovery personal return status @return an identified legacy guard */
    private static Actor returningGuard(double x,int phase,long correction,Actor.Recovery recovery) {
        return new Actor("Wache",x,4,0,"walk",phase/20.0,Set.of(),null,7,-1,7,null,"",Map.of(),Map.of(),
                null,null,correction,recovery);
    }

    /** @param actor confirmed observation @return the fields understood by the previous actor decoder */
    private static Actor olderActorFields(Actor actor) {
        return returningGuard(actor.x(),(int)Math.round(actor.elapsed()*20),0,null);
    }

    /** @param key personal display key @param reference current action reference
     * @param action visible pose @param phase elapsed ticks @param life whole life percentage
     * @param attackable current grant @return personally identified creature */
    private static Actor hare(long key,long reference,String action,int phase,int life,boolean attackable) {
        return new Actor("Hase",2,4,0,action,phase/20.0,Set.of(),null,reference,0,key,null,"",Map.of(),Map.of(),
                AnimalAppearance.HARE,new Actor.Inspection(2,life,attackable));
    }

    /** Life-only changes and sparse frames preserve identity, while permission changes and corpses retire actions.
     * @throws IOException if a confirmed observation cannot be encoded */
    @Test @Tag("JADV-174") void inspectedMotion() throws IOException {
        var sender=new Updates();
        var receiver=new Updates();
        var first=hare(7,7,"idle",0,100,true);
        var alive=patrol(1,first);
        assertEquals(alive,receiver.apply(Play.decode(sender.send(alive,0,0).encode(),true)));
        var hurt=hare(7,7,"idle",1,50,true);
        assertTrue(first.sameObservation(hurt));
        var changed=patrol(2,hurt);
        var delta=sender.send(changed,1,receiver.sequence());
        assertEquals(List.of(hurt),delta.frame().actors());
        assertEquals(changed,receiver.apply(Play.decode(delta.encode(),true)));
        var sparse=patrol(3,hare(7,7,"idle",2,50,true));
        var clock=sender.send(sparse,2,receiver.sequence());
        assertTrue(clock.frame().actors().isEmpty());
        assertEquals(sparse,receiver.apply(Play.decode(clock.encode(),true)));
        var denied=hare(7,7,"idle",3,50,false);
        assertFalse(hurt.sameObservation(denied));
        var rights=patrol(4,denied);
        var proposal=sender.fork();
        var removal=proposal.send(rights,3,receiver.sequence());
        assertTrue(sender.critical(removal));
        assertEquals(rights,receiver.apply(Play.decode(removal.encode(),true)));
        var death=hare(7,0,"death",0,0,false);
        var still=patrol(5,death);
        var nextSender=proposal.fork();
        var defeated=nextSender.send(still,4,receiver.sequence());
        assertTrue(proposal.critical(defeated));
        assertEquals(List.of(),defeated.removed());
        assertEquals(first.key(),death.key());
        assertEquals(still,receiver.apply(Play.decode(defeated.encode(),true)));
        assertFalse(death.harmfulTarget());
        var restart=patrol(6,hare(7,0,"death",1,0,false),hare(11,11,"idle",0,100,true));
        var next=nextSender.send(restart,5,receiver.sequence());
        assertEquals(List.of(),next.removed());
        assertEquals(restart,receiver.apply(Play.decode(next.encode(),true)));
        var expired=patrol(7,hare(11,11,"idle",1,100,true));
        var withdrawal=nextSender.send(expired,6,receiver.sequence());
        assertEquals(List.of(death.key()),withdrawal.removed());
        assertEquals(expired,receiver.apply(Play.decode(withdrawal.encode(),true)));
    }

    /** Invalid or incomplete inspection fields cannot be converted into a valid grant.
     * @throws IOException if a valid fixture cannot be decoded */
    @Test @Tag("JADV-174") void invalidInspection() throws IOException {
        var valid=Play.decode(inspectionRow(detail->{
            detail.writeUInt32(1,2);
            detail.writeUInt32(2,98);
            detail.writeUInt32(3,1);
        }),true).frame().actors().getFirst();
        assertTrue(valid.harmfulTarget());
        assertThrows(IOException.class,()->Play.decode(inspectionRow(detail->detail.writeUInt32(1,2)),true));
        assertThrows(IOException.class,()->Play.decode(inspectionRow(detail->{
            detail.writeUInt64(1,0x100000002L);
            detail.writeUInt32(2,98);
        }),true));
        assertThrows(IOException.class,()->Play.decode(inspectionRow(detail->{
            detail.writeUInt32(1,2);
            detail.writeUInt32(1,4);
            detail.writeUInt32(2,98);
        }),true));
        assertThrows(IOException.class,()->Play.decode(inspectionRow(detail->{
            detail.writeUInt32(1,2);
            detail.writeUInt32(2,0);
            detail.writeUInt32(3,1);
        }),true));
    }

    /** @param inspection encoded contents of one inspection field @return a Play payload with one actor */
    private static byte[] inspectionRow(Protobuf.Fields inspection) {
        return Protobuf.encode(out->out.nested(10,actor->{
            actor.writeString(1,"Hase");
            actor.writeString(5,"idle");
            actor.writeUInt64(10,7);
            actor.nested(18,inspection);
        }));
    }

    /** Confirm straight motion by clock alone. Exercise a turn, a lost intermediate
     * animation, same-tick correction, interruption and respawn.
     * @throws IOException on invalid encoding */
    @Test @Tag("JADV-149") void movement() throws IOException {
        var sender=new Updates();
        var receiver=new Updates();
        int[] ticks={0,1,4,6,6,8,9,10,11,12};
        double[] x={2,2.25,3,2.5,2.625,2.625,2.625,2.875,3.125,3.375};
        int[] phase={0,1,4,6,6,0,1,0,1,2};
        int[] counts={2,1,0,1,1,1,0,1,1,0};
        for (int i=0;i<ticks.length;i++) {
            var next=patrol(i+1,guard(7,x[i],phase[i],i==5 || i==6?"idle":"walk"),guard(9,4,ticks[i],"idle"));
            var draft=sender.fork();
            var update=draft.send(next,ticks[i],receiver.sequence());
            assertEquals(counts[i],update.frame().actors().size(),"row "+i);
            if (i==2) assertTrue(sender.changed(update));
            if (i==5) assertTrue(sender.critical(update));
            assertEquals(next,receiver.apply(Play.decode(update.encode(),true)));
            sender=draft;
        }
        var fresh=patrol(11,guard(9,4,13,"idle"),guard(11,2,0,"walk"));
        var replacement=sender.send(fresh,13,receiver.sequence());
        assertEquals(List.of("#7"),replacement.removed());
        assertEquals(1,replacement.frame().actors().size());
        assertEquals(fresh,receiver.apply(Play.decode(replacement.encode(),true)));
    }

    /** Replacing one stack must not copy unchanged equipment, ground or private pieces.
     * @throws IOException on invalid encoding */
    @Test @Tag("JADV-149") void pieces() throws IOException {
        var tx=new Updates();
        var rx=new Updates();
        var type=new java.util.LinkedHashMap<String,String>();
        var bag=new java.util.LinkedHashSet<String>();
        var loose=new java.util.LinkedHashMap<String,Point>();
        for (int i=0;i<120;i++) {
            type.put("p"+i,"ore");
            if (i<80) bag.add("p"+i);
            else loose.put("p"+i,new Point(i,5));
        }
        var start=new Frame(0,List.of(),Map.copyOf(loose),Map.copyOf(type),Set.copyOf(bag),
                "walk","","",Map.of("p1",20));
        var first=tx.send(start,0,0);
        assertEquals(start,rx.apply(Play.decode(first.encode(),true)));
        type.put("part","ore");
        bag.add("part");
        var split=new Frame(1,List.of(),Map.copyOf(loose),Map.copyOf(type),Set.copyOf(bag),
                "walk","","",Map.of("p1",13,"part",7));
        var delta=tx.send(split,1,1);
        assertEquals(split.amounts(),delta.frame().amounts());
        assertEquals(Set.of("p1","part"),delta.frame().inventory());
        assertEquals(2,delta.frame().types().size());
        assertTrue(delta.frame().ground().isEmpty());
        assertTrue(delta.encode().length*10<first.encode().length);
        var current=rx.apply(Play.decode(delta.encode(),true));
        assertEquals(split,current);
        assertThrows(UnsupportedOperationException.class,()->current.amounts().clear());
        loose.put("p80",new Point(5,6));
        type.put("p80","sword");
        type.remove("part");
        bag.remove("part");
        var changed=new Frame(2,List.of(),loose,type,bag,"walk","","",Map.of("p1",20));
        var transfer=tx.send(changed,2,2);
        assertEquals(Map.of("p80","sword","p1","ore"),transfer.frame().types());
        assertEquals(List.of("part"),transfer.retired());
        assertEquals(changed,rx.apply(Play.decode(transfer.encode(),true)));
        assertFalse(tx.send(changed,3,3).items());
    }

    /** Invalid edit combinations cannot advance even part of the view.
     * @throws IOException on valid encoding failure */
    @Test @Tag("JADV-149") void bounds() throws IOException {
        var receiver=new Updates();
        var sender=new Updates();
        assertNotNull(receiver.apply(sender.send(sample(1,true),1,0)));
        var delta=sender.send(sample(2,false),2,1);
        assertThrows(IOException.class,()->Play.decode(delta.encode(),false));
        for (var invalid:List.of(List.of("a","a"),List.of("missing"))) {
            var broken=new Play(null,delta.frame(),2,1,List.of(),true,true,2,null,null,null,null,null,null,null,invalid);
            assertNull(receiver.apply(Play.decode(broken.encode(),true)));
            assertEquals(1,receiver.sequence());
        }
        for (int units:new int[]{0,201}) {
            var bad=new Frame(2,List.of(),Map.of(),Map.of("a","ore"),Set.of("a"),"walk","","",Map.of("a",units));
            assertThrows(IOException.class,()->Play.decode(new Updates().send(bad,2,0).encode(),true));
        }
        var orphan=new Actor("Wache",2,3,0,"idle",0,Set.of("lost"),null,4,-1);
        assertNull(new Updates().apply(new Updates().send(patrol(1,orphan),1,0)));
        var overflow=java.util.stream.IntStream.range(0,257).mapToObj(i->"b"+i)
                .collect(java.util.stream.Collectors.toMap(k->k,k->"ore"));
        var tooMany=new Frame(2,List.of(),Map.of(),overflow,overflow.keySet(),"walk","","");
        assertThrows(IOException.class,()->Play.decode(new Updates().send(tooMany,2,0).encode(),true));
        var foreign=new Actor("Wache",2,3,0,"walk",0,Set.of(),new Point(6,7),7,1);
        assertThrows(IOException.class,()->Play.decode(new Updates().send(patrol(2,foreign),2,0).encode(),true));
        assertEquals(sample(2,false),receiver.apply(delta));
    }

    /** A stationary gesture needs time samples until the server confirms the stop. */
    @Test @Tag("JADV-149") void fire() {
        var sender=new Updates();
        var receiver=new Updates();
        var dragon=guard(1,2,0,"fire");
        assertNotNull(receiver.apply(sender.send(patrol(1,dragon),0,0)));
        var draft=sender.fork();
        var tick=draft.send(patrol(2,guard(1,2,12,"fire")),12,1);
        assertTrue(sender.changed(tick));
        assertTrue(tick.frame().actors().isEmpty());
        assertEquals(.6,receiver.apply(tick).actors().getFirst().elapsed());
        var idle=draft.send(patrol(3,guard(1,2,0,"idle")),13,2);
        assertNotNull(receiver.apply(idle));
        assertFalse(draft.changed(draft.fork().send(patrol(4,guard(1,2,1,"idle")),14,3)));
    }

    /** The manual delivery path must retain its private revision floor across repairs. */
    @Test @Tag("JADV-149") void privateRevision() {
        var sender=new Updates();
        var receiver=new Updates();
        assertNotNull(receiver.apply(sender.send(sample(1,true),1,0).inventory(9L,null,null)));
        assertNull(receiver.apply(sender.send(sample(2,false),2,1).inventory(8L,null,null)));
        receiver.invalidate();
        assertNull(receiver.apply(sender.send(sample(3,false),3,0).inventory(8L,null,null)));
        assertNull(receiver.apply(sender.send(sample(4,false),4,0)));
        assertNotNull(receiver.apply(sender.send(sample(5,true),5,0).inventory(10L,null,null)));
        receiver.clear();
        assertNotNull(receiver.apply(sender.send(sample(6,false),6,0).inventory(0L,null,null)));
    }

    /** Verify limits across all released locations, including a possible anonymous light. */
    @Test @Tag("JADV-149") void combinedLimits() {
        var items=new java.util.HashMap<String,String>();
        var ground=new java.util.HashMap<String,Point>();
        for (int i=0;i<128;i++) {
            items.put("p"+i,"ore");
            ground.put("p"+i,new Point(i,2));
        }
        var start=new Frame(1,List.of(),ground,items,Set.of(),"walk","","");
        var tx=new Updates();
        var rx=new Updates();
        assertEquals(start,rx.apply(tx.send(start,1,0)));
        items.put("s","sword");
        ground.put("s",new Point(3,3));
        var overflow=new Frame(2,List.of(),ground,items,Set.of(),"walk","","");
        assertNull(rx.apply(tx.fork().send(overflow,2,1)));
        assertNull(new Updates().apply(tx.fork().send(overflow,2,0)));
        ground.put("view-2-OUTLINE",ground.remove("s"));
        items.remove("s");
        items.put("view-2-OUTLINE","outline");
        var beacon=new Frame(2,List.of(),ground,items,Set.of(),"walk","","");
        assertEquals(beacon,rx.apply(tx.send(beacon,2,1)));
        items.clear();
        for (int i=0;i<256;i++) items.put("p"+i,"ore");
        var bag=Set.copyOf(items.keySet());
        var full=new Frame(3,List.of(),Map.of(),items,bag,"walk","","");
        assertEquals(full,rx.apply(tx.send(full,3,2)));
        items.put("extra","shield");
        var self=new Actor("Arno",0,2,0,"idle",0,Set.of("extra"),null);
        var excess=new Frame(4,List.of(self),Map.of(),items,bag,"walk","","");
        assertNull(rx.apply(tx.send(excess,4,3)));
        assertNull(new Updates().apply(tx.send(excess,4,0)));
        assertEquals(3,rx.sequence());
    }

    /** Read a demo packet from before account-only fields and keep its JSON shape.
     * @throws IOException on an incompatible demo format */
    @Test @Tag("JADV-149") void localProfile() throws IOException {
        var packet=Game.JSON.readTree(java.nio.file.Path.of("../docs/examples/frame.json").toFile());
        var local=Game.JSON.treeToValue(packet.get("frame"),Frame.class);
        assertEquals(Map.of(),local.amounts());
        var encoded=Game.JSON.valueToTree(local);
        assertFalse(encoded.has("amounts"));
        assertFalse(encoded.get("actors").get(0).has("observation"));
        assertEquals(local,Game.JSON.treeToValue(encoded,Frame.class));
    }

    /** Time and private messages advance independently of an unchanged permission. */
    @Test @Tag("JADV-150") void proof() {
        var sender=new Updates();
        var receiver=new Updates();
        var blank=new Patch(0,0,"?".repeat(9216));
        var survey=new TerrainSurvey(new Point(18,18),0,blank,blank,blank);
        var first=new Updates.Mark(0,10);
        var mark=new Updates.Mark(0,10);
        var initial=new Updates.Observation(sample(1,true),first,false,false);
        assertEquals(initial.data(),receiver.apply(sender.publish(initial,1,0,survey,null,null)));
        var fork=sender.fork();
        var candidate=fork.publish(new Updates.Observation(sample(2,true),mark,false,false),2,1,survey,null,null);
        assertSame(first,sender.reusable(1,null));
        assertFalse(sender.changed(candidate));
        sender.retain(fork,candidate);
        assertSame(mark,sender.reusable(1,null));
        assertEquals(1,sender.sequence());
        assertNull(sender.reusable(0,null));
        var stale=new Updates.Observation(sample(3,false),first,true,false);
        assertThrows(IllegalStateException.class,()->sender.publish(stale,3,1,survey,null,null));
        for (int step:new int[]{4,9,13}) {
            var feedback=new Frame(step,List.of(),Map.of(),Map.of(),Set.of(),"walk","ok","key");
            var proof=new Updates.Observation(feedback,mark,true,false);
            var delta=sender.publish(proof,step,receiver.sequence(),survey,null,null);
            assertFalse(delta.items());
            assertTrue(delta.frame().actors().isEmpty());
            var shown=receiver.apply(delta);
            assertEquals(sample(step,true).actors(),shown.actors());
            assertEquals(Set.of("a"),shown.inventory());
            assertEquals("key",shown.replyId());
        }
        var result=sender.publish(new Updates.Observation(sample(17,false),new Updates.Mark(0,10),false,false),
                17,receiver.sequence(),survey,null,null);
        assertTrue(result.frame().actors().isEmpty());
        assertEquals(sample(17,false),receiver.apply(result));
        sender.invalidate();
        assertNull(sender.reusable(sender.sequence(),null));
        assertThrows(IllegalStateException.class,()->sender.publish(stale,18,sender.sequence(),survey,null,null));
    }

    /** Reordering is not disappearance. Rows after an insertion keep their own displacement. */
    @Test @Tag("JADV-150") void reordered() {
        var sender=new Updates();
        var receiver=new Updates();
        for (int tick=1;tick<=24;tick++) {
            var actors=new java.util.ArrayList<Actor>();
            for (int i=0;i<20;i++) if (i!=tick%10) actors.add(new Actor("Gast",10+i+tick*.125,15,0,
                    "walk",tick/20.0,Set.of(),null,i+1,0));
            java.util.Collections.rotate(actors,tick%5);
            var release=new Frame(tick,actors,Map.of(),Map.of(),Set.of(),"walk","","");
            var delta=sender.send(release,tick,receiver.sequence());
            var shown=receiver.apply(delta);
            assertEquals(Set.copyOf(actors),Set.copyOf(shown.actors()));
            if (tick>=3) {
                assertEquals(2,delta.frame().actors().size());
                assertEquals(1,delta.removed().size());
            }
        }
    }
}
