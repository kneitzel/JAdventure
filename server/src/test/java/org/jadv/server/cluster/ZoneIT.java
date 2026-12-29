package org.jadv.server.cluster;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.server.ZoneFixture;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.cluster.adapter.PeerKeys;
import org.jadv.server.cluster.adapter.PlacementServer;
import org.jadv.server.cluster.adapter.PlacementWire;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.social.PassageProbe;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

/** Two real game processes with independent registry and booking availability. */
@Tag("JADV-138")
@Tag("JADV-139")
@EnabledIfEnvironmentVariable(named="JADV_TEST_ZONE_PORT",matches="[0-9]+")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class ZoneIT {
    /** Use only the dedicated runner's empty, identity-checked cluster.
     * @throws Exception on broken ownership, routing, authentication or availability */
    @Test void fixed() throws Exception {
        var root=Path.of(System.getenv("JADV_TEST_ZONE_DIR"));
        try (var fixture=new ZoneFixture(root)) {
            var a=fixture.meadow;
            var b=fixture.frontier;
            fixture.launch(a,true,"--migrate");
            fixture.launch(b,true,"--migrate");
            var bootstrap=new Database(a,false);
            var accounts=new Accounts(bootstrap);
            accounts.create("Manager","manager-test-only",false,true,false);
            accounts.create("Walker","walker-test-only",false,false,false);
            try (var registry=new Registry(bootstrap,NodeSettings.read(a))) {
                changeProtocol(fixture,registry,bootstrap);
            }
            fixture.launch(a,true,"--check-ready");
            fixture.launch(b,true,"--check-ready");
            assertThrows(IllegalStateException.class,()->new Database(fixture.store).verify(true));
            var nodes=NodeSettings.read(a);
            simulationOnly(b);
            recoverTerms(fixture,bootstrap);
            profiles(fixture,bootstrap);
            var other=NodeSettings.read(b);
            try (var registry=new Registry(bootstrap,nodes)) {
                lateStart(fixture,registry);
                var old=local(a,registry,fixture);
                assertThrows(SQLException.class,()->registry.report(old,new Registry.Load(0,0,0,0,0,0),registry.sample()));
                new PassageProbe(fixture,accounts).exercise();
                var first=fixture.launch(a,true);
                var second=fixture.launch(b,true);
                fixture.launch(a,false);
                var sender=registry.resolve(nodes.self().id());
                var target=registry.resolve(other.self().id());
                assertEquals(old.instance(),sender.instance());
                assertNotEquals(old.boot(),sender.boot());
                assertNotEquals(old.activation(),sender.activation());
                assertTrue(sender.term()>old.term());
                assertThrows(SQLException.class,()->registry.renew(old,false));
                assertThrows(SQLException.class,()->registry.ready(old));
                var obsolete=new Database(a,false);
                var localClock=new LeaseClock(()->0,()->0);
                assertTrue(localClock.confirm(localClock.sample()));
                obsolete.bindFence(new ZoneFence(obsolete,old,localClock,"drachenwiese"));
                assertEquals("JA207",assertThrows(SQLException.class,()->obsolete.transaction(c->{
                    fail("Stale writer reached the booking");
                    return null;
                })).getSQLState());
                assertThrows(SQLException.class,()->registry.stopped(old));
                assertEquals(sender,registry.resolve(sender.server()));
                try (var player=new AccountConnection(nodes.self().game());
                     var stranger=new AccountConnection(other.self().game())) {
                    assertEquals("ready",player.send("hello").operation());
                    assertEquals("ready",stranger.send("hello").operation());
                    assertEquals("account",stranger.send("login","Walker","walker-test-only","","").operation());
                    var list=stranger.send("create",Roster.command("Winta","human",null).choose("paladin")).roster();
                    var hero=list.heroes().getFirst().id();
                    var wrong=stranger.send("enter",Roster.command("","",hero).choose("paladin"));
                    assertEquals("error",wrong.operation());
                    assertEquals("Bitte am Server für drachenwiese anmelden.",wrong.message());
                    assertEquals("signedOut",stranger.send("logout").operation());
                    assertEquals("account",player.send("login","Walker","walker-test-only","","").operation());
                    assertNotEquals("account",stranger.send("login","Walker","walker-test-only","","").operation());
                    assertEquals("roster",player.send("enter",Roster.command("","",hero).choose("paladin")).operation());
                    assertFalse(player.send("frame").play().frame().inventory().isEmpty());
                    remote(a,b,sender,target);
                    awaitReports(fixture);
                    outage(fixture,first,second,player);
                }
            }
        }
    }

    /** Check offline upgrade, rollback on conflict and read-only rejection of incompatible peers.
     * @param fixture isolated deployment
     * @param registry existing fixed assignments
     * @param db booking database
     * @throws Exception on a lost assignment or unexpected migration */
    private static void changeProtocol(ZoneFixture fixture,Registry registry,Database db) throws Exception {
        var before=registry.assignments(db);
        try (var connection=ZoneFixture.connect(fixture.catalogue);var sql=connection.createStatement()) {
            assertEquals(1,sql.executeUpdate("UPDATE zone_registry.zone SET protocol=2 WHERE zone='grenzland'"));
            assertThrows(SQLException.class,()->registry.assignments(db));
            assertThrows(SQLException.class,()->registry.install(db));
            sql.executeUpdate("UPDATE zone_registry.zone SET protocol=4");
            assertThrows(SQLException.class,()->registry.install(db));
            sql.executeUpdate("UPDATE zone_registry.zone SET protocol=2,phase='STARTING'");
            assertThrows(SQLException.class,()->registry.install(db));
            sql.executeUpdate("UPDATE zone_registry.zone SET phase='STOPPED',content=content||'x'");
            assertThrows(SQLException.class,()->registry.install(db));
            assertEquals(before.size(),sql.executeUpdate(
                    "UPDATE zone_registry.zone SET content=left(content,-1) WHERE protocol=2"));
            fixture.launch(fixture.meadow,true,"--migrate");
            assertEquals(before,registry.assignments(db));
            try (var rows=sql.executeQuery("""
                    SELECT count(*) FROM zone_registry.zone WHERE protocol=3 AND term=0
                      AND target='db1' AND revision=1 AND installed AND phase='STOPPED'
                    """)) {
                assertTrue(rows.next());
                assertEquals(before.size(),rows.getInt(1));
            }
        }
    }

    /** Simulate the prior directory after clean shutdown. Reject a rolled back store before upgrading.
     * @param fixture isolated owner and profiles
     * @param db enrolled booking store
     * @throws Exception on lost migration floor or acceptance of a stale copy */
    private static void recoverTerms(ZoneFixture fixture,Database db) throws Exception {
        try (var control=ZoneFixture.connect(fixture.catalogue);var sql=control.createStatement();
             var storage=ZoneFixture.connect(fixture.store);var game=storage.createStatement();
             var registry=new Registry(db,NodeSettings.read(fixture.meadow))) {
            sql.execute("DROP TABLE zone_registry.offer");
            sql.execute("""
                    ALTER TABLE zone_registry.zone DROP COLUMN policy,DROP COLUMN booking_term,DROP COLUMN data_term,
                        DROP COLUMN turn_cost,DROP COLUMN extended,DROP COLUMN renewed,DROP COLUMN automatic
                    """);
            assertEquals(1,sql.executeUpdate("DELETE FROM zone_registry.schema_history WHERE version=3"));
            assertEquals(1,game.executeUpdate("UPDATE zone_data.area SET term=term-1 WHERE zone='grenzland' AND term>0"));
            assertThrows(SQLException.class,()->registry.install(db));
            assertEquals(1,game.executeUpdate("UPDATE zone_data.area SET term=term+1 WHERE zone='grenzland'"));
            registry.install(db);
            try (var r=sql.executeQuery("SELECT term,booking_term,data_term FROM zone_registry.zone WHERE zone='grenzland'")) {
                assertTrue(r.next());
                assertTrue(r.getLong(1)>0);
                assertEquals(r.getLong(1),r.getLong(2));
                assertEquals(r.getLong(1),r.getLong(3));
            }
        }
    }

    /** Delay startup after reservation. A late starter must not install a fresh database deadline.
     * @param fixture private deployment
     * @param registry authority for the first node
     * @throws Exception on wrong term or failed expiry */
    private static void lateStart(ZoneFixture fixture,Registry registry) throws Exception {
        var db=new Database(fixture.meadow,false);
        var now=new java.util.concurrent.atomic.AtomicLong();
        var clock=new LeaseClock(()->0,now::get);
        var start=clock.sample();
        var owner=registry.reserve(registry.assignments(db).get("drachenwiese"));
        clock.loading(start);
        var fence=new ZoneFence(db,owner,clock,"drachenwiese");
        now.set(61_000);
        try (var connection=ZoneFixture.connect(fixture.catalogue);var sql=connection.createStatement()) {
            assertEquals(1,sql.executeUpdate("UPDATE zone_registry.zone SET deadline=clock_timestamp() WHERE phase='STARTING'"));
        }
        assertThrows(SQLException.class,fence::acquire);
        assertThrows(SQLException.class,()->registry.ready(owner));
        assertThrows(SQLException.class,()->registry.renew(owner,true));
    }

    /** A simulation without game access cannot accept an entry reservation.
     * @param settings original frontier deployment
     * @throws Exception on broken role separation */
    private static void simulationOnly(ServerSettings settings) throws Exception {
        var env=new java.util.HashMap<>(settings.getValues());
        env.put("JADV_ROLES","SIMULATION");
        var db=new Database(env,false);
        db.retain();
        var sessions=new Sessions(new Accounts(db));
        try (var node=new ClusterNode(db,sessions,PeerKeys::new)) {
            db.control(c->{
                // An aborted first operation must not undo the pool's session protection.
                c.setReadOnly(true);
                try (var sql=c.createStatement()) {
                    sql.execute("SELECT 1");
                    c.rollback();
                    try (var row=sql.executeQuery("SHOW idle_in_transaction_session_timeout")) {
                        assertTrue(row.next());
                        assertEquals("2s",row.getString(1));
                    }
                }
                return null;
            });
            node.load();
            sessions.start();
            var loop=sessions.getWorlds().levels().iterator().next().loop();
            Thread.sleep(600);
            node.pulse();
            assertTrue(loop.stalled());
            assertFalse(node.accepting());
            node.publish();
            assertFalse(loop.stalled());
            assertEquals(0,loop.observe().completed());
            var owner=db.fence().getOwner();
            var command=new Placement.Request(UUID.randomUUID(),System.currentTimeMillis()+30_000,owner,owner);
            assertThrows(IOException.class,()->node.reserve(command));
            node.drain();
            sessions.stop();
            node.release();
        } finally { db.release(); }
    }

    /** Reject a changed physical target, share the default pool and race for a single reservation.
     * @param fixture running test deployment
     * @param bootstrap enrolled booking database
     * @throws Exception on inconsistent identity or duplicate admission */
    private static void profiles(ZoneFixture fixture,Database bootstrap) throws Exception {
        var original=ZoneFence.identify(bootstrap,false);
        try (var connection=ZoneFixture.connect(fixture.store);var sql=connection.createStatement()) {
            sql.execute("ALTER TABLE zone_store.writer RENAME TO missing_writer");
            var standalone=new Database(fixture.store);
            assertThrows(IllegalStateException.class,()->standalone.verify(true));
            assertThrows(IllegalStateException.class,standalone::migrate);
            sql.execute("ALTER TABLE zone_store.missing_writer RENAME TO writer");
            sql.execute("ALTER TABLE zone_store.account_owner RENAME TO missing");
            assertThrows(IllegalStateException.class,()->ClusterNode.prepare(bootstrap,false,PeerKeys::new));
            sql.execute("ALTER TABLE zone_store.missing RENAME TO account_owner");
            sql.execute("INSERT INTO zone_store.schema_history VALUES (9000)");
            assertThrows(IllegalStateException.class,()->ClusterNode.prepare(bootstrap,false,PeerKeys::new));
            assertThrows(IllegalStateException.class,()->ClusterNode.prepare(bootstrap,true,PeerKeys::new));
            sql.execute("DELETE FROM zone_store.schema_history WHERE version=9000");
            sql.execute("UPDATE zone_store.deployment SET identity=gen_random_uuid()");
            assertThrows(IllegalStateException.class,()->ClusterNode.prepare(bootstrap,false,PeerKeys::new));
            assertThrows(IllegalStateException.class,()->ClusterNode.prepare(bootstrap,true,PeerKeys::new));
            try (var q=connection.prepareStatement("UPDATE zone_store.deployment SET identity=?")) {
                q.setObject(1,original);
                q.executeUpdate();
            }
        }
        var env=new java.util.HashMap<>(fixture.meadow.getValues());
        env.remove("JADV_REGISTRY_URL");
        var db=new Database(env,false);
        var nodes=NodeSettings.read(db.getSettings());
        db.retain();
        try (var registry=new Registry(db,nodes)) {
            assertTrue(registry.shared);
            assertEquals("JA207",assertThrows(SQLException.class,()->registry.install(db)).getSQLState());
            assertThrows(SQLException.class,()->registry.assignments(db));
        } finally { db.release(); }
        try (var registry=new Registry(bootstrap,NodeSettings.read(bootstrap.getSettings()))) {
            var zone=registry.assignments(bootstrap).get("drachenwiese");
            var gate=new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<Boolean> attempt=()->{
                gate.await(3,TimeUnit.SECONDS);
                try { registry.reserve(zone); return true; }
                catch (SQLException competing) {
                    assertEquals("JA207",competing.getSQLState());
                    return false;
                }
            };
            try (var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var one=workers.submit(attempt);
                var two=workers.submit(attempt);
                assertNotEquals(one.get(5,TimeUnit.SECONDS),two.get(5,TimeUnit.SECONDS));
            }
        }
        try (var connection=ZoneFixture.connect(fixture.catalogue);var sql=connection.createStatement()) {
            assertEquals(1,sql.executeUpdate("UPDATE zone_registry.zone SET deadline=clock_timestamp() WHERE phase='STARTING'"));
        }
    }

    /** Refusing entry must preserve warm counters and avoid rematerialising the stock.
     * @param worlds loaded fixed zone before the clock starts
     * @param accounts fenced store */
    private static void refusedEntry(Worlds worlds,Accounts accounts) {
        var repo=accounts.getPossessions();
        var id=UUID.randomUUID();
        var hero=new org.jadv.protocol.model.Hero(id,"Wera","human","paladin");
        var race=accounts.getHeroes().races().stream().filter(r->r.id().equals("human")).findFirst().orElseThrow();
        long revision=repo.revision(id);
        assertEquals(revision,repo.cached(id));
        long reads=repo.getReads().getComplete().sum();
        worlds.lock(accounts.level(),true);
        try {
            var refused=assertThrows(IllegalArgumentException.class,()->worlds.enter(hero,race,Worlds.Entry.NEW));
            assertEquals("Gebiet gesperrt.",refused.getMessage());
            assertEquals(reads,repo.getReads().getComplete().sum());
            assertEquals(revision,repo.cached(id));
        } finally { worlds.lock(accounts.level(),false); }
    }

    /** Exercise direct placement and force a deadline to expire inside a real SQL mutation.
     * @param settings local configuration
     * @param registry independent directory reader
     * @param fixture private deployment
     * @return released owner for late delivery tests
     * @throws Exception if a competing writer succeeds or a rejected mutation survives */
    private static Registry.Owner local(ServerSettings settings,Registry registry,ZoneFixture fixture) throws Exception {
        var db=new Database(settings,false);
        db.retain();
        var accounts=new Accounts(db);
        var sessions=new Sessions(accounts);
        try (var node=new ClusterNode(db,sessions,PeerKeys::new)) {
            node.load();
            refusedEntry(sessions.getWorlds(),accounts);
            sessions.start();
            node.publish();
            var owner=db.fence().getOwner();
            var command=new Placement.Request(UUID.randomUUID(),System.currentTimeMillis()+30_000,owner,owner);
            try (var a=ZoneFixture.connect(fixture.catalogue);var b=ZoneFixture.connect(fixture.store)) {
                var before=epoch(a);
                registry.renew(owner,false);
                deadline(a,"zone_registry.zone",before);
                before=epoch(b);
                db.fence().update(false);
                deadline(b,"zone_store.writer",before);
            }
            assertTrue(node.reserve(command));
            assertTrue(node.reserve(command));
            assertEquals(1,sessions.load().reserved());
            assertFalse(node.reserve(new Placement.Request(UUID.randomUUID(),command.until(),owner,owner)));
            assertThrows(SQLException.class,()->registry.reserve(owner.instance()));
            var held=new java.util.concurrent.CountDownLatch(1);
            var finish=new java.util.concurrent.CountDownLatch(1);
            var time=new java.util.concurrent.atomic.AtomicLong();
            var clock=new LeaseClock(()->0,time::get);
            assertTrue(clock.confirm(clock.sample()));
            var stale=new Database(settings,false);
            stale.bindFence(new ZoneFence(stale,owner,clock,"drachenwiese"));
            try (var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var writer=workers.submit(()->stale.transaction(c->{
                    try (var sql=c.createStatement()) {
                        assertEquals(1,sql.executeUpdate("UPDATE accounts.account SET wizard=true WHERE login='Walker'"));
                        held.countDown();
                        try { assertTrue(finish.await(5,TimeUnit.SECONDS)); }
                        catch (InterruptedException stopped) { throw new SQLException(stopped); }
                    }
                    return null;
                }));
                assertTrue(held.await(5,TimeUnit.SECONDS));
                var conflict=assertThrows(SQLException.class,()->db.control(c->{
                    try (var sql=c.createStatement()) {
                        sql.execute("SELECT 1 FROM zone_store.writer WHERE zone='drachenwiese' FOR UPDATE NOWAIT");
                    }
                    return null;
                }));
                assertEquals("55P03",conflict.getSQLState());
                var renew=workers.submit(()->{ db.fence().update(false); return null; });
                assertThrows(java.util.concurrent.TimeoutException.class,()->renew.get(150,TimeUnit.MILLISECONDS));
                time.set(25_000);
                finish.countDown();
                var rejected=assertThrows(java.util.concurrent.ExecutionException.class,()->writer.get(5,TimeUnit.SECONDS));
                assertEquals("JA207",assertInstanceOf(SQLException.class,rejected.getCause()).getSQLState());
                renew.get(5,TimeUnit.SECONDS);
            }
            assertFalse(new Accounts(db).list().stream().anyMatch(Accounts.User::wizard));
            node.drain();
            sessions.stop();
            node.release();
            assertThrows(SQLException.class,()->stale.fence().update(false));
            return owner;
        } finally { db.release(); }
    }

    /** Sample the clock of the target instead of assuming client and database clocks match.
     * @param connection test database
     * @return UTC epoch in microseconds
     * @throws SQLException on clock failure */
    private static long epoch(java.sql.Connection connection) throws SQLException {
        try (var sql=connection.createStatement();var row=sql.executeQuery(
                "SELECT (extract(epoch from clock_timestamp())*1000000)::bigint")) {
            assertTrue(row.next());
            return row.getLong(1);
        }
    }

    /** Require exactly thirty seconds within the interval that brackets the server update.
     * @param connection test database
     * @param table fixed table name
     * @param before database time immediately preceding renewal
     * @throws SQLException on inaccessible deadline */
    private static void deadline(java.sql.Connection connection,String table,long before) throws SQLException {
        long after=epoch(connection);
        try (var sql=connection.createStatement();var row=sql.executeQuery(
                "SELECT (extract(epoch from deadline)*1000000)::bigint FROM "+table+" WHERE zone='drachenwiese'")) {
            assertTrue(row.next());
            long issued=row.getLong(1)-30_000_000;
            assertTrue(issued>=before && issued<=after);
        }
    }

    /** Test retries, false identities, incorrect term, version and TLS endpoint pinning.
     * @param a origin deployment
     * @param b recipient deployment
     * @param sender active caller
     * @param target active target
     * @throws Exception on dispatch failure */
    private static void remote(ServerSettings a,ServerSettings b,Registry.Owner sender,Registry.Owner target) throws Exception {
        var keys=new PeerKeys(NodeSettings.read(a),a.getValues());
        var peer=NodeSettings.read(b).self();
        var service=PlacementServer.remote(peer,keys);
        var until=System.currentTimeMillis()+30_000;
        var cmd=new Placement.Request(UUID.randomUUID(),until,sender,target);
        assertTrue(service.reserve(cmd));
        assertTrue(service.reserve(cmd));
        assertFalse(service.reserve(new Placement.Request(UUID.randomUUID(),until,sender,target)));
        assertThrows(IOException.class,()->service.reserve(new Placement.Request(cmd.operation(),until-1,sender,target)));
        assertThrows(IOException.class,()->service.reserve(new Placement.Request(UUID.randomUUID(),until,target,target)));
        var expired=new Registry.Owner(target.instance(),target.server(),target.boot(),target.activation(),target.term()-1,1);
        assertThrows(IOException.class,()->service.reserve(new Placement.Request(UUID.randomUUID(),until,sender,expired)));
        var falsePeer=new NodeSettings.Node(peer.id(),peer.zone(),peer.game(),NodeSettings.read(a).self().internal());
        assertThrows(IOException.class,()->PlacementServer.remote(falsePeer,keys).reserve(cmd));
        var bytes=PlacementWire.encode(cmd,null);
        bytes[1]++;
        var request=java.net.http.HttpRequest.newBuilder(peer.internal().resolve(PlacementServer.PATH))
                .header("Content-Type",PlacementServer.TYPE).timeout(java.time.Duration.ofSeconds(4))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
        try (var client=java.net.http.HttpClient.newBuilder().sslContext(keys.context(peer.id())).build()) {
            assertEquals(409,client.send(request,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode());
        }
    }

    /** Compare separate reported players and reservations after at least one heartbeat.
     * @param fixture running servers
     * @throws Exception on missing report */
    private static void awaitReports(ZoneFixture fixture) throws Exception {
        try (var connection=ZoneFixture.connect(fixture.catalogue);var sql=connection.createStatement()) {
            for (int attempt=0;attempt<80;attempt++) {
                try (var r=sql.executeQuery("""
                        SELECT count(*),sum(players),sum(reserved) FROM zone_registry.zone
                        WHERE phase='READY' AND roles='LOGIN,REGISTRY,SIMULATION' AND capacity=1
                        AND heap>0 AND step_ns>0 AND target='db1' AND revision=1
                        """)) {
                    if (r.next() && r.getInt(1)==2 && r.getInt(2)==1 && r.getInt(3)==1) return;
                }
                Thread.sleep(100);
            }
        }
        fail("Missing capacity reports");
    }

    /** Break each database independently. Keep established play only during the confirmed registry window.
     * @param f private deployment
     * @param first origin process
     * @param second destination process
     * @param player live game connection
     * @throws Exception if either process survives booking loss or exits early on registry loss */
    private static void outage(ZoneFixture f,Process first,Process second,AccountConnection player) throws Exception {
        try (var booking=ZoneFixture.connect(f.store);var sql=booking.createStatement()) {
            sql.execute("ALTER DATABASE zone_catalogue ALLOW_CONNECTIONS false");
            sql.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='zone_catalogue'");
            Thread.sleep(8000);
            assertTrue(first.isAlive() && second.isAlive());
            assertEquals("roster",player.send("roster").operation());
            assertThrows(IOException.class,()->{
                try (var fresh=new AccountConnection(NodeSettings.read(f.meadow).self().game())) {
                    fresh.send("hello");
                }
            });
            sql.execute("ALTER DATABASE zone_catalogue ALLOW_CONNECTIONS true");
        }
        try (var catalogue=ZoneFixture.connect(f.catalogue);var sql=catalogue.createStatement()) {
            boolean recovered=false;
            for (int attempt=0;attempt<90 && !recovered;attempt++) {
                try (var r=sql.executeQuery("""
                        SELECT count(*) FROM zone_registry.zone WHERE phase='READY'
                        AND reported>clock_timestamp()-interval '6 seconds'
                        """)) {
                    recovered=r.next() && r.getInt(1)==2;
                }
                if (!recovered) Thread.sleep(100);
            }
            assertTrue(recovered);
            sql.execute("ALTER DATABASE jadv_test ALLOW_CONNECTIONS false");
            sql.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='jadv_test'");
            assertTrue(first.waitFor(15,TimeUnit.SECONDS));
            assertTrue(second.waitFor(15,TimeUnit.SECONDS));
            assertNotEquals(0,first.exitValue());
            assertNotEquals(0,second.exitValue());
        }
    }
}
