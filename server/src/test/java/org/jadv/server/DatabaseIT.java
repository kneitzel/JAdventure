package org.jadv.server;

import de.jadventure.world.simulation.facade.Party.Location;
import de.jadventure.world.simulation.facade.Zone;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.ActionProbe;
import org.jadv.server.account.DialogueProbe;
import org.jadv.server.account.Heroes;
import org.jadv.server.account.PackingProbe;
import org.jadv.server.account.StreamProbe;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.ParallelProbe;
import org.jadv.server.adapter.jdbc.PoolProbe;
import org.jadv.server.adapter.jdbc.WorldSetup;
import org.jadv.server.adapter.jdbc.schema.Migrations;
import org.jadv.server.adapter.socket.SlowProbe;
import org.jadv.server.content.Frontier;
import org.jadv.server.content.Textures;
import org.jadv.server.content.model.CatalogTest;
import org.jadv.server.inventory.MigrationProbe;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.travel.Positions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises both JDBC profiles via packaged server restarts and independent transactions. */
@Tag("JADV-51") @Tag("JADV-77") @Tag("JADV-76") @Tag("JADV-73") @Tag("JADV-72") @Tag("JADV-71") @Tag("JADV-70") @Tag("JADV-48") @Tag("JADV-40") @Tag("JADV-42") @Tag("JADV-41") @Tag("JADV-37") @Tag("JADV-38") @Tag("JADV-39")
final class DatabaseIT {
    /** Each test owns its file database, log and sentinel save. */
    @TempDir Path directory;

    /** Created by JUnit. */
    DatabaseIT() {}

    /**
     * Checks file-backed H2 across JVM boundaries.
     * @throws Exception on storage or process failure
     */
    @Test @Tag("JADV-43") @Tag("JADV-46") @Tag("JADV-47")
    void embedded() throws Exception {
        exercise(Map.of("JADV_DB_PROFILE", "h2", "JADV_DB_PATH", directory.resolve("test").toString()));
    }

    /** Add the appearance column to a populated store and preserve the original human appearance.
     * @throws Exception on a migration or storage error
     */
    @Test @Tag("JADV-166") void migrateForms() throws Exception {
        var database=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("forms").toString()));
        database.transaction(connection->WorldSetup.install(connection,41));
        var owner=new Accounts(database).create("oldhero","previous-schema-test-pass",false,false,false).id();
        UUID id=UUID.randomUUID();
        database.transaction(connection->{
            try (var sql=connection.prepareStatement("""
                    INSERT INTO game_world.hero (id,owner_id,name,name_key,race_id) VALUES (?,?,'Mira','mira','human')
                    """)) {
                sql.setObject(1,id);
                sql.setObject(2,owner);
                assertEquals(1,sql.executeUpdate());
            }
            return null;
        });
        assertTrue(database.initialize());
        var heroes=new Heroes(database);
        assertEquals(new org.jadv.protocol.model.Hero(id,"Mira","human"),heroes.require(owner,id));
        assertTrue(database.initialize());
        assertEquals(2,heroes.races().size());
    }

    /** @throws Exception on a lost rollback, durability setting or file release */
    @Test @Tag("JADV-41") @Tag("JADV-43")
    void embeddedLifetime() throws Exception {
        var settings=Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("lifetime").toString());
        var database=new Database(settings);
        database.initialize();
        database.retain();
        try {
            database.transaction(connection -> {
                try (var sql=connection.createStatement()) {
                    sql.execute("CREATE TABLE sample (n INT)");
                    sql.execute("INSERT INTO sample VALUES (1)");
                    try (var rows=sql.executeQuery("SELECT SETTING_VALUE FROM INFORMATION_SCHEMA.SETTINGS "
                            +"WHERE SETTING_NAME='WRITE_DELAY'")) {
                        assertTrue(rows.next());
                        assertEquals("0",rows.getString(1));
                    }
                }
                return null;
            });
            assertThrows(SQLException.class,() -> database.transaction(connection -> {
                try (var sql=connection.createStatement()) {
                    sql.execute("INSERT INTO sample VALUES (2)");
                    throw new SQLException("rollback");
                }
            }));
        } finally {
            database.release();
        }
        var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                DatabaseIT.class.getName(),settings.get("JADV_DB_PATH")).inheritIO().start();
        try {
            assertTrue(process.waitFor(15,TimeUnit.SECONDS));
            assertEquals(0,process.exitValue());
        } finally {
            if (process.isAlive()) assertTrue(process.destroyForcibly().waitFor(5,TimeUnit.SECONDS));
        }
    }

    /** @param args isolated database path to reopen from a different JVM
     * @throws Exception if the retained connection or data did not survive the expected boundary */
    public static void main(String[] args) throws Exception {
        var reopened=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",args[0]));
        reopened.transaction(connection -> {
            try (var sql=connection.createStatement(); var rows=sql.executeQuery("SELECT SUM(n) FROM sample")) {
                assertTrue(rows.next());
                assertEquals(1,rows.getInt(1));
            }
            return null;
        });
    }

    /**
     * Uses only the disposable loopback database provisioned by scripts/check-database.
     * @throws Exception on storage or process failure
     */
    @Test @Tag("JADV-43") @Tag("JADV-46") @Tag("JADV-47")
    @EnabledIfEnvironmentVariable(named = "JADV_TEST_PG_PORT", matches = "[0-9]+")
    void postgres() throws Exception {
        var settings=postgresSettings(Integer.parseInt(System.getenv("JADV_TEST_PG_PORT")),
                System.getenv("JADV_TEST_PG_PASSWORD"));
        var check=new java.util.HashMap<>(settings);
        check.put("JADV_TEST_PG_CLUSTER",System.getenv("JADV_TEST_PG_CLUSTER"));
        assertThrows(IllegalArgumentException.class,()->LoadSeed.disposable(settings,true));
        var wrong=new java.util.HashMap<>(check);
        wrong.put("JADV_TEST_PG_CLUSTER","0");
        assertThrows(IllegalArgumentException.class,()->LoadSeed.disposable(wrong,true));
        LoadSeed.disposable(check,true);
        try (var connection=java.sql.DriverManager.getConnection(settings.get("JADV_DB_URL"),
                settings.get("JADV_DB_USER"),settings.get("JADV_DB_PASSWORD"));
             var sql=connection.createStatement()) {
            sql.execute("CREATE FUNCTION public.probe() RETURNS integer LANGUAGE SQL AS 'SELECT 1'");
            assertThrows(IllegalArgumentException.class,()->LoadSeed.disposable(check,true));
            sql.execute("DROP FUNCTION public.probe()");
            LoadSeed.disposable(check,true);
            sql.execute("CREATE TYPE public.probe AS ENUM ('probe')");
            assertThrows(IllegalArgumentException.class,()->LoadSeed.disposable(check,true));
            sql.execute("DROP TYPE public.probe");
            sql.execute("SELECT lo_create(123456)");
            assertThrows(IllegalArgumentException.class,()->LoadSeed.disposable(check,true));
            sql.execute("SELECT lo_unlink(123456)");
        }
        LoadSeed.disposable(check,true);
        exercise(settings);
        assertThrows(IllegalArgumentException.class,()->LoadSeed.disposable(check,true));
    }

    /**
     * Builds settings for a disposable database.
     * @param port local PostgreSQL port
     * @param password ephemeral test secret
     * @return test environment
     */
    private static Map<String,String> postgresSettings(int port, String password) {
        return Map.of("JADV_DB_PROFILE", "postgresql", "JADV_DB_USER", "jadv",
                "JADV_DB_URL", "jdbc:postgresql://127.0.0.1:" + port + "/jadv_test",
                "JADV_DB_PASSWORD", password);
    }

    /**
     * A failed connection must never select a new store or open the legacy game.
     * @throws Exception on process failure
     */
    @Test
    void unavailable() throws Exception {
        try (var socket=new ServerSocket(0,8,java.net.InetAddress.getByName("127.0.0.1"))) {
            var reject=Thread.startVirtualThread(()->{
                while (!socket.isClosed()) {
                    try (var peer=socket.accept()) { peer.setSoLinger(true,0); }
                    catch (java.io.IOException closed) { return; }
                }
            });
            runServer(postgresSettings(socket.getLocalPort(), "unused-secret"),"Datenbankstart fehlgeschlagen",null);
            socket.close();
            reject.join(2000);
            assertFalse(reject.isAlive());
        }
        assertThrows(IllegalArgumentException.class, () -> new Database(Map.of("JADV_DB_URL", "incomplete")));
        assertThrows(IllegalArgumentException.class, () -> new Database(Map.of("JADV_DB_PROFILE", "other")));
        var pg=new java.util.HashMap<>(postgresSettings(5432,"test"));
        String url=pg.get("JADV_DB_URL")+"?sslmode=verify-full";
        pg.put("JADV_DB_URL",url);
        assertDoesNotThrow(()->new Database(pg));
        for (String invalid:new String[]{":99999/db",":invalid/db",":0/db","/db?sslpassword=private","/db?readOnlyMode=ignore"}) {
            pg.put("JADV_DB_URL","jdbc:postgresql://127.0.0.1"+invalid);
            assertThrows(IllegalArgumentException.class,()->new Database(pg));
        }
        for (String name:java.util.List.of("user","password","connectTimeout","%75ser","sslpassword","service")) {
            pg.put("JADV_DB_URL",url+"&"+name+"=other");
            assertThrows(IllegalArgumentException.class,()->new Database(pg));
        }
    }

    /**
     * Verifies one committed row, rollback of two new rows and refusal of a newer schema.
     * @param settings isolated profile
     * @throws Exception on process or SQL failure
     */
    private void exercise(Map<String,String> settings) throws Exception {
        var database = new Database(settings);
        assertTrue(database.initialize());
        PoolProbe.exercise(settings);
        CatalogTest.restart(settings);
        MigrationProbe.exercise(database);
        accounts(database);
        heroes(database);
        locations(database);
        ActionProbe.exercise(database);
        DialogueProbe.exercise(database);
        PackingProbe.exercise(database);
        var accounts = new Accounts(database);
        for (String name : java.util.List.of("claimA","claimB")) {
            var owner=accounts.create(name,"test-claim-secret",false,false,name.equals("claimA"));
            var hero=accounts.getHeroes().create(owner.id(),name+"Hero","human");
            accounts.getPositions().save(Map.of(hero.id(),new Location("drachenwiese",new Point(14.5,15))));
        }
        StreamProbe.prepare(accounts);
        var repo = accounts.getPossessions();
        var original=repo.load();
        var missing=java.util.UUID.randomUUID();
        var proposed=original.take(original.pieces().values().iterator().next(),missing.toString(),1L);
        assertThrows(IllegalStateException.class, () -> repo.commit(proposed,missing,"forced-rollback"));
        assertEquals(original,repo.load());
        var saved=runServer(settings,null,null);
        var committed=repo.load();
        long due=committed.vacant().get("meadow-sword");
        assertTrue(due>0);
        assertEquals(committed,committed.replenish(due-1));
        var filled=committed.replenish(due);
        assertEquals(committed.pieces().size()+1,filled.pieces().size());
        assertEquals(filled,filled.replenish(due));
        assertFalse(new Accounts(database).authenticate("admin","changed-admin-test").change());
        String insert = "INSERT INTO accounts.account (id, login, password_hash) VALUES (?,?,?)";
        database.transaction(connection -> {
            try (var statement = connection.prepareStatement(insert)) {
                statement.setObject(1, java.util.UUID.randomUUID());
                statement.setString(2, "original");
                statement.setString(3, "test-only");
                assertEquals(1, statement.executeUpdate());
            }
            return null;
        });
        var error = assertThrows(SQLException.class, () -> database.transaction(connection -> {
            try (var statement = connection.prepareStatement(insert)) {
                for (String login : new String[]{"first", "second", "original"}) {
                    statement.setObject(1, java.util.UUID.randomUUID());
                    statement.setString(2, login);
                    statement.setString(3, "test-only");
                    statement.executeUpdate();
                }
            }
            return null;
        }));
        assertEquals("23505", error.getSQLState());
        runServer(settings,null,saved);
        assertEquals(committed,repo.load());
        interventions(database);
        deletion(database);
        database.transaction(connection -> {
            try (var sql = connection.createStatement()) {
                try (var rows = sql.executeQuery("SELECT version FROM accounts.schema_history ORDER BY version")) {
                    for (int version=1;version<=Migrations.current();version++) {
                        assertTrue(rows.next());
                        assertEquals(version,rows.getInt(1));
                    }
                    assertFalse(rows.next());
                }
                var columns=new java.util.TreeMap<Integer,String>();
                var metadata=connection.getMetaData();
                boolean upper=metadata.storesUpperCaseIdentifiers();
                try (var rows=metadata.getIndexInfo(null,upper?"ACCOUNTS":"accounts",
                        upper?"CHAT_RECORD":"chat_record",false,false)) {
                    while (rows.next()) if ("chat_record_sent_id".equalsIgnoreCase(rows.getString("INDEX_NAME")))
                        columns.put(rows.getInt("ORDINAL_POSITION"),rows.getString("COLUMN_NAME").toLowerCase(java.util.Locale.ROOT));
                    assertEquals(Map.of(1,"sent",2,"id"),columns);
                }
                try (var rows = sql.executeQuery("SELECT login, admin, wizard FROM accounts.account WHERE login IN ('original','first','second')")) {
                    assertTrue(rows.next());
                    assertEquals("original", rows.getString(1));
                    assertFalse(rows.getBoolean(2));
                    assertFalse(rows.getBoolean(3));
                    assertFalse(rows.next());
                }
                sql.execute("CREATE TABLE game_world.probe (id INTEGER)");
                sql.executeUpdate("INSERT INTO accounts.schema_history VALUES (999)");
            }
            return null;
        });
        runServer(settings,"JA001",null);
    }

    /**
     * @param db both players have left after the contest and restart
     */
    private static void deletion(Database db) {
        var accounts=new Accounts(db);
        var repo=accounts.getPossessions();
        var before=repo.load();
        // Only the contest winner equips the greatsword. Other characters wear their starter kits.
        var equipped=before.pieces().values().stream().filter(piece->piece.equipped() && piece.typeId().equals("greatsword"))
                .findFirst().orElseThrow();
        var id=java.util.UUID.fromString(equipped.owner());
        var a=accounts.authenticate("claimA","test-claim-secret").id();
        var b=accounts.authenticate("claimB","test-claim-secret").id();
        boolean playerA=accounts.getHeroes().list(a).getFirst().id().equals(id);
        var owner=playerA?a:b;
        var other=playerA?b:a;
        var hero=accounts.getHeroes().require(owner,id);
        var unaffected=accounts.getHeroes().list(other);
        var oldPosition=accounts.getPositions().load(id);
        assertNotNull(oldPosition);
        assertFalse(accounts.getPositions().memory(id,oldPosition.level()).isEmpty());
        assertTrue(accounts.getPositions().memory(id,"elsewhere").isEmpty());
        var groundOnly=new java.util.LinkedHashMap<>(before.pieces());
        groundOnly.values().removeIf(piece -> id.toString().equals(piece.owner()));
        var expected=new de.jadventure.world.inventory.ItemStock(before.spawns(),groundOnly,before.vacant());
        assertThrows(IllegalArgumentException.class, () -> repo.delete(other,id,expected));
        assertEquals(before,repo.load());
        assertEquals(oldPosition,accounts.getPositions().load(id));
        var s=new Sessions(accounts);
        var token=s.login(playerA?"claimA":"claimB","test-claim-secret",false).token();
        var confirmation=Roster.command(hero.name(),"",id);
        s.roster(token,"prepareDelete",confirmation);
        s.roster(token,"roster",Roster.EMPTY);
        assertThrows(IllegalArgumentException.class, () -> s.roster(token,"delete",confirmation));
        s.roster(token,"prepareDelete",confirmation);
        assertThrows(IllegalArgumentException.class, () -> s.roster(token,"delete",Roster.command("wrong","",id)));
        assertEquals(before,repo.load());
        assertEquals(hero,accounts.getHeroes().require(owner,id));
        s.roster(token,"prepareDelete",confirmation);
        assertTrue(s.roster(token,"delete",confirmation).heroes().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> s.roster(token,"enter",confirmation));
        assertEquals(unaffected,accounts.getHeroes().list(other));
        assertEquals(expected,repo.load());
        assertNull(accounts.getPositions().load(id));
        assertTrue(accounts.getPositions().memory(id,oldPosition.level()).isEmpty());
        assertFalse(accounts.getHeroes().overview().containsKey(owner));
        var replacement=accounts.getHeroes().create(other,hero.name().toUpperCase(java.util.Locale.ROOT),"human");
        assertNotEquals(id,replacement.id());
        assertTrue(db.initialize());
        assertEquals(expected,new Possessions(db).load());
        assertTrue(new Heroes(db).list(other).contains(replacement));
        assertFalse(new Heroes(db).overview().containsKey(owner));
    }

    /**
     * @param db populated store with a character in the creator account
     */
    private static void locations(Database db) {
        var accounts = new Accounts(db);
        var sessions = new Sessions(accounts);
        var token = sessions.login("creator","test-creator-pass",false).token();
        var id = sessions.roster(token,"roster",Roster.EMPTY).heroes().getFirst().id();
        var command = Roster.command("","",id).choose("paladin");
        var good = new Location("drachenwiese",new Point(18,15));
        var blocked = new Location("drachenwiese",new Point(0,0));
        var missing = new Location("missing",new Point(18,15));
        for (var test : java.util.List.of(good,blocked,missing)) {
            accounts.getPositions().save(Map.of(id,test));
            sessions.roster(token,"enter",command);
            sessions.roster(token,"leave",Roster.EMPTY);
            var expected = test==good ? good.point() : test==blocked ? new Point(.5,.5) : new Point(17.5,15);
            assertEquals(new Location("drachenwiese",expected),new Positions(db).load(id));
        }
        sessions.logout(token);
    }

    /**
     * Exercises upgrade from a populated version two store and both creation races.
     * @param db disposable store
     * @throws Exception on test or database failure
     */
    private static void heroes(Database db) throws Exception {
        var accounts = new Accounts(db);
        var owner = accounts.create("creator","test-creator-pass",false,false,false).id();
        accounts.create("visitor","test-visitor-pass",false,false,false);
        var other = accounts.create("rival","test-rival-pass",false,false,false).id();
        db.transaction(connection -> {
            try (var sql = connection.createStatement()) {
                // Recreate the version-two fixture before reinstalling every world migration.
                sql.execute("DROP TABLE game_world.quest_abandon");
                sql.execute("DROP TABLE game_world.quest_piece");
                sql.execute("DROP TABLE game_world.quest_find");
                sql.execute("DROP TABLE game_world.cook_answer");
                sql.execute("DROP TABLE game_world.authored_loot_preference");
                sql.execute("DROP TABLE game_world.victory_claim");
                sql.execute("DROP TABLE game_world.journey_flight_head");
                sql.execute("DROP TABLE game_world.journey_aftermath");
                sql.execute("DROP TABLE game_world.own_entry_head");
                sql.execute("DROP TABLE game_world.own_entry");
                sql.execute("DROP TABLE game_world.hero_start");
                sql.execute("DROP TABLE game_world.authored_palette_memory");
                sql.execute("DROP TABLE game_world.known_doors");
                sql.execute("DROP TABLE game_world.milestone_claim");
                sql.execute("DROP TABLE game_world.milestone_play");
                sql.execute("DROP TABLE game_world.milestone_award");
                sql.execute("DROP TABLE game_world.milestone_progress");
                sql.execute("DROP TABLE game_world.milestone_alias");
                sql.execute("DROP TABLE game_world.private_return");
                sql.execute("DROP TABLE game_world.private_binding");
                sql.execute("DROP TABLE game_world.private_run");
                sql.execute("DROP TABLE game_world.door_opening");
                sql.execute("DROP TABLE game_world.map_stock");
                sql.execute("DROP TABLE game_world.map_release");
                sql.execute("DROP TABLE game_world.surface");
                sql.execute("DROP TABLE game_world.texture");
                sql.execute("DROP TABLE game_world.revision");
                sql.execute("DROP TABLE game_world.intervention");
                sql.execute("DROP TABLE game_world.patrol");
                sql.execute("DROP TABLE game_world.knowledge");
                sql.execute("DROP TABLE game_world.realm");
                sql.execute("DROP TABLE game_world.item_receipt");
                sql.execute("DROP TABLE game_world.item_action");
                sql.execute("DROP TABLE accounts.operation_log");
                sql.execute("DROP TABLE game_world.correction");
                sql.execute("DROP TABLE game_world.release_history");
                sql.execute("DROP TABLE game_world.reparation");
                sql.execute("DROP TABLE game_world.incident");
                sql.execute("DROP TABLE game_world.answer");
                sql.execute("DROP TABLE game_world.quest_event");
                sql.execute("DROP TABLE game_world.quest");
                sql.execute("DROP TABLE game_world.story");
                sql.execute("DROP TABLE game_world.reputation");
                sql.execute("DROP TABLE game_world.allegiance");
                sql.execute("DROP TABLE game_world.occupation");
                sql.execute("DROP TABLE game_world.buyback");
                sql.execute("DROP TABLE game_world.merchant_stock");
                sql.execute("DROP TABLE game_world.career");
                sql.execute("DROP TABLE game_world.claim");
                sql.execute("DROP TABLE game_world.reward");
                sql.execute("DROP TABLE game_world.loot_filter");
                sql.execute("DROP TABLE game_world.victory");
                sql.execute("DROP TABLE game_world.advancement");
                sql.execute("DROP TABLE game_world.progress");
                sql.execute("DROP TABLE game_world.skill_use");
                sql.execute("DROP TABLE game_world.skill_state");
                sql.execute("DROP TABLE game_world.journey");
                sql.execute("DROP TABLE game_world.wallet");
                sql.execute("DROP TABLE accounts.chat_access");
                sql.execute("DROP TABLE accounts.chat_record");
                sql.execute("DROP TABLE game_world.item_guard");
                sql.execute("DROP TABLE game_world.item_craft");
                sql.execute("DROP TABLE game_world.gear_set");
                sql.execute("DROP TABLE game_world.item_place");
                sql.execute("DROP TABLE game_world.item_lot");
                sql.execute("DROP TABLE game_world.item_location");
                sql.execute("DROP TABLE game_world.stock_version");
                sql.execute("DROP TABLE game_world.item_state");
                sql.execute("DELETE FROM game_world.binding");
                sql.execute("DROP TABLE game_world.stock");
                sql.execute("DROP TABLE game_world.location");
                sql.execute("DROP TABLE game_world.smith_contact");
                sql.execute("DROP TABLE game_world.checkpoint_head");
                sql.execute("DROP TABLE game_world.cart_received");
                sql.execute("DROP TABLE game_world.cart_delivery");
                sql.execute("DROP TABLE game_world.cart_terms");
                sql.execute("DROP TABLE game_world.cart_allocation");
                sql.execute("DROP TABLE accounts.silence");
                sql.execute("DROP TABLE game_world.hero");
                sql.execute("DROP TABLE game_world.race");
                sql.execute("DELETE FROM accounts.schema_history WHERE version>=3");
            }
            return null;
        });
        assertTrue(db.initialize());
        assertEquals(owner,accounts.authenticate("creator","test-creator-pass").id());
        var heroes = new Heroes(db);
        var races = heroes.races();
        assertEquals(2,races.size());
        var human = races.getFirst();
        assertTrue(human.playable());
        assertFalse(human.description().isBlank());
        assertEquals("Mensch",human.label());
        assertEquals("human",human.model());
        assertEquals(180,human.heightCm());
        assertEquals(43,human.radiusCm());
        assertEquals(100,human.vision());
        assertEquals(100,human.visibility());
        var orc=races.getLast();
        assertEquals("orc",orc.id());
        assertEquals("orc",orc.model());
        assertTrue(orc.playable());
        assertEquals(human.heightCm(),orc.heightCm());
        assertEquals(human.radiusCm(),orc.radiusCm());
        assertEquals(human.vision(),orc.vision());
        assertEquals(human.visibility(),orc.visibility());
        assertThrows(IllegalArgumentException.class, () -> heroes.create(owner,"Ida","dragon"));
        assertTrue(heroes.list(owner).isEmpty());
        race(() -> heroes.create(owner,"Luna","human"),() -> heroes.create(other,"luNA","human"),1);
        assertEquals(1,heroes.list(owner).size()+heroes.list(other).size());
        var hero = heroes.create(owner,"Groß","human");
        assertThrows(IllegalArgumentException.class, () -> heroes.create(other,"GROSS","human"));
        assertThrows(IllegalArgumentException.class, () -> heroes.require(other,hero.id()));
        while (heroes.list(owner).size()<4) heroes.create(owner,"Mira"+heroes.list(owner).size(),"human");
        race(() -> heroes.create(owner,"Adam","human"), () -> heroes.create(owner,"Eva","human"),1);
        assertEquals(5,heroes.list(owner).size());
        assertThrows(IllegalArgumentException.class, () -> heroes.create(owner,"Ida","human"));
        assertTrue(db.initialize());
        assertEquals(hero,new Heroes(db).require(owner,hero.id()));
    }

    /**
     * Verifies bootstrap and concurrent administration in the selected store.
     * @param db disposable migrated database
     * @throws Exception on test or database failure
     */
    private static void accounts(Database db) throws Exception {
        Accounts accounts = new Accounts(db);
        var console = new java.util.concurrent.ConcurrentLinkedQueue<String>();
        assertThrows(IllegalStateException.class, () -> accounts.bootstrap(null));
        race(() -> accounts.bootstrap(console::add), () -> new Accounts(db).bootstrap(console::add), 2);
        assertEquals(1,console.size());
        String secret = console.remove();
        var admin = accounts.authenticate("admin",secret);
        assertTrue(admin.admin() && admin.active() && admin.change() && !admin.wizard());
        assertEquals(1,accounts.list().size());
        db.transaction(connection -> {
            try (var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT password_hash FROM accounts.account")) {
                assertTrue(rows.next());
                assertFalse(rows.getString(1).contains(secret));
            }
            return null;
        });
        accounts.password(admin.id(),secret,"changed-admin-test");
        assertThrows(IllegalArgumentException.class, () -> accounts.authenticate("admin",secret));
        accounts.bootstrap(null);
        Runnable register = () -> accounts.create("another","another-user-test",false,true,true);
        race(register,register,1);
        var other = accounts.authenticate("another","another-user-test");
        race(() -> accounts.flags(admin.id(),false,true,false),
                () -> accounts.flags(other.id(),true,false,true),1);
        assertEquals(1,accounts.list().stream().filter(u -> u.active() && u.admin()).count());
        accounts.flags(admin.id(),true,true,false);
        accounts.flags(other.id(),false,false,true);
        assertThrows(IllegalArgumentException.class, () -> accounts.authenticate("another","another-user-test"));
        assertTrue(accounts.get(other.id()).wizard());
        assertThrows(IllegalArgumentException.class, () -> accounts.flags(admin.id(),true,false,false));
    }

    /**
     * Starts two callers at the same barrier, counting only expected domain refusals.
     * @param first first operation
     * @param second competing operation
     * @param expected successful operations
     * @throws Exception on unexpected failure
     */
    private static void race(Runnable first, Runnable second, int expected) throws Exception {
        var gate = new java.util.concurrent.CyclicBarrier(2);
        var threads=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        var results=new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
        try {
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            for (var job:java.util.List.of(first,second)) results.add(threads.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                try {
                    job.run();
                    return 1;
                } catch (IllegalArgumentException rejected) {
                    return 0;
                }
            }));
            int won=0;
            for (var task:results) won+=task.get(until-System.nanoTime(),TimeUnit.NANOSECONDS);
            assertEquals(expected,won);
        } finally {
            results.forEach(task->task.cancel(true));
            threads.shutdownNow();
            assertTrue(threads.awaitTermination(5,TimeUnit.SECONDS));
        }
    }

    /**
     * @param restart verify the previously committed contest
     * @param address packaged server running on the isolated database
     * @throws Exception on protocol or ownership failure
     */
    private static void inventory(java.net.URI address,boolean restart) throws Exception {
        try (var a=new AccountConnection(address); var b=new AccountConnection(address)) {
            for (var client : java.util.List.of(a,b)) {
                client.send("hello");
                client.send("login",client==a?"claimA":"claimB","test-claim-secret","","");
                var id=client.send("roster").roster().heroes().getFirst().id();
                client.send("enter",Roster.command("","",id).choose("paladin"));
            }
            assertEquals("error",b.wizard(data("action","enable")).operation());
            assertEquals("wizard",a.wizard(data("action","enable")).operation());
            var inspect=data("action","inspect","offset",0);
            assertEquals("error",b.wizard(inspect).operation());
            var frame=a.send("frame").play().frame();
            assertEquals(!restart,frame.ground().keySet().stream().anyMatch(k -> frame.types().get(k).equals("sword")));
            if (!restart) {
                DialogueProbe.clients(a,b);
                var sword=frame.ground().keySet().stream().filter(k -> frame.types().get(k).equals("sword")).findFirst().orElseThrow();
                var take=new Command("take","contest",sword,0,0);
                try (var threads=new ProbeTasks(a,b)) {
                    var gate=new java.util.concurrent.CyclicBarrier(2);
                    var tasks=java.util.List.of(a,b).stream().map(client -> threads.submit(() -> {
                        gate.await(3,TimeUnit.SECONDS);
                        return client.play(take).play().frame().inventory().contains(sword);
                    })).toList();
                    assertNotEquals(threads.read(tasks.getFirst()),threads.read(tasks.getLast()));
                }
                var owner=a.send("frame").play().frame().inventory().contains(sword) ? a : b;
                var observer=owner==a ? b : a;
                // Discard one wire projection without advancing the client's acknowledgement.
                owner.poll(0);
                var synced = owner.send("frame").play();
                assertEquals(0, synced.base());
                assertEquals(1L, synced.inventoryRevision());
                assertTrue(synced.frame().inventory().contains(sword));
                var recovered = owner.receipt("contest").play();
                assertEquals(0, recovered.base());
                assertEquals(sword, recovered.result().item());
                assertEquals(1L, recovered.result().revision());
                assertEquals(Map.of(sword, false), recovered.result().owned());
                var denied = observer.receipt("contest").play();
                assertNull(denied.result());
                assertFalse(denied.frame().types().containsKey(sword));
                assertTrue(denied.frame().inventory().isEmpty());
                assertFalse(observer.send("frame").play().frame().types().containsKey(sword));
                assertTrue(observer.play(new Command("equip","fake",sword,0,0)).play().frame().inventory().isEmpty());
                owner.play(new Command("equip","wear",sword,0,0));
                var visible=observer.send("frame").play().frame();
                assertFalse(visible.types().containsKey(sword));
                assertTrue(visible.actors().stream().flatMap(x -> x.equipped().stream())
                        .anyMatch(key -> "sword".equals(visible.types().get(key))));
                var evidence = owner.receipt("contest").play();
                assertEquals(recovered.result(), evidence.result());
                assertEquals(2L, evidence.inventoryRevision());
                assertFalse(evidence.frame().inventory().contains(sword));
                owner.play(new Command("unequip","off",sword,0,0));
                assertTrue(owner.play(new Command("equip","wear",sword,0,0)).play().frame().inventory().contains(sword));
                owner.play(new Command("equip","again",sword,0,0));
                owner.play(new Command("run","speed","",0,0));
                owner.play(new Command("move","inspect","",19.5,14.5));
                for (int i=0;i<80 && owner.send("frame").play().frame().actors().stream().anyMatch(x->x.target()!=null);i++)
                    Thread.sleep(50);
                var close=owner.send("frame").play().frame();
                String big=close.ground().keySet().stream().filter(k -> close.types().get(k).equals("greatsword")).findFirst().orElseThrow();
                owner.play(new Command("take","two",big,0,0));
                for (int i=0;i<180 && !owner.send("frame").play().frame().inventory().contains(big);i++) Thread.sleep(50);
                var changed=owner.play(new Command("equip","hands",big,0,0)).play().frame();
                assertEquals(java.util.Set.of(sword),changed.inventory());
                assertTrue(changed.actors().stream().anyMatch(x -> x.equipped().equals(java.util.Set.of(big))));
                assertFalse(observer.send("frame").play().frame().types().containsKey(sword));
            } else {
                var other=b.send("frame").play().frame();
                assertEquals(1,frame.inventory().size()+other.inventory().size());
                var loaded=frame.inventory().isEmpty()?other:frame;
                assertTrue(loaded.actors().stream().flatMap(x -> x.equipped().stream())
                        .anyMatch(key -> "greatsword".equals(loaded.types().get(key))));
                assertTrue(loaded.ground().keySet().stream().noneMatch(k -> loaded.types().get(k).endsWith("sword")));
            }
            var overview=rows(a.wizard(inspect).special(),"rows");
            assertTrue(overview.stream().anyMatch(row->text(row,"key").equals("meadow-sword")
                    && text(row,"kind").equals("vacant") && number(row,"seconds")>0));
            assertEquals(3,overview.stream().filter(row->text(row,"kind").equals("item")).count());
            a.wizard(data("action","disable"));
            assertEquals("error",a.wizard(inspect).operation());
            a.send("logout");
            b.send("logout");
        }
    }

    /**
     * @param asta original administrator character
     * @param anni original visitor character
     */
    private record Characters(java.util.UUID asta,java.util.UUID anni) {}

    /**
     * Proves sequence, takeover and single-use resume on packaged endpoints.
     * @param address private test server
     * @param saved expected characters after restart or null on the initial launch
     * @return identities for the next launch
     * @throws Exception on protocol failure
     */
    private static Characters protocol(java.net.URI address,Characters saved) throws Exception {
        java.util.UUID visitor;
        String token;
        java.util.UUID selected;
        var second=new AccountConnection(address);
        try (second; var first = new AccountConnection(address)) {
            assertEquals("error",first.send("state").operation());
            assertEquals("ready",first.send("hello").operation());
            assertEquals("ready",second.send("hello").operation());
            var login = first.send("login","admin","changed-admin-test","","");
            assertEquals("account",login.operation());
            assertEquals("",login.password());
            var mine = first.send("roster").roster();
            if (saved==null) {
                assertTrue(mine.heroes().isEmpty());
                mine=first.send("create",Roster.command("Asta","human",null).choose("paladin")).roster();
            }
            assertEquals(1,mine.heroes().size());
            assertEquals("human",mine.races().getFirst().id());
            selected = mine.heroes().getFirst().id();
            assertEquals("Asta",mine.heroes().getFirst().name());
            if (saved!=null) assertEquals(saved.asta(),selected);
            assertEquals(selected,first.send("select",Roster.command("","",selected).choose("paladin")).roster().selected());
            assertEquals("error",first.send("select",Roster.command("","",java.util.UUID.randomUUID()).choose("paladin")).operation());
            assertEquals("error",first.send("rename",Roster.command("Fremd","",selected)).operation());
            var confirmation=Roster.command("Asta","",selected);
            assertEquals("error",first.send("delete",confirmation).operation());
            first.send("prepareDelete",confirmation);
            first.send("select",confirmation);
            assertEquals("error",first.send("delete",confirmation).operation());
            var temp=first.send("create",Roster.command("Probe","human",null).choose("paladin")).roster().heroes().stream()
                    .filter(h -> h.name().equals("Probe")).findFirst().orElseThrow();
            var remove=Roster.command(temp.name(),"",temp.id());
            first.send("prepareDelete",remove);
            assertEquals(1,first.send("delete",remove).roster().heroes().size());
            assertEquals("error",first.send("delete",remove).operation());
            assertEquals("error",first.send("frame").operation());
            first.send("enter",Roster.command("","",selected).choose("paladin"));
            // JADV-51. Skip one wire reply while the automatic receiver retains the old base.
            var baseline=first.send("frame").play();
            assertEquals(0,baseline.base());
            assertEquals(saved==null?17.5:18,baseline.frame().actors().getFirst().x());
            var skipped=first.poll(baseline.sequence()).play();
            assertEquals(baseline.sequence(),skipped.base());
            assertFalse(skipped.items());
            assertFalse(skipped.bag());
            assertTrue(skipped.frame().types().isEmpty());
            assertTrue(skipped.frame().inventory().isEmpty());
            var fresh=first.send("frame").play();
            assertEquals(0,fresh.base());
            assertEquals(skipped.sequence()+1,fresh.sequence());
            assertEquals(baseline.frame().inventory(),fresh.frame().inventory());
            assertEquals(baseline.frame().types(),fresh.frame().types());
            var start = fresh.frame().actors().getFirst();
            assertEquals(15,start.y());
            assertEquals(saved==null?17.5:18,start.x());
            try (var stranger = new AccountConnection(address)) {
                assertEquals("ready",stranger.send("hello").operation());
                assertEquals("error",stranger.send("roster").operation());
                assertEquals("account",stranger.send("login","visitor","test-visitor-pass","","").operation());
                assertEquals("error",stranger.send("select",Roster.command("","",selected).choose("paladin")).operation());
                assertEquals("error",stranger.send("prepareDelete",confirmation).operation());
                var foreign = stranger.send("roster");
                assertTrue(foreign.login().isEmpty());
                assertNull(foreign.roster().selected());
                assertFalse(foreign.roster().heroes().contains(mine.heroes().getFirst()));
                var other = foreign.roster();
                if (saved==null) {
                    assertTrue(other.heroes().isEmpty());
                    other=stranger.send("create",Roster.command("Anni","orc",null).choose("paladin")
                            .withForm(org.jadv.protocol.model.BodyForm.ORC_FEMALE)).roster();
                }
                assertEquals(1,other.heroes().size());
                visitor=other.heroes().getFirst().id();
                assertEquals("Anni",other.heroes().getFirst().name());
                assertSame(org.jadv.protocol.model.BodyForm.ORC_FEMALE,other.heroes().getFirst().form());
                if (saved!=null) assertEquals(saved.anni(),visitor);
                stranger.send("enter",Roster.command("","",visitor).choose("paladin"));
                var initial=stranger.send("frame").play();
                assertEquals(0,initial.base());
                assertEquals(1,initial.sequence());
                var two=initial.frame();
                var joined=first.send("frame").play();
                assertEquals(fresh.sequence(),joined.base());
                assertEquals(5,joined.frame().actors().size());
                assertTrue(joined.frame().actors().stream().anyMatch(a->a.name().equals(org.jadv.protocol.message.Game.FARMER)));
                assertEquals(5,two.actors().size());
                assertEquals(org.jadv.protocol.message.Game.ACCOUNT_DRAGON,two.actors().getLast().name());
                assertEquals(17.5,two.actors().get(1).x());
                assertEquals(15,two.actors().get(1).y());
                first.play(new Command("move","first","",18,15));
                stranger.play(new Command("move","other","",16,15));
                for (int i=0;i<60;i++) {
                    two = stranger.send("frame").play().frame();
                    if (two.actors().stream().allMatch(a -> a.target()==null)) break;
                    Thread.sleep(50);
                }
                assertEquals(18,two.actors().getFirst().x());
                assertEquals(16,two.actors().get(1).x());
                stranger.play(new Command("move","return","",17.5,15));
                for (int i=0;i<60 && stranger.send("frame").play().frame().actors().get(1).target()!=null;i++) Thread.sleep(50);
                stranger.send("logout");
                var left=first.send("frame").play();
                assertEquals(4,left.frame().actors().size());
                var guest=joined.frame().actors().stream().filter(a->a.name().equals("Anni")).findFirst().orElseThrow();
                assertEquals(java.util.List.of(guest.key()),left.removed());
                assertSame(org.jadv.protocol.model.BodyForm.ORC_FEMALE,guest.form());
                assertNotEquals("Anni",guest.key());
            }
            assertEquals("offer",second.send("login","admin","changed-admin-test","","").operation());
            assertEquals("account",first.send("state").operation());
            first.play(new Command("move","ongoing","",20,15));
            assertTrue(first.mapReset()>0);
            var transfer = second.send("take");
            token = transfer.token();
            assertEquals(selected,transfer.roster().selected());
            var takeover=second.send("frame").play();
            assertEquals(0,takeover.base());
            var stopped=takeover.frame().actors().getFirst();
            assertNull(stopped.target());
            assertEquals("expired",first.play(new Command("move","late","",15,15)).operation());
            assertEquals(0,first.mapReset());
            second.play(new Command("move","back","",18,15));
            for (int i=0;i<60 && second.send("frame").play().frame().actors().getFirst().target()!=null;i++) Thread.sleep(50);
            assertFalse(token.isBlank());
            assertEquals(selected,second.send("roster").roster().selected());
            assertEquals("expired",first.receipt("contest").operation());
            assertEquals("expired",first.send("create",Roster.command("Veraltet","human",null).choose("paladin")).operation());
            assertEquals("expired",first.send("state").operation());
            assertTrue(second.mapReset()>0);
        }
        assertEquals(0,second.mapReset());
        try (var next = new AccountConnection(address)) {
            assertEquals("ready",next.send("hello").operation());
            AccountPacket resumed = null;
            for (int attempt=0;attempt<25;attempt++) {
                resumed = next.send("resume","","","",token);
                if (resumed.operation().equals("account")) break;
                Thread.sleep(40);
            }
            assertEquals("account",resumed.operation());
            assertNotEquals(token,resumed.token());
            assertEquals(selected,resumed.roster().selected());
            var recovered=next.send("frame").play();
            assertEquals(0,recovered.base());
            assertEquals(18,recovered.frame().actors().getFirst().x());
            assertEquals(selected,next.send("roster").roster().selected());
            try (var replay=new AccountConnection(address)) {
                assertEquals("ready",replay.send("hello").operation());
                assertEquals("expired",replay.send("resume","","","",token).operation());
            }
            assertTrue(next.mapReset()>0);
            assertEquals("signedOut",next.send("logout").operation());
            assertEquals(0,next.mapReset());
            try (var replay=new AccountConnection(address)) {
                assertEquals("ready",replay.send("hello").operation());
                assertEquals("expired",replay.send("resume","","","",resumed.token()).operation());
            }
        }
        return new Characters(selected,visitor);
    }

    /**
     * Starts the real package and verifies that the old JSON file was never consumed or changed.
     * @param settings deployment variables
     * @param diagnostic required startup diagnostic or null for a successful launch
     * @param saved identities from the initial launch or null
     * @return verified identities or null when startup must fail
     * @throws Exception on process or filesystem failure
     */
    private Characters runServer(Map<String,String> settings,String diagnostic,Characters saved) throws Exception {
        boolean success=diagnostic==null;
        Characters verified=null;
        Path saves=directory.resolve("saves");
        Path save = saves.resolve("drachenwiese.json");
        if (Files.notExists(save)) {
            try (var meadow = new Zone(saves, 1937)) {
                meadow.join("Robin");
            }
        }
        byte[] before = Files.readAllBytes(save);
        Path log = directory.resolve("server.log");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-Dquarkus.http.port=0", "-jar", Path.of("target/quarkus-app/quarkus-run.jar").toAbsolutePath().toString())
                .directory(directory.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().keySet().removeIf(key -> key.startsWith("JADV_"));
        builder.environment().putAll(settings);
        builder.environment().put("JADV_WEB_PORT","0");
        builder.environment().put("JADV_WEB_HOST","127.0.0.1");
        Process process = builder.start();
        try {
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
            while (process.isAlive() && System.nanoTime() < until && !Files.readString(log).contains("Listening on:")) {
                process.waitFor(100, TimeUnit.MILLISECONDS);
            }
            String output = Files.readString(log);
            assertFalse(output.contains(settings.getOrDefault("JADV_DB_PASSWORD", "unused-secret")));
            assertEquals(success, output.contains("Listening on:"));
            assertFalse(output.contains("Spielstand "));
            assertEquals(success, process.isAlive());
            if (success) {
                assertTrue(output.contains("JAdventure DB · Schema " + Migrations.current()));
                var endpoint = java.util.regex.Pattern.compile("Listening on: http://127[.]0[.]0[.]1:([0-9]+)").matcher(output);
                assertTrue(endpoint.find());
                var address=java.net.URI.create("ws://127.0.0.1:"+endpoint.group(1));
                verified=protocol(address,saved);
                SlowProbe.exercise(address);
                if (saved==null) ParallelProbe.connections(address,settings.get("JADV_DB_PROFILE"));
                inventory(address,saved!=null);
                if (saved==null) StreamProbe.run(address);
            } else {
                assertNotEquals(0, process.exitValue());
                assertTrue(output.contains("Datenbankstart fehlgeschlagen"));
                assertTrue(output.contains(diagnostic));
            }
        } finally {
            process.destroy();
            if (!process.waitFor(10, TimeUnit.SECONDS))
                assertTrue(process.destroyForcibly().waitFor(5,TimeUnit.SECONDS),"Server shutdown");
        }
        assertArrayEquals(before, Files.readAllBytes(save));
        return verified;
    }
    /** @throws Exception on lost binding, upgrade or return position */
    @Test @Tag("JADV-41") @Tag("JADV-54")
    void levelSelection() throws Exception {
        var path=directory.resolve("reference").toString();
        var meadow=Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",path);
        var selected=Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",path,"JADV_ACCOUNT_LEVEL","grenzland");
        assertThrows(IllegalArgumentException.class,() -> new Database(Map.of("JADV_ACCOUNT_LEVEL","unknown")));
        var db=new Database(selected);
        assertTrue(db.initialize());
        assertTrue(new Database(selected).initialize());
        assertThrows(IllegalStateException.class,() -> new Database(meadow).initialize());
        var accounts=new Accounts(db);
        var user=accounts.create("Explorer","explorer-secret",false,false,false);
        var hero=accounts.getHeroes().create(user.id(),"Voyager","human");
        accounts.getPositions().save(Map.of(hero.id(),new Location("drachenwiese",new Point(10,10))));
        var sessions=new Sessions(accounts);
        var token=sessions.login("Explorer","explorer-secret",false).token();
        sessions.roster(token,"enter",Roster.command("","",hero.id()).choose("paladin"));
        var updates=new org.jadv.protocol.sync.Updates();
        var frame=sessions.play(token,AccountPacket.command(1,"frame","","","",""),updates).frame();
        assertEquals(17.5,frame.actors().getFirst().x());
        assertTrue(updates.terrain().cells().charAt(15*96+64)=='?');
        assertEquals(1,frame.actors().size());
        assertTrue(frame.types().containsValue("sword"));
        assertFalse(frame.types().containsValue("greatsword"));
        sessions.logout(token);
        assertEquals(new Location("grenzland",new Point(17.5,15)),accounts.getPositions().load(hero.id()));
        var stored=new Positions(new Database(selected)).memory(hero.id(),"grenzland");
        assertFalse(stored.isEmpty());
        assertEquals('?',new de.jadventure.world.perception.Knowledge(stored).known(64,15));
        var sibling=accounts.getHeroes().create(user.id(),"Sister","human");
        assertTrue(accounts.getPositions().memory(sibling.id(),"grenzland").isEmpty());
        var legacy=Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("version5").toString());
        var old=new Database(legacy);
        old.transaction(connection->{
            assertEquals(5,WorldSetup.install(connection,5));
            try (var sql=connection.createStatement()) {
                sql.execute("INSERT INTO accounts.account (id,login,password_hash) VALUES (RANDOM_UUID(),'legacy','unused')");
                sql.execute("INSERT INTO game_world.hero SELECT RANDOM_UUID(),id,'Nele','nele','human' FROM accounts.account");
                sql.execute("INSERT INTO game_world.location SELECT id,'drachenwiese',10,10 FROM game_world.hero");
            }
            return null;
        });
        var wrong=new java.util.HashMap<>(legacy);
        wrong.put("JADV_ACCOUNT_LEVEL","grenzland");
        var mismatch=assertThrows(IllegalStateException.class,()->new Database(wrong).initialize());
        assertTrue(mismatch.getMessage().contains("JA002"));
        assertTrue(old.initialize());
    }

    /** @throws Exception on lost memory, stale keys or disclosure during reconnect */
    @Test @Tag("JADV-57") @Tag("JADV-58")
    void oldCrossing() throws Exception {
        var settings=Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("crossing").toString(),
                "JADV_ACCOUNT_LEVEL","grenzland");
        var db=new Database(settings);
        db.initialize();
        var accounts=new Accounts(db);
        var user=accounts.create("Walker","walking-test-password",false,false,false);
        var hero=accounts.getHeroes().create(user.id(),"River","human");
        // The earlier bridge included a fourth row. Production terrain now has water at that row.
        var old=new de.jadventure.world.terrain.ChunkMap(4096,128,
                (x,y)->x>=62 && x<=65 && y==13?'=':Frontier.terrain(x,y));
        var seen=new de.jadventure.world.perception.Knowledge(Map.of());
        var eyes=new de.jadventure.world.perception.model.Sight(100);
        seen.observe(old,new Point(61.5,15.5),eyes);
        var village=new Point(24.5,15.5);
        seen.observe(old,village,eyes);
        assertEquals('=',seen.known(64,13));
        assertFalse(seen.current(64,13));
        accounts.getPositions().save(Map.of(hero.id(),new Location(Frontier.ID,village)),Map.of(hero.id(),seen.changes()));

        var restart=new Database(settings);
        restart.initialize();
        var server=new Sessions(new Accounts(restart));
        var token=server.login("Walker","walking-test-password",false).token();
        server.roster(token,"enter",Roster.command("","",hero.id()).choose("paladin"));
        var stream=new org.jadv.protocol.sync.Updates();
        var poll=AccountPacket.command(1,"frame","","","","");
        var previous=server.play(token,poll,stream);
        int index=13*96+64;
        assertTrue(previous.patch().remembered(index));
        assertEquals('=',previous.patch().cells().charAt(index));
        assertFalse(previous.frame().ground().containsValue(new Point(64.5,13.5)));
        server.lost(token);
        var resumed=server.resume(token).token();
        stream=new org.jadv.protocol.sync.Updates();
        var again=server.play(resumed,poll,stream);
        assertEquals(previous.patch(),again.patch());
        var command=new Command("move","bank","",61.5,15.5);
        server.play(resumed,AccountPacket.command(2,"play","","","","")
                .withPlay(org.jadv.protocol.codec.Play.request(command,again.sequence())),stream);
        for (int i=0;i<350;i++) server.tick();
        var now=server.play(resumed,poll,stream);
        assertEquals(61.5,now.frame().actors().getFirst().x());
        index=13*96+64-now.patch().left();
        assertFalse(now.patch().remembered(index));
        assertEquals('~',now.patch().cells().charAt(index));
        server.logout(resumed);
        var stored=new Positions(restart).memory(hero.id(),Frontier.ID);
        assertEquals('~',new de.jadventure.world.perception.Knowledge(stored).known(64,13));
    }

    /**
     * @param db world after the ownership test and before deletion
     * @throws Exception on storage failure
     */
    private static void interventions(Database db) throws Exception {
        var accounts=new Accounts(db);
        var before=accounts.getPossessions().load();
        var user=accounts.create("Guide","guide-secret-test",false,false,true);
        var hero=accounts.getHeroes().create(user.id(),"GuideHero","human");
        var sessions=new Sessions(accounts);
        var token=sessions.login("Guide","guide-secret-test",false).token();
        sessions.roster(token,"enter",Roster.command("","",hero.id()).choose("paladin"));
        var visit=text(sessions.wizard(token,data("action","enable")),"arrival");
        var held=before.pieces().values().stream().filter(piece->piece.owner()!=null).findFirst().orElseThrow();
        for (String action:java.util.List.of("changeItem","moveItem","removeItem")) {
            assertThrows(IllegalArgumentException.class,()->sessions.wizard(token,
                    data("action",action,"key",held.id(),"x",19,"y",15,"type","shield")));
        }
        var generation=new org.jadv.protocol.sync.Updates();
        var walk=AccountPacket.command(1,"play","","","","").withPlay(org.jadv.protocol.codec.Play.request(
                new Command("move","moving","",20,15),0));
        assertNotNull(sessions.play(token,walk,generation).frame().actors().getFirst().target());
        var teleport=data("action","teleport","key",hero.id().toString(),"arrival",visit,"x",19,"y",15);
        assertThrows(IllegalArgumentException.class,()->sessions.wizard(token,
                data("action","teleport","key",hero.id().toString(),"arrival",visit,"x",22.7,"y",10.3)));
        sessions.wizard(token,teleport);
        assertEquals(new Point(19,15),accounts.getPositions().load(hero.id()).point());
        var frame=sessions.play(token,AccountPacket.command(2,"frame","","","",""),generation).frame();
        assertNull(frame.actors().getFirst().target());
        sessions.wizard(token,data("action","relocate","key","dragon","x",19,"y",8));
        String key=text(sessions.wizard(token,data("action","createItem","type","shield","x",18,"y",15)),"key");
        sessions.wizard(token,data("action","moveItem","key",key,"x",18,"y",16));
        sessions.wizard(token,data("action","changeItem","key",key,"type","sword"));
        var piece=new Possessions(db).load().pieces().get(key);
        assertEquals(new Point(18,16),piece.position());
        assertEquals("sword",piece.typeId());
        sessions.wizard(token,data("action","removeItem","key",key));
        var refreshed=sessions.wizard(token,data("action","refill","key","meadow-sword"));
        assertNotEquals(held.id(),text(refreshed,"key"));
        assertThrows(IllegalArgumentException.class,()->sessions.wizard(token,data("action","refill","key","meadow-sword")));
        var committed=new Possessions(db).load();
        assertFalse(committed.pieces().containsKey(key));
        assertEquals(held,committed.pieces().get(held.id()));
        assertFalse(committed.vacant().containsKey("meadow-sword"));
        // Force an audit FK failure after the stock UPDATE.
        assertThrows(IllegalStateException.class,()->accounts.getPossessions().intervene(java.util.UUID.randomUUID(),1,
                new de.jadventure.world.simulation.Intervention("removeItem",key,null,null,"","",before)));
        assertEquals(committed,new Possessions(db).load());
        var edit=data("action","editApply","base",0,"target","INSTANCE","description","Weg",
                "restore",0,"cells",java.util.List.of(data("x",2,"y",2,"value","w")));
        assertEquals(1,index(sessions.wizard(token,edit),"version"));
        assertThrows(IllegalArgumentException.class,()->sessions.wizard(token,edit));
        var stored=accounts.getPossessions().revisions().getFirst();
        assertEquals(user.id(),stored.author());
        assertTrue(stored.time()>0);
        assertThrows(IllegalStateException.class,()->accounts.getPossessions().publish(
                new de.jadventure.world.terrain.Editions.Revision(2,stored.target(),java.util.UUID.randomUUID(),
                        stored.time(),"rollback",stored.changes())));
        assertEquals(java.util.List.of(stored),accounts.getPossessions().revisions());
        var swamp=data("action","define","id","swamp","name","Sumpf","description","Langsamer Boden",
                "colour","#466738","texture","","walkable",true,"speed",50,"light",100,"height",0);
        var first=sessions.wizard(token,swamp);
        var second=sessions.wizard(token,swamp);
        assertEquals(1,index(first,"version"));
        assertEquals(2,index(second,"version"));
        assertNotEquals(index(first,"symbol"),index(second,"symbol"));
        assertEquals(2,accounts.getPossessions().surfaces().size());
        sessions.logout(token);
        var restarted=new Sessions(new Accounts(db));
        var next=restarted.login("Guide","guide-secret-test",false).token();
        restarted.roster(next,"enter",Roster.command("","",hero.id()).choose("paladin"));
        restarted.wizard(next,data("action","enable"));
        assertEquals(java.util.List.of(first,second),rows(restarted.wizard(next,
                data("action","palette","offset",0)),"rows"));
        assertEquals("Weg",text(restarted.wizard(next,data("action","editHistory","version",1)),"description"));
        var region=restarted.wizard(next,data("action","region","x",2,"y",2));
        assertEquals('w',text(region,"cells").charAt(0));
        var undo=data("action","editApply","base",1,"target","INSTANCE","description","Rücknahme",
                "restore",1,"cells",java.util.List.of());
        assertEquals(2,index(restarted.wizard(next,undo),"version"));
        assertEquals('g',text(restarted.wizard(next,data("action","region","x",2,"y",2)),"cells").charAt(0));
        var overview=rows(restarted.wizard(next,data("action","inspect","offset",0)),"rows");
        assertTrue(overview.stream().anyMatch(r->text(r,"key").equals("dragon") && number(r,"x")==19 && number(r,"y")==8));
        assertTrue(overview.stream().anyMatch(r->text(r,"key").equals(hero.id().toString()) && number(r,"x")==19));
        restarted.logout(next);
        textures(db,"Guide",hero.id());
        var creator=StreamProbe.creator(accounts);
        db.transaction(connection->{
            try (var sql=connection.createStatement(); var log=sql.executeQuery(
                    "SELECT account_id,at_ms,operation FROM game_world.intervention")) {
                int count=0,created=0;
                while (log.next()) {
                    assertTrue(log.getLong(2)>0);
                    assertFalse(log.getString(3).isBlank());
                    if (creator.equals(log.getObject(1))) {
                        assertEquals("createItem",log.getString(3));
                        created++;
                    } else {
                        assertEquals(user.id(),log.getObject(1));
                        count++;
                    }
                }
                assertEquals(1,created);
                assertEquals(7,count);
            }
            return null;
        });
    }

    /**
     * @param db disposable world
     * @param author login for a wizard with an existing hero
     * @param hero wizard character
     * @throws Exception on storage, decoding or visibility failure
     */
    private static void textures(Database db,String author,java.util.UUID hero) throws Exception {
        var world=new Sessions(new Accounts(db));
        var token=world.login(author,"guide-secret-test",false).token();
        world.roster(token,"enter",Roster.command("","",hero).choose("paladin"));
        world.wizard(token,data("action","enable"));
        var image=new java.awt.image.BufferedImage(16,16,java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int y=0;y<16;y++) for (int x=0;x<16;x++) image.setRGB(x,y,0x458934+x*256+y);
        var out=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image,"png",out);
        byte[] bytes=out.toByteArray();
        String digest=org.jadv.protocol.terrain.Texture.digest(bytes);
        String content=java.util.Base64.getEncoder().encodeToString(bytes);
        for (String key:java.util.List.of("","unverified")) {
            assertThrows(IllegalArgumentException.class,()->world.wizard(token,data("action","upload",
                    "offset",0,"bytes",content,"digest",digest,"origin","Eigenes Prüfraster","rights",key)));
        }
        assertThrows(IllegalArgumentException.class,()->new Textures(db).content(digest));
        world.wizard(token,data("action","upload","offset",0,"bytes","YWJj"));
        world.wizard(token,data("action","disable"));
        world.wizard(token,data("action","enable"));
        assertThrows(IllegalArgumentException.class,()->world.wizard(token,data("action","upload","offset",3,"bytes","")));
        var upload=data("action","upload","offset",0,"bytes",content,"digest",digest,
                "origin","Eigenes Prüfraster","rights","own-game-transfer-cache");
        assertEquals(digest,text(world.wizard(token,upload),"digest"));
        assertEquals(content,new Textures(db).content(digest));
        var def=world.wizard(token,data("action","define","id","reed","name","Schilf","description","Ufer",
                "colour","#466738","texture",digest,"walkable",true,"speed",50,"light",100,"height",0));
        int code=index(def,"symbol");
        var get=data("action","image","symbol",code);
        var request=AccountPacket.command(1,"frame","","","","");
        var projection=new org.jadv.protocol.sync.Updates();
        world.play(token,request,projection);
        world.wizard(token,data("action","disable"));
        assertThrows(IllegalArgumentException.class,()->world.resource(token,get,projection));
        world.wizard(token,data("action","enable"));
        world.wizard(token,data("action","editApply","base",2,"target","INSTANCE","description","Schilf",
                "restore",0,"cells",java.util.List.of(data("x",18,"y",16,"value",String.valueOf((char)code)))));
        world.wizard(token,data("action","disable"));
        world.play(token,request,projection);
        assertEquals(content,text(world.resource(token,get,projection),"bytes"));
        assertEquals(def,world.resource(token,data("action","definition","symbol",code),projection));
        world.roster(token,"leave",Roster.command("","",hero));
        world.roster(token,"enter",Roster.command("","",hero));
        assertThrows(IllegalArgumentException.class,()->world.resource(token,get,projection));
        world.play(token,request,projection);
        assertEquals(content,text(world.resource(token,get,projection),"bytes"));
        world.logout(token);
        assertThrows(SecurityException.class,()->world.resource(token,get,projection));
    }


    /** @throws Exception on failure to construct or detect a torn version-one migration */
    @Test void partialSchema() throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("partial").toString()));
        try {
            db.transaction(c->{
                try (var sql=c.createStatement()) {
                    sql.execute("CREATE SCHEMA accounts");
                    sql.execute("CREATE TABLE accounts.account (id INT)");
                }
                return null;
            });
            assertTrue(assertThrows(IllegalStateException.class,db::initialize).getMessage().contains("JA015"));
        } finally { db.release(); }
    }
}
