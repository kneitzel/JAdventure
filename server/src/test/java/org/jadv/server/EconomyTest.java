package org.jadv.server;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Domain regression on a fresh H2 file and optionally the dedicated disposable PostgreSQL cluster. */
@Tag("JADV-117") @Tag("JADV-116") @Tag("JADV-115") @Tag("JADV-114") @Tag("JADV-113") @Tag("JADV-112") @Tag("JADV-111") @Tag("JADV-110")
final class EconomyTest {
    /** Created by JUnit. */
    EconomyTest() {}

    /** @param directory isolated file storage
     * @throws Exception on database failure */
    @Test void storage(@TempDir Path directory) throws Exception {
        run(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("inventory").toString()));
        String port=System.getenv("JADV_TEST_ECONOMY_PORT");
        if (port!=null) {
            run(Map.of("JADV_DB_PROFILE","postgresql","JADV_DB_USER","jadv",
                    "JADV_DB_URL","jdbc:postgresql://127.0.0.1:"+Integer.parseInt(port)+"/jadv_test",
                    "JADV_TEST_PG_CLUSTER",System.getenv("JADV_TEST_PG_CLUSTER"),
                    "JADV_DB_PASSWORD",System.getenv("JADV_TEST_PG_PASSWORD")));
        }
    }

    /** @param settings authoritatively isolated test profile
     * @throws Exception on persistence failure */
    private void run(Map<String,String> settings) throws Exception {
        if ("postgresql".equals(settings.get("JADV_DB_PROFILE"))) LoadSeed.disposable(settings,true);
        var db=new Database(settings);
        try {
            db.initialize();
            var accounts=new Accounts(db);
            var user=accounts.create("traders","traders-test-only",false,false,false);
            var first=accounts.heroes.create(user.id(),"Asta","human");
            var second=accounts.heroes.create(user.id(),"Bruno","human");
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
            System.out.println("EconomyTest passed on "+settings.get("JADV_DB_PROFILE"));
        } finally {
            db.release();
        }
    }
}
