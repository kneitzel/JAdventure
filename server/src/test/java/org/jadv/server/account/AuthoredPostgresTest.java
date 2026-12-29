package org.jadv.server.account;

import com.fasterxml.jackson.core.type.TypeReference;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Game;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.LoadSeed;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.TestStore;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.preview.LocalTestSetup;
import org.jadv.server.recovery.StoreCopy;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises hosted JDBC against physically separate disposable PostgreSQL account databases. */
@Tag("JADV-202")
@EnabledIfEnvironmentVariable(named="JADV_TEST_PG_PORT",matches="[0-9]+")
final class AuthoredPostgresTest {
    /** Assets, checked packages, private test logins and archive members are local to this run. */
    @TempDir Path temp;

    /** Created by JUnit. */
    AuthoredPostgresTest() {}

    /**
     * Imports and enters the authored world using PostgreSQL, verifies exclusive service authority,
     * and checks the original stored package and hero in a recovered physical archive before approval.
     * @throws Exception on storage, archive, package or account session failure
     */
    @Test @Tag("JADV-171")
    void importsStartsAndCopiesExactWorld() throws Exception {
        var settings=settings("jadv_authored_test",false);
        var cluster=new HashMap<>(settings);
        cluster.put("JADV_MODE","CLUSTER");
        cluster.put("JADV_ROLES","REGISTRY,LOGIN,PLAYERS,SIMULATION");
        var clusterSettings=new ServerSettings(cluster);
        assertThrows(IllegalArgumentException.class,()->new Database(clusterSettings,false));
        var database=fresh(settings);
        database.migrate();
        assertThrows(IllegalStateException.class,()->database.verify(true,true));
        var accounts=new Accounts(database);
        accounts.bootstrap(secret->assertTrue(secret.length()>30));
        accounts.bootstrap(secret->{ throw new AssertionError("Unexpected second bootstrap credential"); });
        database.verify(true,true);
        TestStore.verifyMode(database);
        assertThrows(IllegalStateException.class,()->WorldContentImport.runtime(database));

        Path packageDirectory=temp.resolve("initial");
        var initial=BundledWorldFixture.snapshot(packageDirectory);
        Path broken=Files.createDirectory(temp.resolve("broken"));
        Files.writeString(broken.resolve("Manifest.json"),"{}");
        assertThrows(IllegalStateException.class,()->WorldContentImport.run(database,"--import-world="+broken));
        assertEquals(0,count(database,"SELECT COUNT(*) FROM game_world.world_content_head"));
        assertThrows(SQLException.class,()->database.transaction(connection->{
            assertTrue(WorldContentStore.initialize(connection,initial));
            throw new SQLException("forced rollback");
        }));
        assertEquals(0,count(database,"SELECT COUNT(*) FROM game_world.world_content_edition"));

        WorldContentImport.run(database,"--import-world="+packageDirectory);
        assertTrue(WorldContentImport.runtime(database)!=null);
        WorldContentImport.run(database,"--import-world="+packageDirectory);
        assertEquals(1,count(database,"SELECT COUNT(*) FROM game_world.world_content_edition"));
        var changed=changedTitle(initial);
        Path replacement=temp.resolve("replace");
        ContentPackage.materialize(changed,replacement);
        assertNotEquals(initial.edition().fingerprint(),changed.edition().fingerprint());
        assertThrows(IllegalStateException.class,()->WorldContentImport.run(database,"--import-world="+replacement));
        var exported=temp.resolve("exported");
        WorldContentImport.run(database,"--export-world="+exported);
        assertSameBytes(initial,ContentPackage.snapshot(exported,Map.of()));

        String password=Passwords.token();
        var user=accounts.create("authored-player",password,false,false,false);
        UUID hero;
        database.retain();
        var sessions=new Sessions(accounts);
        try {
            database.allowStart();
            var competitor=new Database(settings,false);
            assertThrows(IllegalStateException.class,competitor::allowStart);
            assertThrows(SQLException.class,()->competitor.maintenance(()->{
                throw new AssertionError("Offline test ran with an active writer");
            }));
            competitor.release();
            sessions.getWorlds().restartAuthored();
            sessions.start();
            String token=sessions.login("authored-player",password,false).token();
            hero=sessions.roster(token,"create",Roster.command("Alo","human",null).choose("warrior")).heroes().getFirst().id();
            var entered=sessions.roster(token,"enter",Roster.command("","",hero).choose("warrior"));
            assertEquals(hero,entered.selected());
            assertTrue(entered.level().startsWith("authored-"));
            var party=sessions.getWorlds().area(hero).party();
            assertEquals(128,party.terrain().width());
            assertTrue(party.inhabitants().stream().anyMatch(animal->animal.role().equals("HARE")));
            assertNull(party.dragonId());
            sessions.tick();
        } finally {
            try { sessions.halt(); }
            finally { database.release(); }
        }

        var reopened=new Database(settings,false);
        assertSameBytes(initial,reopened.transaction(WorldContentStore::load));
        assertEquals(hero,new Accounts(reopened).getHeroes().require(user.id(),hero).id());
        var source=new StoreCopy("db1",reopened);
        source.idle();
        var archive=Files.createDirectory(temp.resolve("archive"));
        reopened.maintenance(()->{
            try { source.capture(archive); }
            catch (java.io.IOException failure) { throw new SQLException("Private archive failed.",failure); }
        });
        var restored=fresh(settings("jadv_authored_recovery",false));
        var destination=new StoreCopy("db1",restored);
        destination.restore(archive);
        assertThrows(IllegalStateException.class,()->restored.verify(true));
        assertSameBytes(initial,restored.transaction(WorldContentStore::load));
        assertEquals(hero,new Accounts(restored).getHeroes().require(user.id(),hero).id());
        System.out.println("AUTHORED_POSTGRES original-world-fingerprint="+initial.edition().fingerprint());
    }

    /**
     * Forces rollback of the complete initial account batch, resumes with the preserved private credentials
     * and confirms that selected roles, an ordinary store and backend-only test commands remain separate.
     * @throws Exception on account preparation, database or credentials file failure
     */
    @Test @Tag("JADV-182")
    void preparesAndResumesOnlyIsolatedAccounts() throws Exception {
        var normal=settings("jadv_authored_access",false);
        var test=settings("jadv_authored_access",true);
        var ordinary=fresh(normal);
        ordinary.migrate();
        TestStore.verifyMode(ordinary);
        var database=new Database(test,false);
        assertThrows(IllegalStateException.class,()->TestStore.verifyMode(database));
        var access=privateDirectory("access");
        Path credentials=access.resolve("access.json");
        assertThrows(IllegalStateException.class,()->LocalTestSetup.prepare(ordinary,access));
        assertFalse(Files.exists(credentials));

        database.transaction(connection->{
            try (var sql=connection.createStatement()) {
                sql.execute("ALTER TABLE game_world.local_test ADD CONSTRAINT fixture_no_marker CHECK (id=2)");
            }
            return null;
        });
        assertThrows(IllegalStateException.class,()->LocalTestSetup.prepare(database,access));
        assertEquals(0,count(database,"SELECT COUNT(*) FROM accounts.account"));
        assertEquals(0,count(database,"SELECT COUNT(*) FROM game_world.local_test"));
        byte[] generated=Files.readAllBytes(credentials);
        assertEquals(PosixFilePermissions.fromString("rw-------"),Files.getPosixFilePermissions(credentials));
        database.transaction(connection->{
            try (var sql=connection.createStatement()) {
                sql.execute("ALTER TABLE game_world.local_test DROP CONSTRAINT fixture_no_marker");
            }
            return null;
        });

        LocalTestSetup.prepare(database,access);
        database.verify(true,true);
        TestStore.verifyMode(database);
        assertThrows(IllegalStateException.class,()->TestStore.verifyMode(ordinary));
        assertThrows(IllegalStateException.class,()->LocalTestSetup.requirePrepared(database));
        assertThrows(IllegalStateException.class,()->LocalTestSetup.player(database));
        assertEquals(8,count(database,"SELECT COUNT(*) FROM accounts.account"));
        assertEquals(0,count(database,"SELECT COUNT(*) FROM game_world.hero"));
        List<LocalTestSetup.Login> logins=Game.JSON.readValue(generated,new TypeReference<>() {});
        var accounts=new Accounts(database);
        var identities=new ArrayList<UUID>();
        for (var login:logins) {
            var owner=accounts.authenticate(login.name(),login.password());
            assertEquals(login.name().equals("test-admin"),owner.admin());
            assertEquals(login.name().equals("test-editor"),owner.wizard());
            identities.add(owner.id());
        }
        LocalTestSetup.prepare(database,access);
        assertArrayEquals(generated,Files.readAllBytes(credentials));
        for (int i=0;i<logins.size();i++) {
            var login=logins.get(i);
            assertEquals(identities.get(i),accounts.authenticate(login.name(),login.password()).id());
        }
        var wrong=privateDirectory("wrong");
        assertThrows(IllegalStateException.class,()->LocalTestSetup.prepare(database,wrong));
        assertFalse(Files.exists(wrong.resolve("access.json")));
    }

    /**
     * @param name directory name within the test fixture
     * @return owner-only directory
     * @throws java.io.IOException if the local directory cannot be created
     */
    private Path privateDirectory(String name) throws java.io.IOException {
        return Files.createDirectory(temp.resolve(name),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
    }

    /**
     * @param store fixed name in the isolated PostgreSQL instance
     * @param test explicit prepared-account login mode
     * @return scoped configuration using only the verified loopback cluster
     */
    private static Map<String,String> settings(String store,boolean test) {
        int port=Integer.parseInt(System.getenv("JADV_TEST_PG_PORT"));
        var settings=new HashMap<>(Map.of("JADV_ACCOUNT_LEVEL","jadventure","JADV_MODE","STANDALONE",
                "JADV_DB_PROFILE","postgresql","JADV_DB_URL","jdbc:postgresql://127.0.0.1:"+port+"/"+store,
                "JADV_DB_USER","jadv","JADV_DB_PASSWORD",System.getenv("JADV_TEST_PG_PASSWORD")));
        if (test) settings.put(ServerSettings.TEST_MODE,"1");
        return settings;
    }

    /**
     * @param settings scoped credentials for a dedicated empty catalog
     * @return configured unpublished account store
     * @throws SQLException if the cluster identity or database emptiness cannot be confirmed
     */
    private static Database fresh(Map<String,String> settings) throws SQLException {
        var checked=new HashMap<>(settings);
        checked.put("JADV_TEST_PG_CLUSTER",System.getenv("JADV_TEST_PG_CLUSTER"));
        LoadSeed.disposable(checked,true);
        return new Database(settings);
    }

    /**
     * @param initial original authored package
     * @return independent valid edition with different manifest content
     * @throws java.io.IOException if the checked package cannot be materialized
     */
    private static ContentPackage.Snapshot changedTitle(ContentPackage.Snapshot initial) throws java.io.IOException {
        var definitions=new ArrayList<>(initial.edition().definitions());
        var world=definitions.stream().filter(entry->entry.kind()==WorldProject.Kind.WORLD).findFirst().orElseThrow();
        var change=world.data();
        change.withObject("name").put("de","Abweichender PostgreSQL-Prüfstand");
        definitions.remove(world);
        definitions.add(new WorldProject.Definition(world.kind(),world.id(),world.revision(),world.path(),change));
        return ContentPackage.compose(WorldProject.fromDefinitions(definitions),null,initial);
    }

    /**
     * @param expected approved package supplied to the one-time import
     * @param actual recovered or exported package
     */
    private static void assertSameBytes(ContentPackage.Snapshot expected,ContentPackage.Snapshot actual) {
        assertEquals(expected.edition().fingerprint(),actual.edition().fingerprint());
        assertEquals(expected.files().keySet(),actual.files().keySet());
        var files=actual.files();
        expected.files().forEach((name,bytes)->assertArrayEquals(bytes,files.get(name),name));
    }

    /**
     * @param database disposable account store
     * @param query fixed SQL count in this test
     * @return number of rows
     * @throws SQLException if the query fails
     */
    private static int count(Database database,String query) throws SQLException {
        return database.transaction(connection->{
            try (var sql=connection.createStatement();var row=sql.executeQuery(query)) {
                assertTrue(row.next());
                return row.getInt(1);
            }
        });
    }
}
