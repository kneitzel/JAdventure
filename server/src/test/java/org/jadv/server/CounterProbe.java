package org.jadv.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.cluster.ClusterNode;
import org.jadv.server.cluster.adapter.PeerKeys;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;

import static org.jadv.protocol.extension.Wizard.text;
import static org.jadv.server.trade.MarketProbe.*;
import static org.junit.jupiter.api.Assertions.*;

/** Two distinct market processes sharing only the PostgreSQL ledger and a test start signal. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class CounterProbe {
    /** Race independent JVMs for the last sword and identify its owner after replay.
     * @param root isolated test directory
     * @param f restricted deployment
     * @param accounts test accounts on the booking profile
     * @throws Exception on a lost receipt or duplicated last unit */
    public static void compete(Path root,ZoneFixture f,Accounts accounts) throws Exception {
        var user=accounts.create("Traders","traders-test-only",false,false,false);
        var a=accounts.getHeroes().create(user.id(),"Asta","human").id();
        var b=accounts.getHeroes().create(user.id(),"Bruno","human").id();
        for (var id:java.util.List.of(a,b)) {
            accounts.getDatabase().transaction(c->Rewards.money(c,id,2000));
            var proposal=accounts.getMarket().respond(id,"smith",preview(line("ore",1)),200);
            assertEquals("paid",text(accounts.getMarket().respond(id,"smith",pay(proposal),300),"state"));
        }
        long before=accounts.getDatabase().transaction(c->Rewards.money(c,a,0)+Rewards.money(c,b,0));
        var x=f.counter(f.meadow,a,"smith");
        var y=f.counter(f.frontier,b,"other");
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);
        while (!Files.exists(root.resolve("smith")) || !Files.exists(root.resolve("other"))) {
            assertTrue(x.isAlive() && y.isAlive() && System.nanoTime()<until,"Counter preparation failed");
            Thread.sleep(25);
        }
        Files.createFile(root.resolve("go"));
        for (var child:java.util.List.of(x,y)) {
            assertTrue(child.waitFor(18,TimeUnit.SECONDS));
            assertEquals(0,child.exitValue());
        }
        assertNotEquals(Files.exists(root.resolve("smith.paid")),Files.exists(root.resolve("other.paid")));
        var pieces=new Possessions(accounts.getDatabase()).load().pieces().values();
        var winner=Files.exists(root.resolve("smith.paid"))?a:b;
        var buyers=java.util.Set.of(a.toString(),b.toString());
        var owners=pieces.stream().filter(p->p.owner()!=null && buyers.contains(p.owner()) && p.typeId().equals("sword"))
                .map(p->p.owner()).toList();
        assertEquals(java.util.List.of(winner.toString()),owners);
        long after=accounts.getDatabase().transaction(c->Rewards.money(c,a,0)+Rewards.money(c,b,0));
        assertEquals(1000,before-after);
    }

    /** Wait for both real counters to prepare before accepting the payment.
     * @param args private marker directory, synthetic hero and shop
     * @throws Exception on an unverified profile, missing start signal or invalid purchase */
    public static void main(String[] args) throws Exception {
        var env=System.getenv();
        LoadSeed.disposable(env,false);
        LoadSeed.disposable(java.util.Map.of("JADV_DB_URL",env.get("JADV_DB2_URL"),"JADV_DB_USER",env.get("JADV_DB2_USER"),
                "JADV_DB_PASSWORD",env.get("JADV_DB2_PASSWORD"),"JADV_TEST_PG_CLUSTER",env.get("JADV_TEST_PG_CLUSTER")),false);
        var root=Path.of(args[0]);
        var hero=UUID.fromString(args[1]);
        var shop=args[2];
        var db=new Database(env,false);
        db.retain();
        var accounts=new Accounts(db);
        var sessions=new Sessions(accounts);
        try (var node=new ClusterNode(db,sessions,PeerKeys::new)) {
            node.load();
            sessions.start();
            node.publish();
            var proposal=accounts.getMarket().respond(hero,shop,preview(line("sword",1)),1000);
            var approval=pay(proposal);
            Files.createFile(root.resolve(shop));
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);
            while (!Files.exists(root.resolve("go"))) {
                assertTrue(System.nanoTime()<until);
                Thread.sleep(10);
            }
            try {
                var response=accounts.getMarket().respond(hero,shop,approval,2000);
                assertEquals("paid",text(response,"state"));
                assertEquals(response,accounts.getMarket().respond(hero,shop,approval,2010));
                Files.createFile(root.resolve(shop+".paid"));
            } catch (IllegalArgumentException sold) { assertEquals("Vorrat erschöpft",sold.getMessage()); }
            node.drain();
            sessions.stop();
            node.release();
        } finally { db.release(); }
    }
}
