package org.jadv.server;

import com.google.protobuf.Struct;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

import static org.jadv.protocol.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Transaction boundary at two counters, including lost responses. */
final class MarketProbe {
    /** Fixtures only. */
    private MarketProbe() {}

    /** @param id product or piece
     * @param n quantity
     * @return line */
    static Struct line(String id,int n) { return data("id",id,"count",n); }

    /** @param lines pending cart
     * @return request */
    static Struct preview(Struct... lines) { return data("mode","preview","cart",List.of(lines)); }

    /** @param proposal authenticated proposal
     * @return exact approval */
    static Struct pay(Struct proposal) { return data("mode","confirm","key",text(proposal,"key")); }

    /** @param market actual service
     * @param hero visitor
     * @param shop counter
     * @param signal simultaneous release
     * @param request approval
     * @return true for the sole winner
     * @throws Exception on interrupted release */
    private static boolean compete(Market market,UUID hero,String shop,CountDownLatch signal,Struct request) throws Exception {
        signal.await();
        try {
            var paid=market.respond(hero,shop,request,2000);
            assertEquals("paid",text(paid,"state"));
            assertEquals(paid,market.respond(hero,shop,request,2010));
            return true;
        } catch (IllegalArgumentException ex) {
            assertEquals("Vorrat erschöpft",ex.getMessage());
            return false;
        }
    }

    /** @param db isolated database
     * @param a buyer
     * @param b other visitor
     * @throws Exception on failed storage */
    static void run(Database db,UUID a,UUID b) throws Exception {
        var accounts=new Accounts(db);
        var m=accounts.market;
        assertThrows(IllegalArgumentException.class,()->m.respond(a,"smith",preview(line("ore",1)),50));
        for (var id:List.of(a,b)) {
            db.transaction(c->Rewards.money(c,id,2000));
            assertThrows(IllegalArgumentException.class,()->m.respond(id,"smith",preview(line("sword",1)),100));
            var p=m.respond(id,"smith",preview(line("ore",1),line("bread",1)),200);
            var check=data("mode","receipt","key",text(p,"key"));
            assertEquals("absent",text(m.respond(id,"smith",check,250),"state"));
            var paid=m.respond(id,"smith",pay(p),300);
            assertEquals("paid",text(paid,"state"));
            assertEquals(paid,m.respond(id,"smith",check,350));
            assertThrows(IllegalArgumentException.class,()->m.respond(id,"other",check,350));
        }
        var buy=preview(line("sword",1));
        var one=pay(m.respond(a,"smith",buy,1000));
        accounts.dialogue.attitude(a,Conditions.Grade.FRIENDLY_III);
        var refresh=m.respond(a,"smith",one,1100);
        assertEquals("preview",text(refresh,"state"));
        assertTrue(text(refresh,"message").contains("950"));
        var two=pay(m.respond(b,"other",buy,1000));
        var signal=new CountDownLatch(1);
        try (var pool=new ProbeTasks()) {
            var x=pool.submit(()->compete(m,a,"smith",signal,pay(refresh)));
            var y=pool.submit(()->compete(m,b,"other",signal,two));
            signal.countDown();
            assertNotEquals(pool.read(x),pool.read(y));
        }
        var items=new Possessions(db).load().pieces().values();
        assertEquals(1,items.stream().filter(p->p.owner()!=null && p.typeId().equals("sword")).count());
        assertEquals(1,items.stream().filter(p->p.owner()!=null && p.typeId().equals("ore")).count());
        long sum=db.transaction(c->Rewards.money(c,a,0)+Rewards.money(c,b,0));
        assertTrue(sum==2940 || sum==2990);
        db.transaction(c->{
            var old=ItemLedger.load(c);
            var proposed=new Merchandise(old.stock(),b,CatalogStore.current(c));
            while (de.jadventure.world.Packing.occupied(proposed.result(),b.toString())<40)
                proposed.give("arrow",1,"standard");
            ItemLedger.update(c,old,proposed.result());
            return null;
        });
        var before=db.transaction(c->Rewards.money(c,b,0));
        assertThrows(IllegalArgumentException.class,()->m.respond(b,"smith",preview(line("potion",1)),3000));
        assertEquals(before,(Long)db.transaction(c->Rewards.money(c,b,0)));
    }

    /** @param db reopened database
     * @param id original visitor
     * @throws SQLException on read failure */
    static void reopen(Database db,UUID id) throws SQLException {
        var m=new Accounts(db).market;
        assertThrows(IllegalArgumentException.class,()->m.respond(id,"smith",preview(line("bread",1)),80000));
        var sword=Market.OFFERS.stream().filter(o->o.type().equals("sword")).findFirst().orElseThrow();
        db.transaction(c->{
            ItemLedger.load(c);
            assertEquals(0,Market.supply(c,sword,id,61999).units());
            assertEquals(1,Market.supply(c,sword,id,62000).units());
            return null;
        });
    }
}
