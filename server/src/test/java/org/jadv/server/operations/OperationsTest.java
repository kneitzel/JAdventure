package org.jadv.server.operations;

import de.jadventure.world.simulation.Events;
import de.jadventure.world.simulation.model.TurnPhase;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.Village;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.server.operations.Orders.*;
import static org.junit.jupiter.api.Assertions.*;

/** Controlled-time operational counterexamples. */
@Tag("JADV-155")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class OperationsTest {
    /** Stop at either hard bound even without a later event. Never serialize a payload. */
    @Test void bounded() {
        var time=new java.util.concurrent.atomic.AtomicLong();
        UUID key=UUID.randomUUID();
        var trace=new EventTrace();
        var timed=new Recording(UUID.randomUUID(),"#"+key,time::get);
        trace.recording=timed;
        var stamp=new Events.Stamp(UUID.randomUUID(),2,7,TurnPhase.INPUT);
        var root=new Events.Reference(stamp.instance(),2,1);
        var event=new Events.Event(1,0,1,0,new Events.Paid(key),stamp,root,null);
        var alarm=event.child(2,new Events.Alarm("SECRET_CHAT_MARKER"),stamp);
        var assignment=Village.workshop(Map.of());
        trace.record(alarm,assignment,"Empfangen",1);
        assertTrue(timed.snapshot().isEmpty());
        time.set(Recording.DURATION-1);
        trace.record(event,assignment,"Empfangen",12);
        trace.record(alarm,assignment,"Empfangen",6);
        time.incrementAndGet();
        assertTrue(timed.ended());
        trace.record(event,assignment,"Empfangen",13);
        assertEquals(2,timed.snapshot().size());
        String file=timed.render();
        assertTrue(file.contains("Zeitgrenze") && file.contains("Paid") && file.contains("Alarm"));
        assertFalse(file.contains("SECRET_CHAT_MARKER") || file.contains(key.toString()));
        var counted=new Recording(UUID.randomUUID(),"",time::get);
        trace.recording=counted;
        for (int i=0;i<10_001;i++) trace.record(alarm,assignment,"Empfangen",1);
        assertTrue(counted.ended());
        assertEquals(10_000,counted.snapshot().size());
        assertTrue(counted.render().contains("Mengengrenze"));
        assertEquals(2048,trace.snapshot().size());
    }

    /** A local reactivation cannot skip a remote invalidation.
     * @param tmp isolated database */
    @Test void reactivated(@TempDir Path tmp) {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",tmp.resolve("access").toString()));
        db.initialize();
        db.retain();
        try {
            var accounts=new Accounts(db);
            accounts.create("Manager","manager-test-only",false,true,false);
            var user=accounts.create("Visitor","visitor-test-only",false,false,true);
            var sessions=new Sessions(accounts);
            var admin=sessions.login("Manager","manager-test-only",true).token();
            var old=sessions.login("Visitor","visitor-test-only",true).token();
            accounts.flags(user.id(),false,false,false);
            sessions.flags(admin,user.id(),true,false,true,1L);
            assertThrows(SecurityException.class,()->sessions.current(old,true));
            var prior=accounts.authenticate("Manager","manager-test-only");
            accounts.create("Extra","extra-test-only",false,true,false);
            accounts.flags(prior.id(),true,false,false);
            assertThrows(SecurityException.class,()->Accounts.authorized(prior,false,()->{
                accounts.password(user.id(),null,"denied-test-password");
                return null;
            }));
            assertThrows(SecurityException.class,()->Accounts.authorized(prior,false,()->
                    accounts.create("Forbidden","forbidden-test-only",false,true,false)));
            assertThrows(SecurityException.class,()->Accounts.authorized(prior,false,()->{
                accounts.registrations(false);
                return null;
            }));
            assertTrue(accounts.registrations());
            assertTrue(sessions.login("Visitor","visitor-test-only",true).user().active());
        } finally { db.release(); }
    }

    /** Exercise both short-window retention and incident transitions without waiting fifteen minutes.
     * @param tmp isolated H2 file
     * @throws Exception on failed observation */
    @Test void samples(@TempDir Path tmp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",tmp.resolve("test").toString()));
        db.initialize();
        db.retain();
        try {
            var target=new Target("Einzelserver",UUID.randomUUID(),1);
            long now=2_000_000;
            db.transaction(c->{
                for (int i=0;i<181;i++) Monitor.publish(c,new Monitor.Sample(now+i*5000,target,0,0,"","Probe","Daten",
                        Set.of(Monitor.Alert.NETWORK)));
                UUID id;
                try (var q=c.createStatement();var rows=q.executeQuery("SELECT * FROM accounts.warning")) {
                    assertTrue(rows.next());
                    assertEquals(now,rows.getLong("raised"));
                    id=rows.getObject("id",UUID.class);
                    assertFalse(rows.next());
                }
                try (var q=c.createStatement();var rows=q.executeQuery("SELECT count(*),min(observed) FROM accounts.sample")) {
                    assertTrue(rows.next());
                    assertEquals(180,rows.getInt(1));
                    assertEquals(now+5000,rows.getLong(2));
                }
                var ack=new Order(UUID.randomUUID(),UUID.randomUUID(),0,now,Verb.ACK,"Test",target,now,id.toString(),Outcome.AUSSTEHEND);
                Monitor.acknowledge(c,ack,now+900_001);
                assertThrows(IllegalArgumentException.class,()->Monitor.acknowledge(c,ack,now+900_002));
                try (var q=c.createStatement();var r=q.executeQuery("SELECT * FROM accounts.warning")) {
                    assertTrue(r.next());
                    assertNotNull(r.getObject("acknowledged"));
                    assertNull(r.getObject("resolved"));
                }
                Monitor.publish(c,new Monitor.Sample(now+905_000,target,0,0,"","Probe","Daten",Set.of()));
                try (var q=c.createStatement();var r=q.executeQuery("SELECT * FROM accounts.warning")) {
                    assertTrue(r.next());
                    assertEquals(now+905_000,r.getLong("resolved"));
                }
                Monitor.watch(c,Set.of(target.route()),now,now+920_000);
                Monitor.watch(c,Set.of(target.route()),now,now+925_000);
                Monitor.publish(c,new Monitor.Sample(now+930_000,target,0,0,"","Probe","Daten",Set.of()));
                Monitor.watch(c,Set.of(target.route()),now,now+930_001);
                try (var q=c.createStatement();var r=q.executeQuery("SELECT * FROM accounts.warning WHERE category='GAP'")) {
                    assertTrue(r.next());
                    assertEquals(now+920_000,r.getLong("raised"));
                    assertEquals(now+930_001,r.getLong("resolved"));
                    assertFalse(r.next());
                }
                Monitor.purge(c,now+1_840_000);
                try (var q=c.createStatement();var r=q.executeQuery("SELECT * FROM accounts.sample")) { assertFalse(r.next()); }
                return null;
            });
            assertTrue(de.jadventure.world.movement.Timings.display(()->new de.jadventure.world.movement.Timings().report("Zeit")).contains("unbekannt"));
        } finally { db.release(); }
    }

    /** No stale proposal, lost authority or previous activation can command a replacement.
     * @param tmp isolated test store
     * @throws Exception on unexpected storage failure */
    @Test void changed(@TempDir Path tmp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",tmp.resolve("control").toString()));
        db.initialize();
        db.retain();
        try {
            var accounts=new Accounts(db);
            var user=accounts.create("Operator","operator-test-only",false,true,false);
            accounts.create("Backup","backup-test-only",false,true,false);
            var first=new Sessions(accounts);
            var connection = new Monitor.ConnectionKey();
            var alerts=java.util.EnumSet.noneOf(Monitor.Alert.class);
            first.getNetwork().waiting(connection,System.nanoTime()-1_500_000_000L);
            first.getNetwork().waiting(connection,0);
            first.getNetwork().report(alerts);
            assertEquals(Set.of(Monitor.Alert.NETWORK),alerts);
            assertFalse(first.paused());
            alerts.clear();
            first.getNetwork().report(alerts);
            assertTrue(alerts.isEmpty());
            var next=new Sessions(accounts);
            var level=next.getWorlds().load("drachenwiese");
            var target=first.getOperations().target();
            long now=System.currentTimeMillis();
            var order=db.transaction(c->{
                Monitor.publish(c,new Monitor.Sample(now,target,0,0,Operations.key(level),"","",Set.of()));
                assertThrows(IllegalArgumentException.class,()->create(c,user,now,Verb.PAUSE,"Test",target,0,"grenzland@2"));
                assertThrows(IllegalArgumentException.class,()->create(c,user,now,Verb.PAUSE,"Test",target,0,Operations.key(level)+"/x"));
                return create(c,user,now,Verb.PAUSE,"Test",target,0,Operations.key(level));
            });
            db.transaction(c->{
                Monitor.publish(c,new Monitor.Sample(now+1,next.getOperations().target(),0,0,Operations.key(level),"","",Set.of()));
                assertEquals(Outcome.VERALTET,confirm(c,user,order.id(),now+2,target).outcome());
                return null;
            });
            var wanted=db.transaction(c->desired(c,false));
            next.operate(new Operations.Pending(wanted,order.id()),now+3,false);
            assertFalse(level.loop().held());
            for (var verb:java.util.List.of(Verb.PAUSE,Verb.RESUME,Verb.RECHECK)) {
                var current=accounts.get(user.id());
                var queued=db.transaction(c->{
                    var cmd=create(c,current,now+5,verb,"Test",next.getOperations().target(),0,verb==Verb.RECHECK?"":Operations.key(level));
                    return confirm(c,current,cmd.id(),now+6,next.getOperations().target());
                });
                accounts.flags(user.id(),true,false,false);
                next.operate(new Operations.Pending(wanted,queued.id()),now+7,false);
                assertEquals(Outcome.RECHT_ENTZOGEN,db.transaction(c->find(c,queued.id())).outcome());
                assertFalse(level.loop().held());
                accounts.flags(user.id(),true,true,false);
            }
        } finally { db.release(); }
    }
}
