package org.jadv.server.account;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.connection.DelayedDeparture;
import org.jadv.server.CounterProbe;
import org.jadv.server.ZoneFixture;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.cluster.MoveChecks;
import org.jadv.server.cluster.StorageProbe;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.Frontier;
import org.jadv.server.reward.Rewards;
import org.jadv.server.social.PassageProbe;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

/** Two real PostgreSQL catalogues and two restricted service roles. */
@Tag("JADV-140")
@EnabledIfEnvironmentVariable(named="JADV_TEST_ZONE_PORT",matches="[0-9]+")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class TargetsIT {
    /** Exercise both sides of the transfer boundary on a fresh isolated cluster.
     * @throws Exception on access, assignment, move, travel or recovery failure */
    @Test void split() throws Exception {
        var root=Path.of(System.getenv("JADV_TEST_ZONE_DIR"));
        try (var f=new ZoneFixture(root,true)) {
            permissions(f.store,f.catalogue);
            permissions(f.catalogue,f.store);
            var db=new Database(f.meadow,false);
            var accounts=new Accounts(db);
            var initial=new HashMap<>(f.meadow.getValues());
            initial.put("JADV_TARGET_DEFAULT","db1");
            initial.put("JADV_TARGET_LEVELS","grenzland=db2");
            initial.put("JADV_TARGET_INSTANCES","grenzland/public=db1");
            f.launch(new ServerSettings(initial),true,"--migrate");
            initial.put("JADV_TARGET_DEFAULT","db2");
            initial.remove("JADV_TARGET_LEVELS");
            initial.remove("JADV_TARGET_INSTANCES");
            f.launch(new ServerSettings(initial),true,"--migrate");
            revision(f.store,1);
            initial.put("JADV_RESIDENTS",initial.get("JADV_RESIDENTS").replace("/west","/north"));
            f.launch(new ServerSettings(initial),false,"--migrate");
            accounts.create("Manager","manager-test-only",false,true,false);
            var user=accounts.create("Walker","walker-test-only",false,false,false);
            var hero=accounts.getHeroes().create(user.id(),"Winta","human","paladin").id();
            accounts.getPositions().save(Map.of(hero,new de.jadventure.world.simulation.facade.Party.Location("drachenwiese",Frontier.ROAD)),Map.of());
            db.transaction(c->Rewards.money(c,hero,5));
            StorageProbe.describe(f,root);
            StorageProbe.pools(f);
            var admin=operator(f.meadow,true);
            f.launch(operator(f.meadow,false),false,"--stage-zone=grenzland:1:db2");
            readOnly(f);
            var first=f.launch(f.meadow,true);
            resident(f,3);
            measured(f);
            f.launch(admin,false,"--stage-zone=grenzland:1:db2");
            ZoneFixture.stop(first);
            MoveChecks.preflight(f,admin);
            beforeCopy(f,admin);
            transfer(f,admin);
            f.launch(f.frontier,true,"--check-ready");
            StorageProbe.three(f);
            new PassageProbe(f,accounts).exercise();
            CounterProbe.compete(root,f,accounts);
            MoveChecks.outstanding(f,admin);
            var prior=MoveChecks.snapshot(f.catalogue);
            var ledger=MoveChecks.ledger(f);
            MoveChecks.rollback(f,admin);
            f.launch(admin,true,"--stage-zone=grenzland:3:db1");
            assertEquals(prior,MoveChecks.snapshot(f.store));
            assertEquals(ledger,MoveChecks.ledger(f));
            f.launch(admin,true,"--finish-zone=grenzland:3:db1");
            revision(f.store,4);
            revision(f.catalogue,-3);
            assertEquals(prior,MoveChecks.snapshot(f.store));
            assertEquals(ledger,MoveChecks.ledger(f));
            ZoneFixture.stop(f.launch(f.frontier,true));
            assertEquals(prior.loads()+1,MoveChecks.snapshot(f.store).loads());
            f.launch(f.frontier,true,"--check-ready");
            f.launch(admin,true,"--stage-zone=grenzland:4:db2");
            f.launch(admin,true,"--finish-zone=grenzland:4:db2");
            outage(f,hero);
        }
    }

    /** Check shared-pool activation samples against the actual registry entry.
     * @param f deployment
     * @throws Exception on absent or inconsistent reporting */
    private static void measured(ZoneFixture f) throws Exception {
        try (var c=ZoneFixture.connect(f.store);var q=c.createStatement()) {
            for (int attempt=0;attempt<80;attempt++) {
                try (var r=q.executeQuery("""
                        SELECT COUNT(DISTINCT s.activation) FROM accounts.sample s
                        JOIN zone_registry.zone z ON z.activation=s.activation
                        WHERE s.destination IN ('drachenwiese/west','grenzland/east')
                        AND s.summary LIKE '%Rollen [SIMULATION]%' AND s.summary LIKE '%Frei 0 %'
                        AND s.summary LIKE '%Aufnahme false%'
                        """)) {
                    if (r.next() && r.getInt(1)==2) return;
                }
                Thread.sleep(100);
            }
        }
        fail("Missing independent resident metrics");
    }

    /** Confirm actual timed simulations and separate destinations within one JVM.
     * @param f isolated service
     * @param expected number of active simulations
     * @throws Exception on absent or misplaced simulation */
    private static void resident(ZoneFixture f,int expected) throws Exception {
        try (var c=ZoneFixture.connect(f.store);var sql=c.createStatement()) {
            for (int attempt=0;attempt<110;attempt++) {
                try (var rows=sql.executeQuery("""
                        SELECT count(*),count(DISTINCT server),count(DISTINCT instance),
                            count(*) FILTER(WHERE zone IN ('drachenwiese','drachenwiese/west') AND target='db1'),
                            count(*) FILTER(WHERE zone LIKE 'grenzland%' AND target='db2'),
                            count(DISTINCT boot),count(DISTINCT activation)
                        FROM zone_registry.zone WHERE phase='READY' AND step_ns>0
                        AND reported>clock_timestamp()-interval '7 seconds'
                        """)) {
                    if (rows.next() && rows.getInt(1)==expected && rows.getInt(2)==(expected==4?2:1)
                            && rows.getInt(3)==expected && rows.getInt(4)==2 && rows.getInt(5)==expected-2
                            && rows.getInt(6)==rows.getInt(2) && rows.getInt(7)==expected) return;
                }
                Thread.sleep(100);
            }
        }
        fail("Missing independently ticking assigned instances");
    }

    /** Prove that all checks work on a connection without write access.
     * @param f isolated service
     * @throws Exception if readiness needs write privileges */
    private static void readOnly(ZoneFixture f) throws Exception {
        try (var c=f.administrator();var sql=c.createStatement()) {
            for (var role:java.util.List.of("player1","player2"))
                sql.execute("ALTER ROLE "+role+" SET default_transaction_read_only=on");
            f.launch(f.meadow,true,"--check-ready");
            for (var role:java.util.List.of("player1","player2"))
                sql.execute("ALTER ROLE "+role+" RESET default_transaction_read_only");
        }
    }

    /** Independently stop the instance database while an existing player remains in the meadow.
     * @param f disposable deployment
     * @param hero traveller waiting at the gate
     * @throws Exception on fallback, cross-zone failure or lost connection */
    private static void outage(ZoneFixture f,UUID hero) throws Exception {
        var first=f.launch(f.meadow,true);
        var second=f.launch(f.frontier,true);
        resident(f,4);
        var address=NodeSettings.read(f.meadow).self().game();
        try (var player=new DelayedDeparture(address,hero);var c=f.administrator();var sql=c.createStatement()) {
            long start=System.nanoTime();
            sql.execute("ALTER DATABASE zone_catalogue ALLOW_CONNECTIONS false");
            sql.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='zone_catalogue'");
            assertTrue(second.waitFor(16,TimeUnit.SECONDS));
            String evidence=f.latestLog();
            assertTrue(evidence.contains("alert=STORAGE target=db2 grant=CONTENT state=STOP"));
            assertFalse(evidence.contains(f.catalogue.get("JADV_DB_PASSWORD")));
            assertTrue(first.isAlive());
            player.reject();
            assertTrue(System.nanoTime()-start<TimeUnit.SECONDS.toNanos(25));
            try (var q=c.prepareStatement("""
                    SELECT balance FROM game_world.wallet WHERE hero_id=? AND NOT EXISTS
                       (SELECT 1 FROM game_world.journey WHERE hero_id=?)
                    """)) {
                q.setObject(1,hero);
                q.setObject(2,hero);
                try (var row=q.executeQuery()) {
                    assertTrue(row.next());
                    assertEquals(5,row.getLong(1));
                }
            }
            resident(f,2);
            f.launch(f.frontier,false,"--check-ready");
            f.launch(f.frontier,false);
            revision(f.store,-4);
            ZoneFixture.stop(first);
            first=f.launch(f.meadow,true);
            assertTrue(first.isAlive());
            resident(f,2);
            sql.execute("ALTER DATABASE zone_catalogue ALLOW_CONNECTIONS true");
        } finally { ZoneFixture.stop(first); }
        revision(f.catalogue,5);
    }

    /** Prepare a test account independently of database privileges.
     * @param service deployment
     * @param admin choose the unrestricted administrator or a normal player
     * @return test-only offline login */
    private static ServerSettings operator(ServerSettings service,boolean admin) {
        var values=new HashMap<>(service.getValues());
        values.put("JADV_MOVE_USER",admin?"Manager":"Walker");
        values.put("JADV_MOVE_PASSWORD",admin?"manager-test-only":"walker-test-only");
        return new ServerSettings(values);
    }

    /** Exercise an actual connection in each direction.
     * @param own isolated service credential
     * @param foreign other physical database
     * @throws Exception on failed admission, elevated privileges or unexpected cross access */
    private static void permissions(Map<String,String> own,Map<String,String> foreign) throws Exception {
        try (var c=ZoneFixture.connect(own);var sql=c.createStatement();var row=sql.executeQuery(
                "SELECT rolsuper,rolinherit,rolcreatedb,rolcreaterole FROM pg_roles WHERE rolname=current_user")) {
            assertTrue(row.next());
            for (int i=1;i<=4;i++) assertFalse(row.getBoolean(i));
        }
        var crossed=new HashMap<>(own);
        crossed.put("JADV_DB_URL",foreign.get("JADV_DB_URL"));
        assertEquals("42501",assertThrows(SQLException.class,()->{
            try (var c=ZoneFixture.connect(crossed)) { fail("Unexpected database access"); }
        }).getSQLState());
    }

    /** Check the unique frontier row in its physical database.
     * @param access destination
     * @param expected signed revision
     * @throws SQLException on access failure */
    private static void revision(Map<String,String> access,long expected) throws SQLException {
        try (var c=ZoneFixture.connect(access);var sql=c.createStatement();var r=sql.executeQuery(
                "SELECT revision FROM zone_data.area WHERE zone='grenzland'")) {
            assertTrue(r.next());
            assertEquals(expected,r.getLong(1));
            assertFalse(r.next());
        }
    }

    /** Stop before the first destination write. The original source must resume on a new revision.
     * @param f disposable deployment
     * @param admin verified administrator
     * @throws Exception on unguarded admission or loss of the source */
    private static void beforeCopy(ZoneFixture f,ServerSettings admin) throws Exception {
        try (var c=f.administrator();var sql=c.createStatement()) {
            sql.execute("ALTER DATABASE zone_catalogue ALLOW_CONNECTIONS false");
            f.launch(admin,false,"--stage-zone=drachenwiese:1:db2");
            f.launch(f.frontier,false,"--check-ready");
            f.launch(admin,true,"--cancel-zone=drachenwiese:1:db2");
            f.launch(f.meadow,true,"--check-ready");
            sql.execute("ALTER DATABASE zone_catalogue ALLOW_CONNECTIONS true");
        }
        try (var c=ZoneFixture.connect(f.store);var sql=c.createStatement();var row=sql.executeQuery("""
                SELECT count(*) FROM zone_registry.zone WHERE zone='drachenwiese' AND revision=2 AND target='db1'
                """)) {
            assertTrue(row.next());
            assertEquals(1,row.getInt(1));
        }
    }

    /** Freeze the entire network, cancel once and commit once. Interfere after staging.
     * @param f disposable deployment
     * @param admin verified administrator
     * @throws Exception on premature admission or invalid revision */
    private static void transfer(ZoneFixture f,ServerSettings admin) throws Exception {
        f.launch(admin,true,"--stage-zone=grenzland:1:db2");
        revision(f.catalogue,-2);
        f.launch(f.meadow,false);
        f.launch(f.frontier,false);
        try (var c=ZoneFixture.connect(f.catalogue);var sql=c.createStatement()) {
            assertEquals(1,sql.executeUpdate("UPDATE zone_data.area SET digest='damaged' WHERE zone='grenzland'"));
        }
        f.launch(admin,false,"--finish-zone=grenzland:1:db2");
        f.launch(admin,true,"--cancel-zone=grenzland:1:db2");
        revision(f.store,2);
        f.launch(admin,false,"--stage-zone=grenzland:1:db2");
        f.launch(admin,true,"--stage-zone=grenzland:2:db2");
        try (var c=ZoneFixture.connect(f.store);var sql=c.createStatement()) {
            sql.execute("ALTER TABLE zone_registry.zone ADD CONSTRAINT stop_switch CHECK(revision<>3)");
            f.launch(admin,false,"--finish-zone=grenzland:2:db2");
            revision(f.store,-2);
            revision(f.catalogue,3);
            f.launch(f.meadow,false,"--check-ready");
            f.launch(admin,false,"--cancel-zone=grenzland:2:db2");
            sql.execute("ALTER TABLE zone_registry.zone DROP CONSTRAINT stop_switch");
        }
        f.launch(admin,true,"--finish-zone=grenzland:2:db2");
        revision(f.store,-2);
        revision(f.catalogue,3);
        f.launch(admin,false,"--cancel-zone=grenzland:2:db2");
    }
}
