package org.jadv.server.cluster;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.server.TakeoverCrash;
import org.jadv.server.ZoneFixture;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.booking.Checkpoints;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.Frontier;
import org.jadv.server.reward.Rewards;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

/** Three packaged JVMs and independent registry, booking and content databases on an isolated local cluster. */
@Tag("JADV-154")
@EnabledIfEnvironmentVariable(named="JADV_TEST_ZONE_PORT",matches="[0-9]+")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class TakeoverIT {
    /** Use an independent login to interrupt only the second boot's path to the registry.
     * @param fixture private cluster
     * @return backup with restricted directory credentials
     * @throws SQLException on provisioning failure */
    private static ServerSettings partitionable(ZoneFixture fixture) throws SQLException {
        var settings=new java.util.HashMap<>(fixture.backup.getValues());
        String password=UUID.randomUUID().toString();
        try (var c=ZoneFixture.connect(fixture.catalogue);var s=c.createStatement()) {
            s.execute("CREATE ROLE standby LOGIN PASSWORD '"+password+"'");
            s.execute("GRANT USAGE ON SCHEMA zone_registry TO standby");
            s.execute("GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA zone_registry TO standby");
        }
        settings.put("JADV_REGISTRY_USER","standby");
        settings.put("JADV_REGISTRY_PASSWORD",password);
        return new ServerSettings(settings);
    }

    /** Single independent observation.
     * @param profile isolated database
     * @param sql constant test query
     * @return first integer
     * @throws SQLException if the store is unavailable */
    private static long count(Map<String,String> profile,String sql) throws SQLException {
        try (var c=ZoneFixture.connect(profile);var s=c.createStatement();var r=s.executeQuery(sql)) {
            assertTrue(r.next());
            return r.getLong(1);
        }
    }

    /** Compare confirmed ownership with the expected host and return only after a real game response.
     * @param f deployment
     * @param expected intended endpoint
     * @param candidate process offering the replacement
     * @param after required earlier term
     * @param start monotonic beginning of the incident in nanoseconds
     * @param kind test case
     * @return confirmed activation
     * @throws Exception on absent, wrong or unresponsive owner */
    private static Registry.Owner await(ZoneFixture f,ServerSettings expected,Process candidate,long after,long start,String kind) throws Exception {
        var nodes=NodeSettings.read(expected);
        try (var registry=new Registry(new Database(expected,false),nodes)) {
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(85);
            while (candidate.isAlive() && System.nanoTime()<until) {
                Thread.sleep(100);
                Registry.Owner found;
                try { found=registry.destination("grenzland"); }
                catch (SQLException pending) { continue; }
                if (found.term()<=after) continue;
                assertEquals(nodes.self().id(),found.server());
                try (var client=open(expected)) {
                    long response=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
                    assertEquals(1,count(f.catalogue,"""
                            SELECT count(*) FROM zone_registry.zone WHERE zone='grenzland'
                            AND phase='READY' AND booking_term=term AND data_term=term
                            """));
                    System.out.printf("Recovered %s term=%d elapsed_ms=%d behind=%d open=%d hello=1%n",
                            kind,found.term(),response,
                            count(f.catalogue,"SELECT behind FROM zone_registry.zone WHERE zone='grenzland'"),
                            count(f.store,"SELECT count(*) FROM zone_store.passage WHERE status='PENDING'"));
                    return found;
                }
            }
        }
        String process=candidate.isAlive()?"alive":"exit="+candidate.exitValue();
        throw new AssertionError("Missing frontier "+kind+" "+process+" "+progress(f));
    }

    /** Distinguish an unavailable placement, partial fencing and a missing readiness report on timeout.
     * @param f disposable deployment
     * @return bounded state including recent reports before capacity filtering, or an unavailable marker */
    private static String progress(ZoneFixture f) {
        try (var db=ZoneFixture.connect(f.catalogue);var q=db.createStatement();var row=q.executeQuery("""
                SELECT phase,term,booking_term,data_term,deadline>clock_timestamp(),
                    reported<=clock_timestamp() AND reported>clock_timestamp()-interval '15 seconds',
                    (SELECT count(*) FROM zone_registry.offer o WHERE o.instance=z.instance
                     AND o.reported<=clock_timestamp() AND o.reported>clock_timestamp()-interval '15 seconds')
                FROM zone_registry.zone z WHERE zone='grenzland'
                """)) {
            if (!row.next()) return "absent";
            return row.getString(1)+" term="+row.getLong(2)+" booking="+row.getLong(3)+" content="+row.getLong(4)
                    +" lease="+row.getBoolean(5)+" recent="+row.getBoolean(6)+" recentReports="+row.getInt(7);
        } catch (SQLException unavailable) { return "directory unavailable"; }
    }

    /** Verify a real public reply.
     * @param settings process endpoint
     * @return negotiated connection
     * @throws java.io.IOException if the handshake fails */
    public static AccountConnection open(ServerSettings settings) throws java.io.IOException {
        var client=new AccountConnection(NodeSettings.read(settings).self().game(),true);
        assertEquals("ready",client.send("hello").operation());
        return client;
    }

    /** Record the last confirmed directory extension separately from the next successful reply.
     * @param f disposable deployment
     * @param kind incident label
     * @return monotonic time at incident observation in nanoseconds
     * @throws SQLException on failed independent observation */
    private static long incident(ZoneFixture f,String kind) throws SQLException {
        long start=System.nanoTime();
        long now=System.currentTimeMillis();
        long renewed=count(f.catalogue,"SELECT (extract(epoch from renewed)*1000)::bigint FROM zone_registry.zone WHERE zone='grenzland'");
        System.out.printf("Incident %s utc_ms=%d renewed_ms=%d age_ms=%d%n",kind,now,renewed,now-renewed);
        return start;
    }

    /** Prove that even a fabricated fresh local clock cannot use the old physical grants.
     * @param f disposable deployment
     * @param old displaced owner
     * @throws Exception on unexpected database state */
    private static void stale(ZoneFixture f,Registry.Owner old) throws Exception {
        for (boolean data:new boolean[]{false,true}) {
            var clock=new LeaseClock(System::nanoTime,System::currentTimeMillis);
            assertTrue(clock.confirm(clock.sample()));
            var db=new Database(f.frontier,false);
            var fence=new ZoneFence(db,old,clock,"grenzland");
            var target=data?new Database(f.content):db;
            var grant=data?fence.content(target):fence;
            assertEquals("JA207",assertThrows(SQLException.class,()->target.execute(c->{
                throw new AssertionError("Old writer admitted");
            },grant)).getSQLState());
            assertThrows(SQLException.class,()->grant.update(false));
            System.out.printf("Fenced term=%d target=%s writeRejected=1 renewalRejected=1%n",
                    old.term(),data?"db2":"db1");
        }
    }

    /** Send a pause or resume only to a child of this test.
     * @param process live child
     * @param signal test signal
     * @throws Exception if the operating system cannot provide the requested pause */
    private static void signal(Process process,String signal) throws Exception {
        assertTrue(process.isAlive());
        assertEquals(0,new ProcessBuilder("/bin/kill","-"+signal,Long.toString(process.pid())).start().waitFor());
    }

    /** A paid trip waits through the target pause. Renewing the same journey selects its new host.
     * @param f isolated deployment
     * @param owner original target
     * @param candidate expected successor process
     * @param previous original term
     * @param accounts independent booking observer
     * @param hero synthetic traveller
     * @return new activation
     * @throws Exception on duplicate fare, missing control or a successful stale write */
    private static Registry.Owner pause(ZoneFixture f,Process owner,Process candidate,Registry.Owner previous,Accounts accounts,UUID hero) throws Exception {
        try (var source=open(f.meadow);var old=open(f.frontier)) {
            assertEquals("account",source.send("login","Walker","walker-test-only","","").operation());
            assertEquals("roster",source.send("enter",Roster.command("","",hero)).operation());
            var trip=Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero);
            var paid=source.depart(trip,1);
            assertEquals("destination",paid.operation());
            signal(owner,"STOP");
            Registry.Owner next;
            try {
                long start=incident(f,"pause");
                Thread.sleep(16_000);
                assertEquals(previous.term(),count(f.catalogue,"SELECT term FROM zone_registry.zone WHERE zone='grenzland'"));
                next=await(f,f.backup,candidate,previous.term(),start,"pause");
                stale(f,previous);
            } finally { signal(owner,"CONT"); }
            assertThrows(java.io.IOException.class,()->old.send("hello"));
            assertTrue(owner.waitFor(18,TimeUnit.SECONDS));
            try (var target=open(f.backup);var entry=open(f.meadow)) {
                assertEquals("expired",target.arrive(paid.token(),paid.roster()).operation());
                var ticket=entry.send("login","Walker","walker-test-only","","");
                assertEquals("destination",ticket.operation());
                assertEquals("account",target.arrive(ticket.token(),ticket.roster()).operation());
                assertFalse(target.send("frame").play().frame().inventory().isEmpty());
                assertEquals(4,accounts.getDatabase().transaction(c->Rewards.money(c,hero,0)).longValue());
                assertEquals(1,count(f.store,"SELECT count(*) FROM zone_store.passage WHERE status='ARRIVED'"));
            }
            return next;
        }
    }

    /** Deny only the current owner's directory login. The standby can still read the old lease.
     * @param f isolated deployment
     * @param owner affected process
     * @param candidate expected successor process
     * @param previous earlier term
     * @return new activation
     * @throws Exception on premature takeover or service beyond expiry */
    private static Registry.Owner partition(ZoneFixture f,Process owner,Process candidate,Registry.Owner previous) throws Exception {
        try (var c=ZoneFixture.connect(f.catalogue);var sql=c.createStatement()) {
            sql.execute("ALTER ROLE standby NOLOGIN");
            sql.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE usename='standby'");
            long start=incident(f,"partition");
            Thread.sleep(16_000);
            assertEquals(previous.term(),count(f.catalogue,"SELECT term FROM zone_registry.zone WHERE zone='grenzland'"));
            var next=await(f,f.frontier,candidate,previous.term(),start,"partition");
            assertTrue(owner.waitFor(15,TimeUnit.SECONDS));
            stale(f,previous);
            sql.execute("ALTER ROLE standby LOGIN");
            return next;
        }
    }

    /** Rejoin at the committed arrival after losing the previous socket.
     * @param f deployment
     * @param hero traveller after the confirmed journey
     * @return owner connection
     * @throws Exception on lost character or admission */
    private static AccountConnection rejoin(ZoneFixture f,UUID hero) throws Exception {
        var client=open(f.frontier);
        assertEquals("account",client.send("login","Walker","walker-test-only","","").operation());
        assertEquals("roster",client.send("enter",Roster.command("","",hero)).operation());
        return client;
    }

    /** Locate the same traveller before and after the interruption.
     * @param frame personal display
     * @return the controlled character */
    private static org.jadv.protocol.message.Actor traveller(org.jadv.protocol.message.Frame frame) {
        return frame.actors().stream().filter(a->a.name().equals("Winta")).findFirst().orElseThrow();
    }

    /** Observe a player-visible movement between two durable checkpoints.
     * @param client active traveller
     * @return monotonic time from first to last observed turn in logical milliseconds
     * @throws Exception on suppressed input or an unexpected first position */
    private static long movement(AccountConnection client) throws Exception {
        var initial=client.send("frame").play();
        var actor=traveller(initial.frame());
        assertEquals(Frontier.ROAD.x(),actor.x(),.01);
        assertEquals(Frontier.ROAD.y(),actor.y(),.01);
        client.play(new org.jadv.protocol.message.Command("move","last","",19,15));
        Thread.sleep(300);
        var moved=client.send("frame").play();
        var last=traveller(moved.frame());
        assertTrue(last.x()>actor.x());
        return (moved.tick()-initial.tick())*de.jadventure.world.simulation.facade.Party.STEP_MILLIS;
    }

    /** Stop a process after the first committed fence. The next boot must check both stores again.
     * @param f isolated deployment
     * @param owner active writer
     * @param previous earlier term
     * @param starter waiting replacement
     * @param hero recovered traveller
     * @throws Exception on early publication, wrong progress or incomplete recovery */
    private static void interrupted(ZoneFixture f,Process owner,Registry.Owner previous,Process starter,UUID hero) throws Exception {
        long loss,partial;
        try (var c=ZoneFixture.connect(f.content);var sql=c.createStatement();var client=rejoin(f,hero)) {
            loss=movement(client);
            assertTrue(loss>0 && loss<Checkpoints.INTERVAL);
            c.setAutoCommit(false);
            sql.execute("SELECT 1 FROM zone_data.area WHERE zone='grenzland' FOR UPDATE");
            assertTrue(owner.destroyForcibly().waitFor(5,TimeUnit.SECONDS));
            long start=incident(f,"crash");
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(42);
            while (count(f.catalogue,"""
                    SELECT count(*) FROM zone_registry.zone WHERE zone='grenzland'
                    AND phase='STARTING' AND booking_term=term AND data_term<term
                    """)!=1) {
                assertTrue(System.nanoTime()<end,"Missing first fence");
                Thread.sleep(100);
            }
            assertTrue(starter.isAlive());
            assertTrue(starter.destroyForcibly().waitFor(5,TimeUnit.SECONDS));
            c.rollback();
            partial=System.nanoTime();
            System.out.printf("Interrupted elapsed_ms=%d%n",TimeUnit.NANOSECONDS.toMillis(partial-start));
            assertEquals(previous.term()+1,count(f.store,"SELECT term FROM zone_store.writer WHERE zone='grenzland'"));
            assertEquals(previous.term(),count(f.content,"SELECT term FROM zone_data.area WHERE zone='grenzland'"));
        }
        var candidate=f.launch(f.frontier,true);
        var next=await(f,f.frontier,candidate,previous.term()+1,partial,"interrupted");
        stale(f,previous);
        assertEquals(previous.term()+2,next.term());
        try (var recovered=rejoin(f,hero)) {
            var current=traveller(recovered.send("frame").play().frame());
            assertEquals(Frontier.ROAD.x(),current.x(),.01);
            assertEquals(Frontier.ROAD.y(),current.y(),.01);
            System.out.printf("Recovered arrival lost_observed_ms=%d moves=1 restored=1%n",loss);
            storage(f,hero,candidate,next,recovered,true);
        }
    }

    /** Observe the two required stores separately. During these outages the recovered player
     * is stationary and issues no further movement or purchase. Test the original seat and fare
     * after the service restarts. A directory grant alone must not permit an old write.
     * @param f isolated cluster with three independent databases
     * @param hero traveller waiting on the road
     * @param owner live game service
     * @param previous activation immediately before storage failure
     * @param player live game connection
     * @param data interrupt content first, then booking on the recovered connection
     * @throws Exception on continued service, changed ownership, extra charge or failed recovery */
    private static void storage(ZoneFixture f,UUID hero,Process owner,Registry.Owner previous,
                                AccountConnection player,boolean data) throws Exception {
        try (var c=ZoneFixture.connect(f.catalogue);var sql=c.createStatement()) {
            String database=data?"zone_content":"jadv_test";
            String label=data?"db2":"db1";
            long start=incident(f,label);
            sql.execute("ALTER DATABASE "+database+" ALLOW_CONNECTIONS false");
            try {
                sql.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='"+database+"'");
                assertTrue(owner.waitFor(20,TimeUnit.SECONDS),"No stop on "+label);
                assertNotEquals(0,owner.exitValue());
                assertTrue(f.latestLog().contains("alert=STORAGE target="+label));
                assertThrows(java.io.IOException.class,()->player.send("frame"));
                long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
                long renewed=count(f.catalogue,"SELECT (extract(epoch from renewed)*1000)::bigint FROM zone_registry.zone "
                        +"WHERE zone='grenzland' AND term="+previous.term());
                System.out.printf("Stopped %s elapsed_ms=%d renewed_ms=%d%n",label,elapsed,renewed);
            } finally {
                sql.execute("ALTER DATABASE "+database+" ALLOW_CONNECTIONS true");
            }
            owner=f.launch(f.frontier,true);
            var next=await(f,f.frontier,owner,previous.term(),start,label);
            stale(f,previous);
            try (var recovered=rejoin(f,hero)) {
                var view=recovered.send("frame").play().frame();
                long response=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
                assertEquals(Frontier.ROAD.x(),traveller(view).x(),.01);
                assertEquals(Frontier.ROAD.y(),traveller(view).y(),.01);
                assertFalse(view.inventory().isEmpty());
                assertEquals(4,count(f.store,"SELECT balance FROM game_world.wallet WHERE hero_id='"+hero+"'"));
                assertEquals(1,count(f.store,"SELECT count(*) FROM zone_store.passage WHERE status='ARRIVED'"));
                assertEquals(0,count(f.store,"SELECT count(*) FROM zone_store.passage WHERE status='PENDING'"));
                System.out.printf("Restored %s elapsed_ms=%d fare=1 open=0 moves=0 lost_observed_ms=0%n",
                        label,response);
                if (data) storage(f,hero,owner,next,recovered,false);
            }
        }
    }

    /** Give two claims the same start signal, even when both share one boot.
     * @param offers same offer service
     * @param first route
     * @param second same or competing route
     * @return the sole winner
     * @throws Exception on duplicate, absent or blocked allocation */
    private static Registry.Owner race(Offers offers,AreaStore.Mapping first,AreaStore.Mapping second) throws Exception {
        var gate=new java.util.concurrent.CyclicBarrier(2);
        try (var workers=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a=workers.submit(()->{ gate.await(3,TimeUnit.SECONDS); return offers.tryStart(first); });
            var b=workers.submit(()->{ gate.await(3,TimeUnit.SECONDS); return offers.tryStart(second); });
            var one=a.get(5,TimeUnit.SECONDS);
            var two=b.get(5,TimeUnit.SECONDS);
            assertNotEquals(one==null,two==null);
            return one==null?two:one;
        }
    }

    /** Exercise competition before starting the game JVMs. Only synthetic directory time is changed here.
     * @param f verified empty deployment
     * @throws Exception on stale start, capacity leak or an ambiguous winner */
    private static void allocate(ZoneFixture f) throws Exception {
        var db=new Database(f.frontier,false);
        try (var a=new Registry(db,NodeSettings.read(f.frontier));
             var b=new Registry(new Database(f.backup,false),NodeSettings.read(f.backup));
             var c=ZoneFixture.connect(f.catalogue);var sql=c.createStatement()) {
            var routes=a.assignments(db);
            var publicZone=a.mapping(routes.get("grenzland"));
            var first=a.mapping(routes.get("drachenwiese/first"));
            var second=a.mapping(routes.get("drachenwiese/second"));
            var slow=new Registry.Load(0,0,100,.1,20_000_000,4);
            var fast=new Registry.Load(3,1,100,.1,8_000_000,0);
            try (var paused=ZoneFixture.connect(f.catalogue)) {
                paused.setAutoCommit(false);
                Offers.serialize(paused);
                Thread.sleep(3000);
                assertThrows(SQLException.class,paused::commit);
            }
            var old=new Offers(a);
            var offers=new Offers(b);
            assertNull(old.tryStart(publicZone));
            old.report(a.area(publicZone),slow,10,a.sample());
            assertEquals(1,sql.executeUpdate("UPDATE zone_registry.offer SET protocol=protocol-1"));
            assertNull(old.tryStart(publicZone));
            old.report(a.area(publicZone),slow,10,a.sample());
            old.report(a.area(publicZone),slow,10,a.sample().minusSeconds(16));
            assertNull(old.tryStart(publicZone));
            assertThrows(SQLException.class,()->a.getDirectory().control(tx->a.claim(tx,publicZone)));
            old.report(a.area(publicZone),slow,10,a.sample());
            offers.report(a.area(publicZone),fast,10,a.sample());
            assertNull(old.tryStart(publicZone));
            var winner=race(offers,publicZone,publicZone);
            assertEquals(b.boot,winner.boot());
            assertThrows(SQLException.class,()->b.ready(winner));
            assertThrows(SQLException.class,()->b.fenced(winner,Registry.Grant.CONTENT));
            assertThrows(SQLException.class,()->a.reserve(publicZone));
            // Simulate the parent slot for the two private directory contenders. No game worker is running.
            assertEquals(1,sql.executeUpdate("UPDATE zone_registry.zone SET phase='READY',reported=clock_timestamp() WHERE zone='grenzland'"));
            b.report(winner,fast,b.sample());
            assertEquals(1_000_000,count(f.catalogue,"SELECT turn_cost FROM zone_registry.zone WHERE zone='grenzland'"));
            offers.report(a.area(first),fast,10,a.sample());
            offers.report(a.area(second),fast,10,a.sample());
            assertEquals(1,sql.executeUpdate("UPDATE zone_registry.zone SET reported=clock_timestamp()-interval '16 seconds' WHERE phase='READY'"));
            assertThrows(SQLException.class,()->b.getDirectory().control(tx->b.claim(tx,first)));
            assertEquals(1,sql.executeUpdate("UPDATE zone_registry.zone SET reported=clock_timestamp() WHERE phase='READY'"));
            var resident=race(offers,first,second);
            assertNotEquals(winner.instance(),resident.instance());
            assertNull(offers.tryStart(first));
            assertNull(offers.tryStart(second));
            assertEquals(1,sql.executeUpdate("UPDATE zone_registry.zone SET deadline=clock_timestamp() WHERE phase='STARTING'"));
            var newOwner=race(offers,first,second);
            assertThrows(SQLException.class,()->b.fenced(resident,Registry.Grant.BOOKING));
            assertThrows(SQLException.class,()->b.ready(resident));
            assertNotEquals(resident.activation(),newOwner.activation());
            assertEquals(2,sql.executeUpdate("UPDATE zone_registry.zone SET deadline=clock_timestamp() WHERE deadline>clock_timestamp()"));
            sql.executeUpdate("DELETE FROM zone_registry.offer");
            System.out.println("Automatic allocation: one public start, one private slot, stale starter denied");
        }
    }

    /** Extract only source positions from the failing probe before the temporary cluster is removed.
     * @param log private merged output of the isolated child
     * @return probe line numbers or a neutral fallback, never exception messages or connection settings */
    private static String probeLines(Path log) {
        var frame=java.util.regex.Pattern.compile("\\(TakeoverCrash\\.java:([0-9]{1,6})\\)");
        try (var lines=java.nio.file.Files.lines(log)) {
            return "TakeoverCrash.java lines "+lines.map(frame::matcher).filter(java.util.regex.Matcher::find)
                    .map(m->m.group(1)).distinct().limit(8).toList();
        } catch (java.io.IOException | java.io.UncheckedIOException unreadable) {
            return "TakeoverCrash source positions unavailable";
        }
    }

    /** Reopen the meadow without modifying any deadline. Confirm only durable effects.
     * @param f deployment
     * @param accounts independent observer
     * @param root isolated test directory
     * @throws Exception on missing death, duplicate reward, missing receipt or failed restart */
    private static void consequences(ZoneFixture f,Accounts accounts,Path root) throws Exception {
        var user=accounts.create("Victor","victor-test-only",false,false,false);
        var buyer=accounts.getHeroes().create(user.id(),"Arno","human","paladin").id();
        var key=UUID.randomUUID();
        var child=f.probe(f.meadow,buyer,key.toString(),TakeoverCrash.class);
        long wait=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while (!java.nio.file.Files.exists(root.resolve("locked"))) {
            assertTrue(child.isAlive() && System.nanoTime()<wait);
            Thread.sleep(10);
        }
        signal(child,"STOP");
        try {
            String lock="SELECT term FROM zone_store.writer WHERE zone='drachenwiese' FOR UPDATE NOWAIT";
            assertEquals("55P03",assertThrows(SQLException.class,()->count(f.store,lock)).getSQLState());
            Thread.sleep(3000);
            assertTrue(count(f.store,lock)>0);
            System.out.println("Suspended JVM: booking lock released before resume");
            java.nio.file.Files.createFile(root.resolve("proceed"));
        } finally { signal(child,"CONT"); }
        assertTrue(child.waitFor(25,TimeUnit.SECONDS));
        assertEquals(41,child.exitValue(),()->probeLines(root.resolve(key+".log")));
        long start=System.currentTimeMillis();
        var id=UUID.fromString(java.nio.file.Files.readString(root.resolve("fallen")));
        var cart=java.nio.file.Files.readString(root.resolve("cart"));
        var death=accounts.getSkills().load(id,start).life().saved().death();
        assertNotNull(death);
        long claims=count(f.store,"SELECT count(*) FROM game_world.claim");
        assertEquals(2,claims);
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(35);
        while (count(f.catalogue,"SELECT count(*) FROM zone_registry.zone WHERE zone='drachenwiese' AND deadline>clock_timestamp()")!=0) {
            assertTrue(System.nanoTime()<until);
            Thread.sleep(100);
        }
        f.launch(f.meadow,true);
        try (var connection=open(f.meadow)) {
            assertEquals("account",connection.send("login","Fallen","fallen-test-only","","").operation());
            assertEquals("roster",connection.send("enter",Roster.command("","",id)).operation());
            assertNotNull(connection.send("frame").play());
            var saved=accounts.getSkills().load(id,System.currentTimeMillis());
            assertTrue(saved.amount("Leben")>0);
            assertEquals(death,saved.life().saved().accepted());
            assertEquals(Frontier.ROAD,accounts.getPositions().load(id).point());
            assertFalse(accounts.getDatabase().transaction(c->Rewards.book(c,TakeoverCrash.victory(buyer,key),
                    101,System.currentTimeMillis(),new java.util.Random(2))).fresh());
            assertEquals(1,count(f.store,"SELECT count(*) FROM game_world.victory"));
            assertEquals(claims,count(f.store,"SELECT count(*) FROM game_world.claim"));
            assertEquals(0,accounts.getDatabase().transaction(c->Rewards.money(c,id,0)).longValue());
            assertEquals(71,accounts.getDatabase().transaction(c->Rewards.money(c,buyer,0)).longValue());
            assertNotNull(accounts.getPossessions().receipt(buyer,"cart-"+cart));
            assertEquals("signedOut",connection.send("logout").operation());
            System.out.printf("Recovered consequences elapsed_ms=%d victories=1 aborted=1 claims=%d paid=1 revived=1%n",
                    System.currentTimeMillis()-start,claims);
        }
    }

    /** Compete with two separate public JVMs and verify both the number of loads and socket authority.
     * @param f disposable deployment
     * @throws Exception on split ownership, an admitted standby or missing maintenance exclusion */
    private static void simultaneous(ZoneFixture f) throws Exception {
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
             var registry=new Registry(new Database(f.meadow,false),NodeSettings.read(f.meadow))) {
            var gate=new java.util.concurrent.CyclicBarrier(2);
            var first=pool.submit(()->{ gate.await(3,TimeUnit.SECONDS); return f.launch(f.frontier,true); });
            var second=pool.submit(()->{ gate.await(3,TimeUnit.SECONDS); return f.launch(f.backup,true); });
            var left=first.get(28,TimeUnit.SECONDS);
            var right=second.get(28,TimeUnit.SECONDS);
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);
            while (count(f.catalogue,"SELECT count(*) FROM zone_registry.offer WHERE instance IN "
                    +"(SELECT instance FROM zone_registry.zone WHERE zone='grenzland')")<2
                    || count(f.catalogue,"SELECT count(*) FROM zone_registry.zone WHERE zone='grenzland' AND phase='READY' AND reported IS NOT NULL")!=1) {
                assertTrue(System.nanoTime()<until,"Missing competing JVMs");
                Thread.sleep(100);
            }
            var owner=registry.destination("grenzland");
            boolean home=owner.server().equals(NodeSettings.read(f.frontier).self().id());
            assertEquals(1,count(f.content,"SELECT loads FROM zone_data.area WHERE zone='grenzland'"));
            assertThrows(java.io.IOException.class,()->{
                try (var socket=new AccountConnection(NodeSettings.read(home?f.backup:f.frontier).self().game())) {
                    socket.send("hello");
                }
            });
            try (var ignored=open(home?f.frontier:f.backup)) {
                assertThrows(SQLException.class,()->registry.getDirectory().maintenance(()->fail("Live standby")));
            }
            ZoneFixture.stop(home?right:left);
            registry.getDirectory().maintenance(()->{});
            ZoneFixture.stop(home?left:right);
            System.out.println("Simultaneous JVMs: offers=2 loads=1 admitted=1 standby=1 maintenance denied");
        }
    }

    /** A read-only profile cannot compete and a misadvertised public protocol cannot publish an offer.
     * @param f isolated deployment
     * @throws Exception on a successful placement from an ineligible host */
    private static void excluded(ZoneFixture f) throws Exception {
        String password=UUID.randomUUID().toString();
        try (var c=ZoneFixture.connect(f.content);var sql=c.createStatement()) {
            sql.execute("CREATE ROLE reader LOGIN PASSWORD '"+password+"'");
            sql.execute("GRANT USAGE ON SCHEMA zone_data TO reader");
            sql.execute("GRANT SELECT ON ALL TABLES IN SCHEMA zone_data TO reader");
        }
        var env=new java.util.HashMap<>(f.backup.getValues());
        env.put("JADV_DB2_USER","reader");
        env.put("JADV_DB2_PASSWORD",password);
        var readOnly=new ServerSettings(env);
        f.launch(readOnly,true,"--check-ready");
        var reader=f.launch(readOnly,true);
        Thread.sleep(3500);
        assertTrue(reader.isAlive());
        assertEquals(0,count(f.catalogue,"SELECT count(*) FROM zone_registry.offer"));
        var offline=new java.util.HashMap<>(f.meadow.getValues());
        offline.put("JADV_MOVE_USER","Manager");
        offline.put("JADV_MOVE_PASSWORD","manager-test-only");
        f.launch(new ServerSettings(offline),false,"--stage-zone=grenzland:1:db1");
        ZoneFixture.stop(reader);
        env=new java.util.HashMap<>(f.backup.getValues());
        env.put("JADV_REPLICAS",env.get("JADV_REPLICAS").replace("ws://","wss://"));
        var invalid=new ServerSettings(env);
        f.launch(invalid,true,"--migrate");
        var wrong=f.launch(invalid,true);
        Thread.sleep(4500);
        assertTrue(wrong.isAlive());
        assertEquals(0,count(f.catalogue,"SELECT count(*) FROM zone_registry.offer"));
        ZoneFixture.stop(wrong);
        f.launch(f.meadow,true,"--migrate");
    }

    /** A fixed host with no public login can still take an additional simulation.
     * @param f deployment with no other candidate
     * @throws Exception on refusal of a private route or a leaked activation */
    private static void privateRoute(ZoneFixture f) throws Exception {
        var settings=new java.util.HashMap<>(f.meadow.getValues());
        settings.put("JADV_ROLES","SIMULATION");
        var node=f.launch(new ServerSettings(settings),true);
        try {
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            while (count(f.catalogue,"SELECT count(*) FROM zone_registry.zone WHERE phase='READY' AND roles='SIMULATION'")!=2) {
                assertTrue(System.nanoTime()<until && node.isAlive(),"Missing resident without LOGIN");
                Thread.sleep(100);
            }
        } finally { ZoneFixture.stop(node); }
        assertEquals(0,count(f.catalogue,"SELECT count(*) FROM zone_registry.zone WHERE phase<>'STOPPED' AND deadline>clock_timestamp()"));
    }

    /** Never use a shared or pre-existing database.
     * @throws Exception on uncovered loss of durable work, duplicate control or failed takeover */
    @Test void resume() throws Exception {
        var root=Path.of(System.getenv("JADV_TEST_ZONE_DIR"));
        try (var f=new ZoneFixture(root,false,true)) {
            f.launch(f.meadow,true,"--migrate");
            var db=new Database(f.meadow,false);
            var accounts=new Accounts(db);
            accounts.create("Manager","manager-test-only",false,true,false);
            var user=accounts.create("Walker","walker-test-only",false,false,false);
            var hero=accounts.getHeroes().create(user.id(),"Winta","human","paladin").id();
            accounts.getPositions().save(Map.of(hero,new de.jadventure.world.simulation.facade.Party.Location("drachenwiese",Frontier.ROAD)),Map.of());
            db.transaction(c->Rewards.money(c,hero,5));
            var isolated=partitionable(f);
            excluded(f);
            allocate(f);
            privateRoute(f);
            simultaneous(f);
            consequences(f,accounts,root);
            long start=System.nanoTime();
            var process=f.launch(f.frontier,true);
            var first=await(f,f.frontier,process,0,start,"initial");
            var backup=f.launch(isolated,true);
            var second=pause(f,process,backup,first,accounts,hero);
            var replacement=f.launch(f.frontier,true);
            var third=partition(f,backup,replacement,second);
            var standby=f.launch(f.backup,true);
            interrupted(f,replacement,third,standby,hero);
        }
    }
}
