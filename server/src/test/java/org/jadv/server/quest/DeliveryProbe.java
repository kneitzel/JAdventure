package org.jadv.server.quest;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.Packing;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.reward.Rewards;
import org.jadv.server.trade.CircuitProbe;
import org.jadv.server.trade.Merchandise;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.quest.Delivery.*;
import static org.jadv.server.quest.Quests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exact midnight, private claims and competing approvals. */
final class DeliveryProbe {
    /** Test functions. */
    private DeliveryProbe() {}

    /** Build a request for the daily quest.
     * @param key request ID
     * @param run personal identity
     * @param mode operation
     * @return request */
    static Struct request(UUID key,UUID run,String mode) {
        return data("story",DAILY,"key",key.toString(),"mode",mode,"run",run.toString());
    }

    /** Check repeated handovers, deadlines and settlement races.
     * @param db server
     * @param pair verified characters
     * @throws Exception on storage failure */
    static void run(Database db,QuestProbe pair) throws Exception {
        var a=new Accounts(db);
        var hero=pair.robin();
        var other=pair.mira();
        var run=UUID.randomUUID();
        var late=UUID.randomUUID();
        db.transaction(c->{
            Rewards.filter(c,hero,6);
            var old=ItemLedger.load(c);
            var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
            goods.give("acorn",2,"standard");
            ItemLedger.update(c,old,goods.result());
            return null;
        });
        respond(a,hero,request(run,run,"daily"),DAY-80000);
        respond(a,other,request(late,late,"daily"),DAY-80000);
        assertThrows(IllegalArgumentException.class,()->respond(a,hero,request(UUID.randomUUID(),run,"deliver"),DAY-71000));
        for (int i=0;i<2;i++) respond(a,hero,request(UUID.randomUUID(),run,"gather"),DAY-60000+i);
        var revision=db.transaction(c->open(c,hero,DAILY)).revision();
        var part=request(UUID.randomUUID(),run,"deliver").toBuilder().putAllFields(
                data("revision",Long.toString(revision)).getFieldsMap()).build();
        var stale=part.toBuilder().putAllFields(data("revision",Long.toString(revision+1)).getFieldsMap()).build();
        assertThrows(IllegalArgumentException.class,()->respond(a,hero,stale,DAY-10000));
        var committed=respond(a,hero,part,DAY-10000);
        assertEquals(committed,respond(a,hero,part,DAY-9000));
        assertEquals(committed,Delivery.receipt(a,hero,part));
        assertThrows(IllegalArgumentException.class,()->Delivery.receipt(a,hero,stale));
        assertEquals("absent",text(Delivery.receipt(a,other,part),"state"));
        assertEquals(2,db.transaction(c->open(c,hero,DAILY)).count("DELIVER:acorn"));
        respond(a,hero,request(UUID.randomUUID(),run,"gather"),DAY-5000);
        respond(a,other,request(UUID.randomUUID(),late,"gather"),DAY-5000);
        var last=request(UUID.randomUUID(),run,"deliver");
        assertEquals(respond(a,hero,last,DAY-1000),respond(a,hero,last,DAY+2000));
        assertTrue(text(respond(a,other,request(UUID.randomUUID(),late,"deliver"),DAY),"message").contains("abgelaufen"));
        assertEquals(1,CircuitProbe.pieces(db,other,"acorn").size());
        assertNull(CircuitProbe.pieces(db,other,"acorn").getFirst().guard());
        assertEquals(2,CircuitProbe.pieces(db,hero,"acorn").getFirst().units());
        db.transaction(c->{
            var old=ItemLedger.load(c);
            var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
            for (int i=1;i<40;i++) goods.give("arrow",1,"standard");
            ItemLedger.update(c,old,goods.result());
            return null;
        });
        var gate=new CountDownLatch(1);
        try (var pool=new ProbeTasks()) {
            var results=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (String mode:java.util.List.of("coins","potion")) results.add(pool.submit(()->{
                gate.await();
                var key=UUID.randomUUID();
                var request=request(key,run,mode);
                Struct answer;
                try { answer=respond(a,hero,request,DAY+60000); }
                catch (IllegalArgumentException conflict) { return false; }
                assertEquals(answer,respond(a,hero,request,DAY+61000));
                assertThrows(IllegalArgumentException.class,()->respond(a,hero,
                        request(key,run,mode.equals("coins")?"potion":"coins"),DAY+61000));
                return true;
            }));
            gate.countDown();
            assertNotEquals(pool.read(results.getFirst()),pool.read(results.getLast()));
        }
        var claims=rows(a.getRewards().respond(hero,data("action","read"),DAY+61000),"items");
        assertTrue(claims.stream().anyMatch(x->text(x,"name").contains("Brief")));
        long money=db.transaction(c->Rewards.money(c,hero,0));
        assertTrue(money==20 && claims.size()==1 || money==0 && claims.size()==2);
        assertTrue((boolean)db.transaction(c->completed(c,hero,DAILY)));
        var next=UUID.randomUUID();
        respond(a,hero,request(next,next,"daily"),DAY+62000);
    }

    /** Exercise banked items and personal locks across quest completion.
     * @param db disposable store
     * @throws Exception on storage failure */
    static void storage(Database db) throws Exception {
        var a=new Accounts(db);
        var owner=a.create("acornbank","test-bank-only",false,false,false);
        var hero=a.getHeroes().create(owner.id(),"Esme","human").id();
        var run=UUID.randomUUID();
        respond(a,hero,request(run,run,"daily"),1);
        for (int i=0;i<3;i++) respond(a,hero,request(UUID.randomUUID(),run,"gather"),2+i);
        var stock=a.getPossessions().load();
        var bank=stock;
        for (var item:stock.pieces().values()) if (hero.toString().equals(item.owner()) && item.typeId().equals("acorn"))
            bank=Custody.bank(bank,hero,item.id(),true,true,false,Custody.PLACES,Packing.DEFAULT);
        assertTrue(a.getPossessions().commit(bank,null,null));
        for (var mode:java.util.List.of("gather","deliver"))
            assertThrows(IllegalArgumentException.class,()->respond(a,hero,request(UUID.randomUUID(),run,mode),5));
        // Recreate a legacy surplus while the three original pieces remain in storage.
        db.transaction(c->{
            var old=ItemLedger.load(c);
            var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
            var original=goods.getPieces().values().stream().filter(item->hero.toString().equals(item.owner())
                    && Custody.stored(item)).findFirst().orElseThrow();
            goods.getPieces().put(original.id(),original.guarded(new Custody.Guard(true,true,false,null)));
            for (int i=0;i<3;i++) goods.add(piece("acorn",open(c,hero,DAILY),goods.getEdition()));
            ItemLedger.update(c,old,goods.result());
            return null;
        });
        respond(a,hero,request(UUID.randomUUID(),run,"deliver"),6);
        respond(a,hero,request(UUID.randomUUID(),run,"coins"),7);
        var left=CircuitProbe.pieces(db,hero,"acorn");
        assertEquals(3,left.stream().mapToInt(item->item.units()).sum());
        assertTrue(left.stream().allMatch(item->Custody.stored(item) && (item.guard()==null || !item.guard().quest())));
        assertEquals(1,left.stream().filter(item->item.guard()!=null && item.guard().locked()).count());
    }
}
