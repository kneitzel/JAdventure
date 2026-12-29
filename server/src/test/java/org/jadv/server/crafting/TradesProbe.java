package org.jadv.server.crafting;

import com.google.protobuf.Struct;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.trade.Merchandise;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Training, duplicate learning and competing extraction under the production ledger lock. */
public final class TradesProbe {
    /** Test only. */
    private TradesProbe() {}

    /** @param op action
     * @param type product
     * @param key intent
     * @return request */
    public static Struct job(String op,String type,UUID key) { return data("mode",op,"type",type,"key",key.toString()); }

    /** @param db server
     * @return successful miner
     * @throws Exception on interrupted release */
    public static UUID run(Database db) throws Exception {
        var accounts=new Accounts(db);
        var user=accounts.create("workers","workers-test-only",false,false,false);
        var a=accounts.getHeroes().create(user.id(),"Adele","human").id();
        var b=accounts.getHeroes().create(user.id(),"Bernd","human").id();
        var work=new org.jadv.server.crafting.Trades(accounts.getDatabase(),accounts.getPossessions());
        for (var id:List.of(a,b)) {
            var training=job("train","",UUID.randomUUID());
            work.respond(id,training,100);
            work.respond(id,training,110);
            var lookup=data("action","occupation","mode","receipt","key",org.jadv.protocol.extension.Wizard.text(training,"key"));
            assertEquals("absent",org.jadv.protocol.extension.Wizard.text(new Workshop(work).receipt(id,lookup),"state"));
            work.respond(id,job("study","shortsword",UUID.randomUUID()),120);
            db.transaction(c->{
                var old=ItemLedger.load(c);
                var goods=new Merchandise(old.stock(),id,CatalogStore.current(c));
                goods.give("manual",1,"standard");
                ItemLedger.update(c,old,goods.result());
                return null;
            });
            assertThrows(IllegalArgumentException.class,()->work.respond(id,job("study","shortsword",UUID.randomUUID()),130));
            var prepared=work.respond(id,job("start","ore",id),1000);
            var active=work.getTasks().get(id);
            assertEquals(prepared,work.respond(id,job("start","ore",id),2000));
            assertThrows(IllegalArgumentException.class,()->work.respond(id,job("start","ore",UUID.randomUUID()),2000));
            assertThrows(IllegalArgumentException.class,()->work.respond(id,job("start","wood",id),2000));
            assertEquals(active,work.getTasks().get(id));
            assertThrows(IllegalArgumentException.class,()->work.respond(id,job("gather","ore",id),2999));
            assertTrue(work.getTasks().containsKey(id));
            work.respond(id,job("cancel","ore",id),2999);
            assertFalse(work.getTasks().containsKey(id));
            work.respond(id,job("start","ore",id),1000);
        }
        // A newly acquired tool sorts first but did not start either job.
        var extra=new java.util.HashMap<UUID,String>();
        db.transaction(c->{
            var old=ItemLedger.load(c);
            var proposed=old.stock();
            for (var id:List.of(a,b)) {
                var goods=new Merchandise(proposed,id,CatalogStore.current(c));
                var original=work.getTasks().get(id).tool();
                String key=new UUID(0,extra.size()+1).toString();
                extra.put(id,key);
                goods.add(new de.jadventure.world.inventory.ItemInstance(key,"pick",null,null,id.toString(),false).crafted(original.craft()));
                assertEquals(key,Trades.tool(goods,"pick").id());
                proposed=goods.result();
            }
            ItemLedger.update(c,old,proposed);
            return null;
        });
        var signal=new CountDownLatch(1);
        UUID winner;
        try (var pool=new ProbeTasks()) {
            var left=pool.submit(()->mine(signal,work,a));
            var right=pool.submit(()->mine(signal,work,b));
            signal.countDown();
            boolean first=pool.read(left);
            assertNotEquals(first,pool.read(right));
            winner=first?a:b;
        }
        var completed=work.respond(winner,job("gather","ore",winner),3100);
        assertEquals(completed,work.respond(winner,job("start","ore",winner),3200));
        assertFalse(work.getTasks().containsKey(winner));
        assertThrows(IllegalArgumentException.class,()->work.respond(winner,job("start","wood",winner),3200));
        var query=data("action","occupation","mode","receipt","key",winner.toString());
        assertEquals("paid",org.jadv.protocol.extension.Wizard.text(new Workshop(work).receipt(winner,query),"state"));
        var stock=new Possessions(db).load();
        for (var id:List.of(a,b)) {
            var goods=new Merchandise(stock,id,1);
            assertEquals(20,goods.getPieces().remove(extra.get(id)).craft().durability());
            assertEquals(id.equals(winner)?19:20,Trades.tool(goods,"pick").craft().durability());
            assertEquals(1,goods.getPieces().values().stream().filter(p->id.toString().equals(p.owner()) && p.typeId().equals("manual")).count());
            assertEquals(id.equals(winner)?1:0,goods.getPieces().values().stream().filter(p->id.toString().equals(p.owner()) && p.typeId().equals("ore")).count());
        }
        return winner;
    }

    /** @param signal simultaneous release
     * @param work professional training
     * @param id verified hero
     * @return whether the ore was granted
     * @throws InterruptedException on shutdown */
    private static boolean mine(CountDownLatch signal,Trades work,UUID id) throws InterruptedException {
        signal.await();
        try { work.respond(id,job("gather","ore",id),3000); return true; }
        catch (IllegalArgumentException unavailable) { assertEquals("Fundstelle leer",unavailable.getMessage()); return false; }
    }

    /** @param db reopened profile
     * @param id miner
     * @throws SQLException on read failure */
    public static void reopen(Database db,UUID id) throws SQLException {
        var book=db.transaction(c->Trades.read(c,id));
        assertEquals(102,book.practice().get("Bergbau"));
        assertTrue(book.recipes().contains("shortsword"));
        book.practice().put("Bergbau",199);
        book.advance("Bergbau",30);
        assertEquals(201,book.practice().get("Bergbau"));
        book.advance("Bergbau",30);
        assertEquals(202,book.practice().get("Bergbau"));
        for (int i=0;i<200;i++) book.advance("Bergbau",30);
        assertEquals(300,book.practice().get("Bergbau"));
        assertEquals(102,db.transaction(c->Trades.read(c,id)).practice().get("Bergbau"));
    }
}
