package org.jadv.server;

import com.google.protobuf.Struct;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import static org.junit.jupiter.api.Assertions.*;
import static org.jadv.protocol.Wizard.*;
import static org.jadv.server.Delivery.*;
import static org.jadv.server.Quests.*;

/** Exact midnight, private claims and competing approvals. */
final class DeliveryProbe {
    /** Test functions. */
    private DeliveryProbe() {}

    /** @param key request ID
     * @param run personal identity
     * @param mode operation
     * @return request */
    static Struct request(UUID key,UUID run,String mode) {
        return data("story",DAILY,"key",key.toString(),"mode",mode,"run",run.toString());
    }

    /** @param db server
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
        var part=request(UUID.randomUUID(),run,"deliver");
        assertEquals(respond(a,hero,part,DAY-10000),respond(a,hero,part,DAY-9000));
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
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var results=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (String mode:java.util.List.of("coins","potion")) results.add(pool.submit(()->{
                gate.await();
                var key=UUID.randomUUID();
                var request=request(key,run,mode);
                try {
                    var answer=respond(a,hero,request,DAY+60000);
                    assertEquals(answer,respond(a,hero,request,DAY+61000));
                    assertThrows(IllegalArgumentException.class,()->respond(a,hero,
                            request(key,run,mode.equals("coins")?"potion":"coins"),DAY+61000));
                    return true;
                } catch (IllegalArgumentException conflict) { return false; }
            }));
            gate.countDown();
            assertNotEquals(results.getFirst().get(),results.getLast().get());
        }
        var claims=rows(a.rewards.respond(hero,data("action","read"),DAY+61000),"items");
        assertTrue(claims.stream().anyMatch(x->text(x,"name").contains("Brief")));
        long money=db.transaction(c->Rewards.money(c,hero,0));
        assertTrue(money==20 && claims.size()==1 || money==0 && claims.size()==2);
        assertTrue((boolean)db.transaction(c->completed(c,hero,DAILY)));
        var next=UUID.randomUUID();
        respond(a,hero,request(next,next,"daily"),DAY+62000);
    }
}
