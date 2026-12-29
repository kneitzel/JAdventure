package de.jadventure.world.inventory;

import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import de.jadventure.world.terrain.GroundDraft;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.InventoryResult;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.sync.TerrainSurvey;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Replay the same decisions in a full-search world and in two independent incremental streams. */
@Tag("JADV-51")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class ReleaseTest {
    /** Unique offer on the near road. */
    private static final String SWORD=new UUID(5,1).toString();
    /** First player starts within reach of the offer. */
    private static final Point NEAR=new Point(61.5,15.5);
    /** Second bridge in the same display but outside the first player's sight. */
    private static final Point FAR=new Point(61.5,95.5);

    /** One independently committed sword per simulation. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Road implements Party.Store {
        /** Committed possessions. */
        private ItemStock stock=ItemStock.fresh(Map.of()).add(new ItemInstance(SWORD,"sword",NEAR,null,null,false));
        /** Last receipt for the winning request. */
        private InventoryReceipt result;
        /** Both bridges are visible from their respective banks. */
        private final Party party=new Party(Clock.fixed(Instant.ofEpochMilli(1000),ZoneOffset.UTC),this,"grenzland",
                new ChunkMap(256,96,(x,y)->x==63 && (y==15 || y==95)?'=':'g'),NEAR,new Point(220,15));

        @Override public ItemStock load() { return stock; }
        @Override public boolean commit(ItemStock value,UUID id,String request) { return fail(); }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        @Override public boolean transfer(ItemStock value,InventoryOrder order,long now,String notice) {
            assertTrue(result==null || !result.order().request().equals(order.request()));
            stock=value;
            result=new InventoryReceipt(order,result==null?1:result.revision()+1,now,notice,
                    Map.of(SWORD,order.action().equals("equip")),Map.of());
            return true;
        }
        @Override public InventoryReceipt prior(InventoryOrder order) {
            return result!=null && result.order().equals(order)?result:null;
        }

        /** Only disclose the separate command result to its own visitor.
         * @param id requesting player
         * @return historical receipt, if authorised */
        private InventoryResult receipt(UUID id) {
            if (result==null || !result.order().hero().equals(id)) return null;
            var order=result.order();
            return new InventoryResult(order.request(),order.action(),order.item(),result.revision(),
                    result.at(),result.message(),result.owned(),result.amounts());
        }
    }

    /** Independent simulation without incremental object reuse. */
    private final Road reference=new Road();
    /** Simulation using the actual personal projection cursors. */
    private final Road server=new Road();
    /** Mirrored inputs always reach both worlds. */
    private final List<Party> worlds=List.of(reference.party,server.party);

    /** One visit with a private sending and receiving baseline. */
    private final class Visitor {
        /** Identity for both executions. */
        private final UUID id;
        /** Server projection cursor. */
        private final Updates tx=new Updates();
        /** Receiver reconstructing only decoded data. */
        private final Updates rx=new Updates();
        /** Last accepted personal frame. */
        private Frame frame;

        /** Create the same visitor in both executions.
         * @param slot stable character number
         * @param position starting bank */
        private Visitor(int slot,Point position) {
            id=new UUID(0,slot);
            var race=new Race("human","Mensch","",180,43,100,100,"human",true);
            for (var world:worlds) world.enter(new Hero(id,slot==1?"Ada":"Bert","human"),race,
                    new Party.Location("grenzland",position));
        }

        /** Compute one authorised display from the current world.
         * @param world simulation to read
         * @param donor temporary grant or null
         * @return personal history plus any currently borrowed observations */
        private Patch display(Party world,Visitor donor) {
            var own=world.knowledge(id);
            var view=own.window(0,8);
            return donor==null?view:own.share(world.knowledge(donor.id),view,false);
        }

        /** Confirm a regular personal view without a pending transaction.
         * @param donor active grant or null
         * @return decoded transmission before reconstruction
         * @throws IOException on invalid data */
        private Play observe(Visitor donor) throws IOException {
            return exchange(donor,true,null);
        }

        /** Compare delivered data with a fresh search and advance the reference even on loss.
         * @param request requested transaction identifier or null for an ordinary observation
         * @param donor active grant or null
         * @param deliver whether the receiver gets this message
         * @return decoded transmission before reconstruction
         * @throws IOException on invalid data */
        private Play exchange(Visitor donor,boolean deliver,String request) throws IOException {
            var donors=donor==null?List.<UUID>of():List.of(donor.id);
            var world=server.party;
            var own=world.knowledge(id);
            var window=display(world,donor);
            var survey=new TerrainSurvey(own.eye(),own.strength(),own.window(0,8),window,window);
            tx.movement(world.discontinuity(id));
            long base=rx.sequence();
            var release=world.observation(id,tx.reusable(base,own.replacements()),donors);
            var current=server.receipt(id);
            var result=request==null?null:current;
            if (request!=null) assertEquals(request,result.request());
            var delta=tx.publish(release,world.step(),base,survey,null,own.replacements())
                    .inventory(current==null?0L:current.revision(),null,result);
            var bytes=AccountPacket.command(1,"frame","","","","").withPlay(delta).encode();
            var message=AccountPacket.decode(bytes,true).play();
            var expected=reference.party.view(id);
            if (donor!=null) expected=reference.party.borrow(id,expected,donors);
            var receipt=reference.receipt(id);
            assertEquals(receipt==null?0L:receipt.revision(),message.inventoryRevision());
            if (request==null) assertNull(message.result());
            else assertEquals(receipt,message.result());
            if (deliver) {
                frame=rx.apply(message);
                assertEquals(expected,frame);
                assertEquals(display(reference.party,donor),rx.terrain());
            }
            return message;
        }

        /** Inspect the receiver's current or remembered value.
         * @param y bridge row
         * @param symbol expected surface
         * @param memory true for a remembered bridge */
        private void bridge(int y,char symbol,boolean memory) {
            var map=rx.terrain();
            int index=(y-map.top())*Patch.SIDE+63-map.left();
            assertEquals(symbol,map.cells().charAt(index));
            assertEquals(memory,map.remembered(index));
        }
    }

    /** Check the two bridges during a grant, its stationary withdrawal and rediscovery.
     * @throws IOException on an invalid stream */
    @Test @Tag("JADV-85") void bridges() throws IOException {
        var a=new Visitor(1,FAR);
        var b=new Visitor(2,FAR);
        a.observe(null);
        b.observe(null);
        for (var world:worlds) world.land(a.id,NEAR);
        a.observe(null);
        b.observe(null);
        a.bridge(95,'=',true);
        var idle=a.observe(null);
        assertNull(idle.terrain());
        assertTrue(idle.frame().actors().isEmpty());
        assertTrue(idle.frame().ground().isEmpty());
        for (var world:worlds) world.edit(GroundDraft.Target.INSTANCE,world.terrain().version(),
                List.of(new GroundDraft.Cell(63,15,'w'),new GroundDraft.Cell(63,95,'w')),0,a.id,"Brücken",ignored->{});
        assertEquals(1,a.observe(null).terrain().count());
        assertEquals(1,b.observe(null).terrain().count());
        a.bridge(15,'w',false);
        a.bridge(95,'=',true);
        b.bridge(95,'w',false);
        b.bridge(15,'?',false);
        var grant=a.observe(b);
        assertFalse(grant.terrain().shared().isEmpty());
        a.bridge(95,'w',false);
        b.observe(null);
        assertFalse(a.observe(null).terrain().departed().isEmpty());
        a.bridge(95,'=',true);
        for (var world:worlds) world.land(a.id,FAR);
        a.observe(null);
        a.bridge(95,'w',false);
    }

    /** Discard the pickup, read its result again and cross a page boundary with public equipment.
     * @throws IOException on an invalid stream */
    @Test @Tag("JADV-149") void missingPickup() throws IOException {
        var a=new Visitor(1,NEAR);
        var b=new Visitor(2,NEAR);
        a.observe(null);
        b.observe(null);
        var take=new Command("take","grab",SWORD,0,0);
        for (var world:worlds) world.command(a.id,take);
        var lost=a.exchange(null,false,take.requestId());
        assertNotNull(lost.result());
        assertNull(b.observe(null).result());
        assertFalse(b.frame.types().containsKey(SWORD));
        var query=Play.request(null,0).inventory(null,take.requestId(),null);
        var packet=AccountPacket.command(1,"frame","","","","").withPlay(query);
        var read=AccountPacket.decode(packet.encode(),false).play();
        assertNull(read.intention());
        var repaired=a.exchange(null,true,read.query());
        assertEquals(0,repaired.base());
        assertEquals(lost.result(),repaired.result());
        assertTrue(a.frame.inventory().contains(SWORD));
        assertNull(a.rx.apply(lost));
        for (var world:worlds) world.command(a.id,new Command("equip","wear",SWORD,0,0));
        assertEquals("equip",a.exchange(null,true,"wear").result().action());
        assertNull(b.observe(null).result());
        assertTrue(b.frame.actors().stream().anyMatch(row->row.equipped().contains("worn-sword")));
        assertFalse(b.frame.types().containsKey(SWORD));
        for (var world:worlds) world.command(a.id,new Command("move","cross","",66.5,15.5));
        for (int i=0;i<48;i++) {
            for (var world:worlds) world.tick();
            a.observe(null);
            b.observe(null);
        }
        assertEquals(2,server.result.revision());
        assertTrue(server.party.point(a.id).x()>64);
    }
}
