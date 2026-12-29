package org.jadv.server.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.release.WorldContentImport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises configuration precedence and non-mutating readiness independently of Quarkus. */
final class ServerSettingsTest {
    /** Creates the isolated fixture for JUnit. */
    ServerSettingsTest() {}

    /** One private file tree per test. */
    @TempDir
    Path root;

    /**
     * Describes a dedicated fresh deployment.
     * @return process environment for this test
     */
    private Map<String,String> embedded() {
        return Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2","JADV_DB_PATH",root.resolve("store").toString());
    }

    /**
     * Checks file versioning, source order and rejection of ambiguous settings.
     * @throws IOException on temporary file failure
     */
    @Test
    void file() throws IOException {
        var path=root.resolve("config");
        var env=new HashMap<>(embedded());
        assertEquals(60,new ServerSettings(env).getGameplay().idleSeconds());
        assertEquals(2,new ServerSettings(env).getGameplay().workers());
        env.put("JADV_SIMULATION_THREADS","1");
        assertEquals(1,new ServerSettings(env).getGameplay().workers());
        for (String invalid:java.util.List.of("0","17")) {
            env.put("JADV_SIMULATION_THREADS",invalid);
            assertThrows(IllegalArgumentException.class,()->new ServerSettings(env));
        }
        env.remove("JADV_SIMULATION_THREADS");
        assertEquals("6",new ServerSettings(env).getValues().get("JADV_DB_POOL_SIZE"));
        env.put("JADV_CONFIG",path.toString());
        String header="JADV_CONFIG_VERSION=1\n";
        Files.writeString(path,header+"JADV_DB_POOL_SIZE=8\nJADV_HERO_LIMIT=7\n");
        assertEquals("8",new ServerSettings(env).getValues().get("JADV_DB_POOL_SIZE"));
        env.put("JADV_DB_POOL_SIZE","12");
        var settings=new ServerSettings(env);
        var db=new Database(settings.getValues(),false);
        assertEquals(12,db.getCapacity());
        assertEquals(7,new Accounts(db).getHeroes().getLimit());
        for (String invalid:new String[]{"","JADV_CONFIG_VERSION=2",header+"JADV_DB_PASSWORD=hidden",
                header+"JADV_DB_USER=hidden",header+"JADV_WEB_KEYSTORE_PASSWORD=hidden",header+"JADV_UNKNOWN=hidden",
                header+"JADV_DB_POOL_SIZE=7\nJADV_DB_POOL_SIZE=9",header+"JADV_CONFIG=hidden"}) {
            Files.writeString(path,invalid);
            var failure=assertThrows(IllegalArgumentException.class,()->new ServerSettings(env));
            assertFalse(failure.getMessage().contains("hidden"));
        }
    }

    /**
     * Rejects prohibited credentials even in a lower-priority source.
     * @throws IOException on temporary file failure
     */
    @Test
    void hiddenFileCredentials() throws IOException {
        var path=root.resolve("config");
        Files.writeString(path,"JADV_CONFIG_VERSION=1\nJADV_DB_URL=jdbc:postgresql://localhost/db?password=hidden\n");
        var env=Map.of("JADV_CONFIG",path.toString(),"JADV_MODE","STANDALONE","JADV_DB_PROFILE","postgresql",
                "JADV_DB_URL","jdbc:postgresql://localhost/db","JADV_DB_USER","test","JADV_DB_PASSWORD","local");
        var failure=assertThrows(IllegalArgumentException.class,()->new ServerSettings(env));
        assertTrue(failure.getMessage().contains("JADV_DB_URL"));
        assertFalse(failure.getMessage().contains("hidden"));
    }

    /** Reject account options without a profile and all illegal combinations before opening a file. */
    @Test
    void boundaries() {
        assertEquals(ServerSettings.Mode.DEMO,new ServerSettings(Map.of()).getMode());
        assertTrue(new ServerSettings(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH","local")).isLocal());
        for (String key:Set.of("JADV_UNKNOWN","JADV_DB_POOL_SIZE","JADV_MODE","JADV_WEB_PORT","JADV_CHAT_SAY"))
            assertThrows(IllegalArgumentException.class,()->new ServerSettings(Map.of(key,"hidden")));
        assertThrows(IllegalArgumentException.class,()->new ServerSettings(Map.of("JADV_MODE","STANDALONE")));
        for (String field:new String[]{"EXPLORATION_PAGES=15","EXPLORATION_PAGES=16385","IDLE_SECONDS=0","IDLE_SECONDS=86401","MODE=DEMO","MODE=CLUSTER","ROLES=LOGIN","LEVEL_CAPACITY=0","GROUP_SIZE=7",
                "FOLLOW_DISTANCE=NaN","FOLLOW_DISTANCE=0","HERO_LIMIT=26","WEB_HOST=0.0.0.0","PORT=8788",
                "WEB_KEYSTORE_PASSWORD=hidden","CHAT_SYSTEM=hidden","OPERATION_DAYS=3651","FRONTIER_BOSS=yes",
                "DIAGNOSTIC_DAYS=0","CHAT_CONTENT_DAYS=366","WEB_PORT=-1","CHAT_META_DAYS=0","LEVEL=one"}) {
            var env=new HashMap<>(embedded());
            var parts=field.split("=");
            env.put("JADV_"+parts[0],parts[1]);
            assertFalse(assertThrows(IllegalArgumentException.class,()->new ServerSettings(env),parts[0])
                    .getMessage().contains("hidden"));
        }
        var env=new HashMap<>(embedded());
        env.put("JADV_CHAT_META_DAYS","1");
        env.put("JADV_CHAT_SAY","CONTENT");
        assertThrows(IllegalArgumentException.class,()->new ServerSettings(env));
        env.put("JADV_CHAT_SAY","META");
        assertDoesNotThrow(()->new ServerSettings(env));
    }

    /**
     * Checks that an incomplete inventory blocks both admission and setup.
     * @throws SQLException on test fixture failure
     */
    @Test
    void incompleteInventory() throws SQLException {
        var db=new Database(embedded());
        db.initialize();
        new Accounts(db).bootstrap(secret->{});
        db.transaction(connection->{
            try (var sql=connection.createStatement()) {
                assertEquals(1,sql.executeUpdate("DELETE FROM game_world.item_state"));
            }
            return null;
        });
        var service=new Database(embedded(),false);
        for (boolean ready:new boolean[]{false,true})
            assertTrue(assertThrows(IllegalStateException.class,()->service.verify(ready))
                    .getMessage().contains("Bestandskopf"));
    }

    /** Qualify both complete host lists, a reversible home assignment and the local probe port. */
    @Test @org.junit.jupiter.api.Tag("JADV-154") void candidates() {
        var env=new HashMap<String,String>();
        env.put("JADV_MODE","CLUSTER");
        env.put("JADV_DB_PROFILE","postgresql");
        env.put("JADV_DB_URL","jdbc:postgresql://127.0.0.1:1/test");
        env.put("JADV_DB_USER","test");
        env.put("JADV_DB_PASSWORD","hidden");
        String home=java.util.UUID.randomUUID().toString();
        String replica=java.util.UUID.randomUUID().toString();
        env.put("JADV_FIXED_ZONES","drachenwiese,"+java.util.UUID.randomUUID()+",ws://127.0.0.1:8587,https://127.0.0.1:8590"
                +";grenzland,"+home+",ws://127.0.0.1:8787,https://127.0.0.1:8790");
        env.put("JADV_ROLES","SIMULATION,LOGIN");
        env.put("JADV_SERVER_ID",home);
        env.put("JADV_SERVER_NAME","Tor");
        for (String part:java.util.List.of("KEY","TRUST")) {
            env.put("JADV_INTERNAL_"+part,part+".p12");
            env.put("JADV_INTERNAL_"+part+"_PASSWORD","hidden");
        }
        env.put("JADV_STATUS_PORT","8791");
        env.put("JADV_RESIDENTS","grenzland/east@grenzland");
        var fixed=NodeSettings.read(new ServerSettings(env));
        env.put("JADV_RESIDENTS","grenzland/east@auto:grenzland");
        var entry="grenzland,"+replica+",ws://127.0.0.1:8987,https://127.0.0.1:8990";
        env.put("JADV_REPLICAS",entry);
        var pool=NodeSettings.read(new ServerSettings(env));
        assertEquals(fixed.routes(),pool.routes());
        assertEquals(Set.of("grenzland","grenzland/east"),pool.automatic());
        for (String invalid:new String[]{"0","65536","8787","8788","8790","not-a-port"}) {
            env.put("JADV_STATUS_PORT",invalid);
            assertThrows(IllegalArgumentException.class,()->new ServerSettings(env));
        }
        env.put("JADV_STATUS_PORT","8791");
        for (String invalid:new String[]{entry.replace(replica,home),entry.replace("grenzland","east"),
                entry.replace("8987","8787"),entry.replace("https:","http:"),entry+";"}) {
            env.put("JADV_REPLICAS",invalid);
            assertThrows(IllegalArgumentException.class,()->new ServerSettings(env));
        }
        env.put("JADV_REPLICAS",entry);
        env.put("JADV_ROLES","SIMULATION");
        assertThrows(IllegalArgumentException.class,()->new ServerSettings(env));
        env.put("JADV_ROLES","SIMULATION,LOGIN");
        env.put("JADV_RESIDENTS","grenzland/east@auto:unknown");
        assertThrows(IllegalArgumentException.class,()->new ServerSettings(env));
    }

    /** Only PostgreSQL accepts a nonempty explicit set of distinct cluster roles. */
    @Test
    void roles() {
        var env=new HashMap<>(Map.of("JADV_MODE","CLUSTER","JADV_DB_PROFILE","postgresql","JADV_DB_USER","test",
                "JADV_DB_PASSWORD","hidden","JADV_DB_URL","jdbc:postgresql://127.0.0.1:1/test"));
        assertThrows(IllegalArgumentException.class,()->new ServerSettings(env));
        for (String roles:new String[]{"LOGIN,","PLAYERS,PLAYERS","hidden","SIMULATION,UNKNOWN"}) {
            env.put("JADV_ROLES",roles);
            assertFalse(assertThrows(IllegalArgumentException.class,()->new ServerSettings(env)).getMessage().contains("hidden"));
        }
        env.put("JADV_ROLES","LOGIN,PLAYERS");
        var settings=new ServerSettings(env);
        assertEquals(Set.of(ServerSettings.Role.LOGIN,ServerSettings.Role.PLAYERS),settings.getRoles());
        assertTrue(new Database(settings.getValues(),false).configured());
    }

    /** An authored realm explicitly selects one standalone writer on either database profile. */
    @Test @org.junit.jupiter.api.Tag("JADV-199") @org.junit.jupiter.api.Tag("JADV-202")
    void authoredRealmRejectsRacingClusterAdmission() {
        var account=new HashMap<>(embedded());
        account.put("JADV_MODE","STANDALONE");
        account.put("JADV_ACCOUNT_LEVEL",WorldContentImport.REALM);
        assertTrue(new Database(account,false).configured());
        account.remove("JADV_MODE");
        assertThrows(IllegalArgumentException.class,()->new Database(account,false));

        var postgres=new HashMap<>(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","postgresql","JADV_DB_USER","test",
                "JADV_DB_PASSWORD","hidden","JADV_DB_URL","jdbc:postgresql://127.0.0.1:1/test",
                "JADV_ACCOUNT_LEVEL",WorldContentImport.REALM));
        assertTrue(new Database(postgres,false).configured());
        postgres.put("JADV_MODE","CLUSTER");
        postgres.put("JADV_ROLES","LOGIN,PLAYERS");
        var cluster=new ServerSettings(postgres);
        assertEquals(ServerSettings.Mode.CLUSTER,cluster.getMode());
        assertTrue(assertThrows(IllegalArgumentException.class,()->new Database(cluster,false))
                .getMessage().contains("JADV_ACCOUNT_LEVEL"));
        postgres.put("JADV_ACCOUNT_LEVEL","drachenwiese");
        assertTrue(new Database(postgres,false).configured());
    }

    /**
     * Protects missing history, existing accounts and future schema versions from implicit repair.
     * @throws SQLException on test fixture failure
     * @throws IOException on temporary file failure
     */
    @Test
    void readiness() throws SQLException,IOException {
        var db=new Database(embedded(),false);
        assertThrows(IllegalStateException.class,()->db.verify(false));
        try (var files=Files.list(root)) {
            assertEquals(0,files.count());
        }
        assertTrue(new Database(embedded()).initialize());
        db.verify(false);
        assertThrows(IllegalStateException.class,()->db.verify(true));
        var users=new Accounts(db);
        users.bootstrap(secret->assertTrue(users.authenticate("admin",secret).change()));
        db.verify(true);
        var other=new HashMap<>(embedded());
        other.put("JADV_ACCOUNT_LEVEL","grenzland");
        assertThrows(IllegalStateException.class,()->new Database(other,false).verify(true));
        db.transaction(connection->{
            try (var sql=connection.createStatement()) {
                assertEquals(1,sql.executeUpdate("UPDATE accounts.account SET active=FALSE"));
            }
            return null;
        });
        assertThrows(IllegalStateException.class,()->users.bootstrap(secret->fail("replacement")));
        assertThrows(IllegalStateException.class,()->db.verify(true));
        db.transaction(connection->{
            try (var sql=connection.createStatement()) {
                assertEquals(1,sql.executeUpdate("UPDATE accounts.account SET active=TRUE"));
                sql.executeUpdate("INSERT INTO accounts.schema_history SELECT MAX(version)+1 FROM accounts.schema_history");
            }
            return null;
        });
        assertThrows(IllegalStateException.class,()->db.verify(true));
        assertThrows(IllegalStateException.class,()->db.verify(false));
    }
}
