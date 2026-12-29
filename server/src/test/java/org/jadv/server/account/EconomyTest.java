package org.jadv.server.account;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.CounterCrash;
import org.jadv.server.TestProfiles;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.booking.PersistenceProbe;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.crafting.TradesProbe;
import org.jadv.server.crafting.WorkshopProbe;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.StockProbe;
import org.jadv.server.reward.Rewards;
import org.jadv.server.social.Factions;
import org.jadv.server.social.FactionsProbe;
import org.jadv.server.trade.BuybackProbe;
import org.jadv.server.trade.CircuitProbe;
import org.jadv.server.trade.ExchangeProbe;
import org.jadv.server.trade.FollowupProbe;
import org.jadv.server.trade.MarketProbe;
import org.jadv.server.trade.Merchandise;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Domain regression on a fresh H2 file and optionally the dedicated disposable PostgreSQL cluster. */
@Tag("JADV-142") @Tag("JADV-141") @Tag("JADV-117") @Tag("JADV-116") @Tag("JADV-115") @Tag("JADV-114") @Tag("JADV-113") @Tag("JADV-112") @Tag("JADV-111") @Tag("JADV-110")
final class EconomyTest {
    /** Created by JUnit. */
    EconomyTest() {}

    /** @param directory isolated file storage
     * @throws Exception on database failure */
    @Test void storage(@TempDir Path directory) throws Exception {
        TestProfiles.run(directory,"JADV_TEST_ECONOMY_PORT",this::run);
    }

    /** @param settings authoritatively isolated test profile
     * @throws Exception on persistence failure */
    private void run(Map<String,String> settings) throws Exception {
        var db=new Database(settings);
        try {
            db.initialize();
            var accounts=new Accounts(db);
            var user=accounts.create("traders","traders-test-only",false,false,false);
            var first=accounts.getHeroes().create(user.id(),"Asta","human");
            var second=accounts.getHeroes().create(user.id(),"Bruno","human");
            var id=first.id();
            db.transaction(c->Rewards.money(c,id,Long.MAX_VALUE));
            var current=db;
            org.junit.jupiter.api.Assertions.assertThrows(ArithmeticException.class,
                    ()->current.transaction(c->Rewards.money(c,id,1)));
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    ()->current.transaction(c->Rewards.money(c,second.id(),-1)));
            db.release();
            db=new Database(settings);
            db.initialize();
            long amount=db.transaction(c->Rewards.money(c,id,0));
            org.junit.jupiter.api.Assertions.assertEquals(Long.MAX_VALUE,amount);
            db.transaction(c->Rewards.money(c,id,-Long.MAX_VALUE));
            MarketProbe.run(db,id,second.id());
            db.release();
            db=new Database(settings);
            db.initialize();
            MarketProbe.reopen(db,id);
            var items=BuybackProbe.sell(db,id);
            db.release();
            db=new Database(settings);
            db.initialize();
            BuybackProbe.restore(db,id,second.id(),items);
            ExchangeProbe.run(db);
            var miner=TradesProbe.run(db);
            db.release();
            db=new Database(settings);
            db.initialize();
            TradesProbe.reopen(db,miner);
            var series=WorkshopProbe.write(db,miner);
            db.release();
            db=new Database(settings);
            db.initialize();
            WorkshopProbe.read(db,miner,series);
            var circuit=CircuitProbe.run(db);
            db.release();
            db=new Database(settings);
            db.initialize();
            circuit.end(db);
            FactionsProbe.run(db,circuit.maker());
            db.release();
            db=new Database(settings);
            db.initialize();
            var state=db.transaction(c->Factions.read(c,circuit.maker()));
            org.junit.jupiter.api.Assertions.assertEquals(610,state.get("dorf").points());
            org.junit.jupiter.api.Assertions.assertNull(state.get("dorf").rank());
            db.release();
            var bounded=new java.util.HashMap<>(settings);
            bounded.put("JADV_DB_POOL_SIZE","2");
            db=new Database(bounded);
            db.initialize();
            var payment=PersistenceProbe.run(db);
            db.release();
            db=new Database(settings);
            db.initialize();
            payment.verify(db);
            var check=MarketProbe.views(db);
            db.release();
            db=new Database(settings);
            db.initialize();
            check.verify(db);
            StockProbe.exercise(db,check.hero());
            FollowupProbe.run(db);
            if ("postgresql".equals(settings.get("JADV_DB_PROFILE"))) CounterCrash.run(settings,db);
            System.out.println("EconomyTest passed on "+settings.get("JADV_DB_PROFILE"));
        } finally {
            db.release();
        }
    }

    /** An acknowledged payment releases only its own preparation after a lost commit reply.
     * @param directory isolated H2 file
     * @throws Exception if setup or the receipt lookup fails */
    @Test @Tag("JADV-114") @Tag("JADV-115") void paidWork(@TempDir Path directory) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("lost").toString()));
        try {
            db.initialize();
            var accounts=new Accounts(db);
            var user=accounts.create("miner","release-test-only",false,false,false);
            var id=accounts.getHeroes().create(user.id(),"Adele","human").id();
            var trade=new org.jadv.server.crafting.Trades(accounts.getDatabase(),accounts.getPossessions());
            var forge=new org.jadv.server.crafting.Workshop(trade);
            trade.respond(id,TradesProbe.job("train","",UUID.randomUUID()),100);
            trade.respond(id,TradesProbe.job("study","shortsword",UUID.randomUUID()),120);
            db.transaction(c->{
                var old=ItemLedger.load(c);
                var goods=new Merchandise(old.stock(),id,CatalogStore.current(c));
                goods.give("ore",6,"standard");
                goods.give("wood",3,"standard");
                ItemLedger.update(c,old,goods.result());
                return null;
            });
            var key=UUID.randomUUID();
            trade.respond(id,TradesProbe.job("start","ore",key),8000);
            new LostReply(db,"item_receipt",0);
            assertThrows(IllegalStateException.class,()->trade.respond(id,TradesProbe.job("gather","ore",key),10000));
            var query=data("action","occupation","mode","receipt","key",key.toString());
            assertEquals("paid",text(forge.receipt(id,query),"state"));
            assertFalse(trade.getTasks().containsKey(id));
            var later=UUID.randomUUID();
            trade.respond(id,TradesProbe.job("start","wood",later),11000);
            forge.receipt(id,query);
            assertEquals(later,trade.getTasks().get(id).key());
            trade.respond(id,TradesProbe.job("cancel","wood",later),11001);
            var series=UUID.randomUUID();
            var finish=WorkshopProbe.start(forge,id,series,1,"white","",12000);
            var receipt=data("action","workshop","mode","receipt","key",series.toString(),"unit",1);
            assertEquals("absent",text(forge.receipt(id,receipt),"state"));
            new LostReply(db,"item_receipt",0);
            assertThrows(IllegalStateException.class,()->forge.respond(id,finish,14000));
            assertEquals("paid",text(forge.receipt(id,receipt),"state"));
            assertFalse(forge.getActive().containsKey(id));
            assertTrue(accounts.getPossessions().getEvents().getReserved().isEmpty());
            WorkshopProbe.start(forge,id,series,2,"white","",14001);
            forge.receipt(id,receipt);
            assertEquals(2,forge.getActive().get(id).unit());
            assertFalse(accounts.getPossessions().getEvents().getReserved().isEmpty());
        } finally { db.release(); }
    }
}
