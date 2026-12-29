package org.jadv.server;

import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.combat.model.Revival;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.cluster.ClusterNode;
import org.jadv.server.cluster.adapter.PeerKeys;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;

import static org.jadv.protocol.extension.Wizard.text;
import static org.jadv.server.trade.MarketProbe.*;
import static org.junit.jupiter.api.Assertions.*;

/** Interrupt a real fenced writer with one confirmed victory, one open transaction and one lost cart reply. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class TakeoverCrash {
    /** Build the same fight in both processes from its saved attempt.
     * @param hero single participant
     * @param attempt encounter key
     * @return finished encounter */
    public static Participation.Victory victory(UUID hero,UUID attempt) {
        var fight=new Participation(attempt,false);
        fight.credit(10,hero,null,"damage",1,true);
        return fight.finish("dragon");
    }

    /** Enter the same shared fence as a game operation. The parent suspends this entire process here.
     * @param root isolated markers
     * @param db enrolled writer */
    private static void suspend(Path root,Database db) {
        var expired=assertThrows(java.sql.SQLException.class,()->db.control(c->{
            db.fence().check(c);
            try {
                Files.createFile(root.resolve("locked"));
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while (!Files.exists(root.resolve("proceed"))) {
                    assertTrue(System.nanoTime()<until);
                    Thread.sleep(10);
                }
            } catch (java.io.IOException | InterruptedException failure) {
                throw new AssertionError(failure);
            }
            return null;
        }));
        assertNotNull(expired.getSQLState());
    }

    /** Exercise only the isolated runner's enrolled meadow. Halt inside revival before a save.
     * @param args scratch directory, buyer and attempt
     * @throws Exception on unverified deployment, receipt or death */
    public static void main(String[] args) throws Exception {
        var env=System.getenv();
        LoadSeed.disposable(env,false);
        for (String profile:new String[]{"DB2","REGISTRY"}) {
            LoadSeed.disposable(java.util.Map.of("JADV_DB_URL",env.get("JADV_"+profile+"_URL"),
                    "JADV_DB_USER",env.getOrDefault("JADV_"+profile+"_USER",env.get("JADV_DB_USER")),
                    "JADV_DB_PASSWORD",env.getOrDefault("JADV_"+profile+"_PASSWORD",env.get("JADV_DB_PASSWORD")),
                    "JADV_TEST_PG_CLUSTER",env.get("JADV_TEST_PG_CLUSTER")),false);
        }
        var root=Path.of(args[0]);
        var buyer=UUID.fromString(args[1]);
        var attempt=UUID.fromString(args[2]);
        var db=new Database(env,false);
        db.retain();
        var accounts=new Accounts(db);
        var sessions=new Sessions(accounts);
        try (var node=new ClusterNode(db,sessions,PeerKeys::new)) {
            node.load();
            sessions.start();
            node.publish();
            suspend(root,db);
            var actor=accounts.create("Fallen","fallen-test-only",false,false,false);
            var hero=accounts.getHeroes().create(actor.id(),"Liane","human","paladin");
            var worlds=sessions.getWorlds();
            var id=hero.id();
            worlds.enter(hero,new org.jadv.protocol.model.Race("human","Mensch","",180,43,100,100,"human",true));
            var party=worlds.party(id);
            party.abilities(id).adjust("Leben",-1_000_000,System.currentTimeMillis());
            worlds.tick(true);
            assertEquals(Revival.Phase.DEAD,party.abilities(id).life().phase());
            party.offer(id,"Tempel",Revival.Route.TEMPLE);
            var offer=party.choices(id).getFirst().id();
            assertTrue(db.transaction(c->Rewards.book(c,victory(buyer,attempt),101,
                    System.currentTimeMillis(),new java.util.Random(1))).fresh());
            var proposal=accounts.getMarket().respond(buyer,"smith",preview(line("ore",1)),System.currentTimeMillis());
            Files.writeString(root.resolve("cart"),text(proposal,"key"));
            Files.writeString(root.resolve("fallen"),id.toString());
            var entered=new CountDownLatch(1);
            Thread.ofVirtual().start(()->{
                try {
                    db.transaction(c->{
                        Rewards.book(c,victory(id,UUID.randomUUID()),101,System.currentTimeMillis(),new java.util.Random(2));
                        entered.countDown();
                        try { Thread.sleep(15_000); }
                        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                        throw new java.sql.SQLException("Uncommitted fight");
                    });
                } catch (java.sql.SQLException failed) { /* A returned transaction cannot establish the expected crash. */ }
            });
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            var lost=new LostReply(db,"item_receipt",0);
            lost.after=()->party.revive(id,offer,(location,body)->Runtime.getRuntime().halt(41));
            accounts.getMarket().respond(buyer,"smith",pay(proposal),System.currentTimeMillis());
            fail("Missing purchase or revival boundary");
        } finally { db.release(); }
    }
}
