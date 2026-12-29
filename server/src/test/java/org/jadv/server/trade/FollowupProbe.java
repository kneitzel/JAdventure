package org.jadv.server.trade;

import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.Packing;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.reward.Rewards;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.trade.MarketProbe.*;
import static org.junit.jupiter.api.Assertions.*;

/** JADV-141. A lost receiver reply must never turn private property into shared stock twice. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class FollowupProbe {
    /** Exercise private overflow, delayed delivery and disputed retries.
     * @param db verified test database
     * @throws Exception on inconsistent evidence */
    public static void run(Database db) throws Exception {
        var accounts=new Accounts(db);
        var owner=accounts.create("Seller","test-sale-recovery",false,false,false);
        var hero=accounts.getHeroes().create(owner.id(),"Seller","human").id();
        var market=accounts.getMarket();
        long now=System.currentTimeMillis()-10000;
        local(hero);
        market.getDeliveries().poll();
        assertNull(db.transaction(Followups::next));
        var arrows=seed(db,hero,now);
        var proposal=market.respond(hero,"smith",preview(line(arrows,4)),now);
        assertTrue(text(proposal,"message").contains("Bestand 2 für 2 · Rückkauf 2 für 2"));
        new LostReply(db,"cart_received",0);
        var approval=pay(proposal);
        var result=market.respond(hero,"smith",approval,now);
        assertEquals("paid",text(result,"state"));
        assertEquals(result,market.respond(hero,"smith",approval,now));
        var message=db.transaction(Followups::next);
        assertNotNull(message);
        var terms=CatalogStore.decode(message.payload(),StockOrder.class);
        assertEquals(hero,terms.hero());
        assertEquals(text(approval,"key"),terms.key().toString());
        assertEquals(java.util.List.of(new StockOrder.Line(arrows,4)),terms.lines());
        var repo=accounts.getPossessions();
        var before=repo.load();
        var remaining=new java.util.LinkedHashMap<>(before.pieces());
        remaining.values().removeIf(piece->hero.toString().equals(piece.owner()));
        var after=new de.jadventure.world.inventory.ItemStock(before.spawns(),remaining,before.vacant());
        assertThrows(IllegalStateException.class,()->repo.delete(owner.id(),hero,after));
        assertEquals(before,repo.load());
        replay(db,message,terms,now);
        LostReply.rejectRead(db,"SELECT t.payload,d.payload");
        market.getDeliveries().poll();
        assertTrue(market.getDeliveries().report.matches("Folgeaufträge 1 offen, ältester [1-9][0-9]+ ms, Klärung 0 · Zustellung ausstehend"));
        assertEquals(message,db.transaction(Followups::next));
        market.respond(hero,"smith",data("mode","menu"),now+1);
        assertNull(db.transaction(Followups::next));
        assertEquals(4,(long)db.transaction(c->Rewards.money(c,hero,0)));
        var claims=db.transaction(c->new Buyback(c,hero,"smith",now+1).getActive());
        assertEquals(1,claims.size());
        assertEquals(2,claims.getFirst().piece().units());
        assertEquals(5,db.transaction(c->Market.supply(c,Market.shared("arrow"),hero,now+1)).units());
        conflict(db,market,message,hero,now);
        assertEquals(before,repo.load());
        repo.delete(owner.id(),hero,after);
        assertTrue(accounts.getHeroes().list(owner.id()).isEmpty());
        market.getDeliveries().send(message);
        var replacement=accounts.getHeroes().create(owner.id(),"Seller","human").id();
        assertNotEquals(hero,replacement);
        conflict(db,market,message,replacement,now);
        assertEquals(5,db.transaction(c->Market.supply(c,Market.shared("arrow"),hero,now+1)).units());
    }

    /** Exhaust a non-renewing pool without leaking a partial order.
     * @param hero visitor */
    private static void local(UUID hero) {
        var supply=new LocalSupply();
        var key=UUID.randomUUID();
        assertEquals(1,supply.available("coin",1));
        assertThrows(IllegalArgumentException.class,()->supply.take(hero,key,Map.of("coin",1,"missing",1)));
        for (int i=0;i<2;i++) supply.take(hero,key,Map.of("coin",1));
        assertEquals(0,supply.available("coin",1));
        assertThrows(IllegalArgumentException.class,()->supply.take(UUID.randomUUID(),key,Map.of("coin",1)));
        assertThrows(IllegalArgumentException.class,()->supply.take(hero,UUID.randomUUID(),Map.of("coin",1)));
        assertEquals(1,new LocalSupply().available("coin",1));
    }

    /** Leave two incoming slots for a four-unit sale.
     * @param db test store
     * @param hero seller
     * @param now synthetic clock
     * @return complete stack identifier
     * @throws SQLException on storage failure */
    private static String seed(Database db,UUID hero,long now) throws SQLException {
        return db.transaction(c->{
            var old=ItemLedger.load(c);
            var proposed=new Merchandise(old.stock(),hero,CatalogStore.current(c));
            var lot=new ItemInstance(UUID.randomUUID().toString(),"arrow",null,null,hero.toString(),false,
                    new Packing.Lot(proposed.getEdition(),4,"standard"));
            proposed.add(lot);
            ItemLedger.update(c,old,proposed.result());
            Market.put(c,new Market.Pool(null,"arrow"),new Market.Supply(3,now));
            return lot.id();
        });
    }

    /** Check allocation identity and receiver idempotence independently.
     * @param db test store
     * @param message pending delivery after a successful receiver commit
     * @param terms exact original cart
     * @param now admission clock
     * @throws SQLException on storage failure */
    private static void replay(Database db,Followups.Message message,StockOrder terms,long now) throws SQLException {
        db.transaction(c->{
            ItemActions.lock(c,terms.hero());
            assertEquals(message,terms.allocate(c,now+600000));
            var changed=new StockOrder(terms.hero(),terms.key(),"other",terms.revision(),terms.wallet(),
                    terms.edition(),terms.summary(),terms.lines(),terms.transfers());
            assertThrows(IllegalArgumentException.class,()->changed.allocate(c,now));
            return null;
        });
        var bogus=new Followups.Message(terms.hero(),terms.key(),message.payload()+" ");
        assertFalse(db.transaction(bogus::receive).booleanValue());
        assertTrue(db.transaction(message::receive).booleanValue());
    }

    /** Inject a contradictory sender in this disposable database and restore the exact original for later tests.
     * @param db test store
     * @param market fresh offers must remain blocked
     * @param message completed delivery
     * @param visitor live visitor even after deletion of the seller
     * @param now admission clock
     * @throws SQLException on storage failure */
    private static void conflict(Database db,Market market,Followups.Message message,UUID visitor,long now) throws SQLException {
        var contradictory=new Followups.Message(message.hero(),message.key(),message.payload()+" ");
        market.getDeliveries().send(contradictory);
        assertThrows(SQLException.class,()->db.transaction(c->{ message.acknowledge(c,true); return null; }));
        market.getDeliveries().poll();
        assertTrue(market.getDeliveries().report.matches("Folgeaufträge 1 offen, ältester [1-9][0-9]+ ms, Klärung 1"));
        assertThrows(IllegalStateException.class,()->market.respond(visitor,"smith",data("mode","menu"),now));
        replace(db,message,message.payload());
        market.getDeliveries().poll();
        assertTrue(market.getDeliveries().report.contains("0 offen"));
    }

    /** Restore the test payload after the disagreement was detected.
     * @param db test store
     * @param message command identity
     * @param payload simulated replay
     * @throws SQLException on storage failure */
    private static void replace(Database db,Followups.Message message,String payload) throws SQLException {
        db.transaction(c->{
            try (var sql=c.prepareStatement("""
                    UPDATE game_world.cart_delivery SET state='PENDING',payload=? WHERE hero_id=? AND request_id=?
                    """)) {
                sql.setString(1,payload);
                sql.setObject(2,message.hero());
                sql.setObject(3,message.key());
                assertEquals(1,sql.executeUpdate());
            }
            return null;
        });
    }
}
