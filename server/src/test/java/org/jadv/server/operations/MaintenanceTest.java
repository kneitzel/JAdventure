package org.jadv.server.operations;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.booking.PersistenceProbe;
import org.jadv.server.content.Frontier;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.session.facade.SessionsTest;
import org.jadv.server.trade.Market;
import org.jadv.server.trade.MarketProbe;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.server.operations.Orders.*;
import static org.junit.jupiter.api.Assertions.*;

/** Controlled timing, actor checks and a failed final checkpoint during a sealed fight. */
@Tag("JADV-156")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class MaintenanceTest {
    /** Common changes cannot accidentally drain only one server. */
    @Test void scope() {
        var host=UUID.randomUUID();
        var plan=new Maintenance(1,UUID.randomUUID(),Maintenance.Scope.SERVER,"main",host,700000,"",null);
        assertTrue(plan.covers("extra",host));
        assertFalse(plan.covers("main",UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class,()->Maintenance.Request.parse("SERVER,600,0,COMMON"));
        assertThrows(IllegalArgumentException.class,()->Maintenance.Request.parse("INSTANCE,600,0,COMMON"));
        assertThrows(IllegalArgumentException.class,()->Maintenance.Request.parse("INSTANCE,0,0,COMPATIBLE"));
        assertEquals(600,Maintenance.Request.parse("SERVER,600,0,COMPATIBLE").seconds());
        assertTrue(Maintenance.Request.parse("DEPLOYMENT,600,0,COMMON").common());
    }

    /** Interrupt the reply to a committed purchase and repeat the stop against the original receipt.
     * @param tmp new database
     * @throws Exception on duplicate payment or a premature checkpoint */
    @Test void purchase(@TempDir Path tmp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",tmp.resolve("cart").toString()));
        db.initialize();
        db.retain();
        var accounts=new Accounts(db);
        var sessions=new Sessions(accounts);
        try (var tasks=new ProbeTasks()) {
            var admin=accounts.create("Operator","administrator-test",false,true,false);
            var token=PersistenceProbe.enter(accounts,sessions,"Maike");
            var hero=sessions.active(token).selected();
            db.transaction(c->Rewards.money(c,hero,5000));
            var request=PersistenceProbe.confirm(sessions,token,MarketProbe.line("ore",1));
            String key="cart-"+org.jadv.protocol.extension.Wizard.text(request,"key");
            var target=sessions.getOperations().target();
            var fault=new LostReply(db,"item_receipt",1);
            fault.resume=new java.util.concurrent.CountDownLatch(1);
            var payment=tasks.submit(()->assertThrows(Market.Unconfirmed.class,()->sessions.belongings(token,request)));
            Maintenance plan;
            try {
                assertTrue(fault.committing.await(4,java.util.concurrent.TimeUnit.SECONDS));
                long now=System.currentTimeMillis();
                plan=db.transaction(c->{
                    Monitor.publish(c,new Monitor.Sample(now,target,0,0,"","","",Set.of()));
                    var order=create(c,admin,now,Verb.MAINTAIN,"Test",target,0,"DEPLOYMENT,1,0,COMMON");
                    confirm(c,admin,order.id(),now,target);
                    return Maintenance.read(c,false);
                });
                assertFalse(sessions.service(plan,now));
                assertThrows(IllegalStateException.class,()->sessions.service(plan,plan.due()));
            } finally { fault.resume.countDown(); }
            assertNotNull(tasks.read(payment));
            long limit=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(6);
            while (true) {
                accounts.getMarket().getDeliveries().poll();
                try {
                    assertTrue(sessions.service(plan,plan.due()+1000));
                    break;
                } catch (IllegalStateException pending) {
                    if (System.nanoTime()>=limit) throw pending;
                    db.transaction(c->{ assertTrue(plan.summary(c).contains("FEHLGESCHLAGEN")); return null; });
                    Thread.sleep(100);
                }
            }
            assertTrue(sessions.service(plan,plan.due()+2000));
            assertNotNull(accounts.getPossessions().receipt(hero,key));
            assertEquals(4970,db.transaction(c->Rewards.money(c,hero,0)).longValue());
        } finally {
            try { sessions.halt(); }
            finally { db.release(); }
        }
    }

    /** Announce to a real participant and roll back just the synchronous checkpoint.
     * @param tmp empty store
     * @throws Exception on unanticipated storage failure */
    @Test void retry(@TempDir Path tmp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",tmp.resolve("scheduled").toString()));
        db.initialize();
        db.retain();
        var accounts=new Accounts(db);
        var sessions=new Sessions(accounts);
        try {
            var admin=accounts.create("Operator","administrator-test",false,true,false);
            accounts.create("Player","player-test-only",false,false,false);
            var token=sessions.login("Player","player-test-only",false).token();
            var hero=sessions.roster(token,"create",Roster.command("Karla","human",null).choose("paladin")).heroes().getFirst();
            sessions.roster(token,"enter",Roster.command("","",hero.id()));
            var first=Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero.id());
            assertEquals(Frontier.ID,sessions.roster(token,"journey",first).level());
            var journey=Roster.command(UUID.randomUUID().toString(),Frontier.ID,hero.id());
            assertEquals("drachenwiese",sessions.roster(token,"journey",journey).level());
            var target=sessions.getOperations().target();
            var now=System.currentTimeMillis();
            var check=new java.util.concurrent.atomic.AtomicReference<UUID>();
            var plan=db.transaction(c->{
                Monitor.publish(c,new Monitor.Sample(now,target,0,0,"","","",Set.of()));
                var pending=create(c,admin,now,Verb.RECHECK,"Test",target,0,"");
                assertEquals(Outcome.AUSSTEHEND,confirm(c,admin,pending.id(),now,target).outcome());
                check.set(pending.id());
                var late=create(c,admin,now,Verb.RECHECK,"Test",target,0,"");
                var order=create(c,admin,now,Verb.MAINTAIN,"Test",target,0,"DEPLOYMENT,600,0,COMMON");
                var accepted=confirm(c,admin,order.id(),now,target);
                assertEquals(Outcome.SOLL,accepted.outcome());
                assertEquals(accepted,confirm(c,admin,order.id(),now,target));
                assertEquals(Outcome.VERALTET,confirm(c,admin,late.id(),now,target).outcome());
                assertThrows(IllegalArgumentException.class,()->create(c,admin,now,Verb.MAINTAIN,"Test",target,0,"SERVER,600,0,COMPATIBLE"));
                return Maintenance.read(c,false);
            });
            assertTrue(plan.due()>=now+600_000);
            assertFalse(sessions.service(plan,now));
            assertFalse(sessions.admitting());
            assertEquals("drachenwiese",sessions.roster(token,"journey",journey).level());
            assertThrows(IllegalStateException.class,()->sessions.roster(token,"journey",
                    Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero.id())));
            SessionsTest.seal(sessions,hero.id());
            var loop=sessions.getWorlds().area(hero.id()).loop();
            loop.hold(true);
            var frame=org.jadv.protocol.codec.AccountPacket.command(1,"frame","","","","");
            var notice=sessions.play(token,frame,new org.jadv.protocol.sync.Updates()).frame().notice();
            assertTrue(notice.contains("Wartung"));
            assertTrue(notice.contains("pausiert"));
            loop.hold(false);
            assertThrows(IllegalStateException.class,()->sessions.login("Operator","administrator-test",false));
            assertTrue(plan.notice(now).contains("Wartung"));
            assertTrue(plan.notice(plan.due()-300_000).contains("fünf Minuten"));
            assertTrue(plan.notice(plan.due()-60_000).contains("eine Minute"));
            sessions.lost(token);
            assertEquals(hero.id(),sessions.resume(token).roster().selected());
            assertFalse(sessions.service(plan,plan.due()-1));
            db.transaction(c->{
                try (var sql=c.createStatement()) {
                    long previous;
                    try (var r=sql.executeQuery("SELECT MAX(revision) FROM game_world.checkpoint_head")) {
                        assertTrue(r.next());
                        previous=r.getLong(1);
                    }
                    sql.execute("ALTER TABLE game_world.checkpoint_head ADD CONSTRAINT refuse_save CHECK(revision<="+previous+")");
                }
                return null;
            });
            assertThrows(IllegalStateException.class,()->sessions.service(plan,plan.due()));
            assertEquals(Outcome.VERALTET,db.transaction(c->find(c,check.get()).outcome()));
            var failure=assertThrows(IllegalStateException.class,()->sessions.service(plan,plan.due()));
            assertEquals("Position nicht gespeichert.",failure.getCause().getMessage());
            assertFalse(sessions.opened("extra",()->{}));
            assertFalse(sessions.getWorlds().party(hero.id()).sealed());
            assertThrows(IllegalStateException.class,db::allowStart);
            db.transaction(c->{
                assertTrue(plan.summary(c).contains("FEHLGESCHLAGEN"));
                try (var sql=c.createStatement()) { sql.execute("ALTER TABLE game_world.checkpoint_head DROP CONSTRAINT refuse_save"); }
                return null;
            });
            assertTrue(sessions.service(plan,plan.due()+1000));
            assertTrue(sessions.service(plan,plan.due()+2000));
            db.transaction(c->{
                assertTrue(plan.summary(c).contains("GESICHERT"));
                try (var sql=c.createStatement();var r=sql.executeQuery("SELECT count(*) FROM game_world.victory")) {
                    assertTrue(r.next());
                    assertEquals(0,r.getLong(1));
                }
                return null;
            });
        } finally {
            try { sessions.halt(); }
            finally { db.release(); }
        }
    }
}
