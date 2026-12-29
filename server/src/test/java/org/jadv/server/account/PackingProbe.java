package org.jadv.server.account;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.ProbeTasks;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.Possessions;

import static org.junit.jupiter.api.Assertions.*;

/** Cross-profile checks of the material ledger, historical quantity and racing pickups. */
public final class PackingProbe {
    /** Test utility. */
    private PackingProbe() {}

    /** @param db disposable account database
     * @throws Exception on inconsistent DB state or timeout */
    public static void exercise(Database db) throws Exception {
        var accounts=new Accounts(db);
        var account=accounts.create("porter","only-for-local-tests",false,false,false);
        var a=accounts.getHeroes().create(account.id(),"Träger","human").id();
        var b=accounts.getHeroes().create(account.id(),"Bote","human").id();
        var repo=accounts.getPossessions();
        var base=repo.load();
        var entries=new HashMap<>(base.pieces());
        long version=db.transaction(CatalogStore::current);
        String x=UUID.randomUUID().toString(), y=UUID.randomUUID().toString();
        entries.put(x,new ItemInstance(x,"potion",null,null,a.toString(),false,new Packing.Lot(version,17,"")));
        var ground=new ItemInstance(y,"potion",new Point(15,15),null,null,false,new Packing.Lot(version,3,""));
        entries.put(y,ground);
        var stock=new ItemStock(base.spawns(),entries,base.vacant());
        assertTrue(repo.commit(stock,null,null));
        var order=new InventoryOrder(a,"fill","take",y,0);
        var filled=stock.take(ground,a.toString(),1000);
        var stale=new Possessions(db);
        var before=stale.load();
        assertEquals(0,stale.revision(a));
        assertTrue(repo.transfer(filled,order,1000,"Aufgenommen"));
        var retry=new InventoryOrder(a,"again","take",y,-1);
        assertThrows(IllegalStateException.class,()->stale.transfer(before.take(ground,a.toString(),1000),retry,1000,"Noch einmal"));
        assertEquals(1,stale.revision(a));
        assertFalse(repo.transfer(filled,order,1001,"Aufgenommen"));
        assertEquals(Map.of(x,20),repo.prior(order).amounts());
        var split=Packing.transfer(filled,x,a.toString(),b.toString(),7,Packing.DEFAULT);
        assertTrue(repo.commit(split,null,null));
        assertEquals(split,new Possessions(db).load());
        assertEquals(13,split.pieces().get(x).units());
        assertEquals(Map.of(x,20),new Possessions(db).receipt(a,"fill").amounts());
        entries=new HashMap<>(split.pieces());
        var key=UUID.randomUUID().toString();
        var last=new ItemInstance(key,"potion",new Point(15,15),null,null,false,new Packing.Lot(version,1,""));
        entries.put(key,last);
        var shared=new ItemStock(base.spawns(),entries,base.vacant());
        assertTrue(repo.commit(shared,null,null));
        try (var pool=new ProbeTasks()) {
            var gate=new CyclicBarrier(2);
            var results=java.util.List.of(a,b).stream().map(hero->pool.submit(()->{
                var independent=new Possessions(db);
                var seen=independent.load();
                var input=new InventoryOrder(hero,"race","take",key,-1);
                gate.await(5,TimeUnit.SECONDS);
                try {
                    return independent.transfer(seen.take(last,hero.toString(),1002),input,1002,"Aufgenommen");
                } catch (IllegalStateException conflict) {
                    if (!(conflict.getCause() instanceof java.sql.SQLException sql) || !"JA004".equals(sql.getSQLState())) throw conflict;
                    return false;
                }
            })).toList();
            assertNotEquals(pool.read(results.getFirst()),pool.read(results.getLast()));
        }
        var result=repo.load();
        assertFalse(result.pieces().containsKey(key));
        assertEquals(5250,Packing.grams(result,a.toString())+Packing.grams(result,b.toString()));
        assertNotEquals(repo.receipt(a,"race")==null,repo.receipt(b,"race")==null);
        assertTrue(repo.commit(base,null,null));
    }
}
