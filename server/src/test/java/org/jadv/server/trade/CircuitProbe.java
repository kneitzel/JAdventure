package org.jadv.server.trade;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.Packing;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.crafting.TradesProbe;
import org.jadv.server.crafting.WorkshopProbe;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.reward.Rewards;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.trade.ExchangeProbe.send;
import static org.jadv.server.trade.MarketProbe.*;
import static org.junit.jupiter.api.Assertions.*;

/** Follow a single forged piece through each custodian.
 * @param maker original owner
 * @param buyer acquiring character
 * @param sword original identifier
 * @param done final receipt request */
public record CircuitProbe(UUID maker,UUID buyer,String sword,Struct done) {
    /** @param db isolated profile
     * @param owner private stock
     * @param type template
     * @return all matching pieces */
    public static List<ItemInstance> pieces(Database db,UUID owner,String type) {
        return new Possessions(db).load().pieces().values().stream()
                .filter(p->owner.toString().equals(p.owner()) && p.typeId().equals(type)).toList();
    }

    /** @param db current profile
     * @param a maker
     * @param b buyer
     * @param first maker balance
     * @param second buyer balance
     * @throws SQLException on read failure */
    static void money(Database db,UUID a,UUID b,long first,long second) throws SQLException {
        db.transaction(c->{
            assertEquals(first,Rewards.money(c,a,0));
            assertEquals(second,Rewards.money(c,b,0));
            return null;
        });
    }

    /** @param db isolated profile
     * @return reference for reopen
     * @throws Exception on storage or concurrency failure */
    public static CircuitProbe run(Database db) throws Exception {
        var service=new Accounts(db);
        var user=service.create("circuit","circuit-test-only",false,false,false);
        var a=service.getHeroes().create(user.id(),"Fiona","human").id();
        var b=service.getHeroes().create(user.id(),"Tessa","human").id();
        db.transaction(c->Rewards.money(c,b,1000));
        var jobs=new org.jadv.server.crafting.Trades(service.getDatabase(),service.getPossessions());
        jobs.respond(a,TradesProbe.job("train","",UUID.randomUUID()),500000);
        jobs.respond(a,TradesProbe.job("study","shortsword",UUID.randomUUID()),500010);
        long now=510000;
        for (String material:List.of("ore","wood","ore")) {
            UUID id=UUID.randomUUID();
            jobs.respond(a,TradesProbe.job("start",material,id),now);
            var release=TradesProbe.job("gather",material,id);
            assertEquals(jobs.respond(a,release,now+2000),jobs.respond(a,release,now+2001));
            now+=12000;
        }
        assertEquals(2,pieces(db,a,"ore").size());
        var w=new org.jadv.server.crafting.Workshop(jobs);
        var forge=WorkshopProbe.start(w,a,UUID.randomUUID(),1,"white","",550000);
        assertEquals(w.respond(a,forge,552000),w.respond(a,forge,552100));
        assertTrue(pieces(db,a,"ore").isEmpty() && pieces(db,a,"wood").isEmpty());
        var blade=pieces(db,a,"sword").getFirst();
        assertNull(blade.craft().binding().key());
        String id=blade.id();
        var ex=service.getExchange();
        var invite=send(ex,a,b,"invite",null,0,null,0);
        var offer=send(ex,a,null,"edit",invite,0,id,1);
        send(ex,a,null,"sign",offer,0,null,0);
        var revised=send(ex,b,null,"edit",offer,25,null,0);
        assertThrows(IllegalArgumentException.class,()->send(ex,a,null,"sign",offer,0,null,0));
        money(db,a,b,0,1000);
        send(ex,b,null,"sign",revised,0,null,0);
        send(ex,a,null,"sign",revised,0,null,0);
        money(db,a,b,25,975);
        var bought=pieces(db,b,"sword").getFirst();
        assertEquals(id,bought.id());
        assertEquals(blade.craft(),bought.craft());
        for (boolean deposit:List.of(true,false)) {
            db.transaction(c->{
                var old=ItemLedger.load(c);
                ItemLedger.update(c,old,Custody.bank(old.stock(),b,id,deposit,true,false,40,Packing.DEFAULT));
                return null;
            });
            assertEquals(bought.placed(false,deposit?"bank":null),pieces(db,b,"sword").getFirst());
        }
        var shop=service.getMarket();
        var cart=shop.respond(b,"smith",preview(line("ore",1),line("arrow",1)),560000);
        service.getDialogue().attitude(b,Conditions.Grade.FRIENDLY_III);
        var adjusted=shop.respond(b,"smith",pay(cart),560010);
        assertEquals("preview",text(adjusted,"state"));
        money(db,a,b,25,975);
        assertEquals("paid",text(shop.respond(b,"smith",pay(adjusted),560020),"state"));
        money(db,a,b,25,944);
        db.transaction(c->{
            var old=ItemLedger.load(c);
            assertEquals(4,Market.supply(c,Market.OFFERS.get(1),a,560020).units());
            var goods=new Merchandise(old.stock(),b,CatalogStore.current(c));
            goods.getPieces().put(id,bought.crafted(bought.craft().spend(1,0)));
            ItemLedger.update(c,old,goods.result());
            return null;
        });
        assertEquals(bought.craft().durability()-1,pieces(db,b,"sword").getFirst().craft().durability());
        w.respond(b,WorkshopProbe.start(w,b,UUID.randomUUID(),1,"repair",id,561000),563000);
        assertEquals(bought,pieces(db,b,"sword").getFirst());
        assertTrue(pieces(db,b,"ore").isEmpty());
        var gate=new CountDownLatch(1);
        try (var pool=new ProbeTasks()) {
            var results=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i=0;i<2;i++) {
                var counter=new Accounts(db).getMarket();
                var accept=pay(counter.respond(b,"smith",preview(line(id,1)),565000));
                results.add(pool.submit(()->{
                    gate.await();
                    Struct result;
                    try { result=counter.respond(b,"smith",accept,566000); }
                    catch (IllegalArgumentException unavailable) { return false; }
                    assertEquals("paid",text(result,"state"));
                    assertEquals(result,counter.respond(b,"smith",accept,566100));
                    return true;
                }));
            }
            gate.countDown();
            assertNotEquals(pool.read(results.getFirst()),pool.read(results.getLast()));
        }
        money(db,a,b,25,1544);
        assertTrue(pieces(db,b,"sword").isEmpty());
        var restore=shop.respond(b,"smith",preview(line("back/"+id,1)),570000);
        shop.respond(b,"smith",pay(restore),570001);
        assertEquals(bought,pieces(db,b,"sword").getFirst());
        money(db,a,b,25,944);
        var finish=WorkshopProbe.start(w,b,UUID.randomUUID(),1,"salvage",id,571000);
        w.respond(b,finish,573000);
        var state=new CircuitProbe(a,b,id,finish);
        state.end(db);
        return state;
    }

    /** @param db original or reopened profile
     * @throws SQLException on inconsistent storage */
    public void end(Database db) throws SQLException {
        var reopened=new Accounts(db);
        new org.jadv.server.crafting.Workshop(new org.jadv.server.crafting.Trades(db,reopened.getPossessions())).respond(buyer,done,574000);
        money(db,maker,buyer,25,944);
        assertFalse(new Possessions(db).load().pieces().containsKey(sword));
        assertEquals(1,pieces(db,buyer,"ore").stream().mapToInt(ItemInstance::units).sum());
        assertEquals(1,pieces(db,buyer,"arrow").size());
        var hammer=pieces(db,maker,"hammer").getFirst().craft();
        assertEquals(9,hammer.durability());
        assertEquals(maker,hammer.binding().key());
    }
}
