package org.jadv.server.content.release;

import de.jadventure.world.content.exchange.ContentPackage.Snapshot;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.Roster;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises atomic, immutable first-world content on disposable file-backed H2 stores. */
@Tag("JADV-171")
@Tag("JADV-180")
@Tag("JADV-182")
final class WorldContentStoreTest {
    /** All databases, packages and authoring changes in the test belong to this temporary directory. */
    @TempDir Path directory;

    /** Created by JUnit. */
    WorldContentStoreTest() {}

    /**
     * The administrator can exist before the first content transaction and survives later retries.
     * @throws Exception on test setup, storage or package failure
     */
    @Test
    void importsOnceWithExistingAdministrator() throws Exception {
        var database = database("administrator");
        database.migrate();
        var accounts = new Accounts(database);
        var password = Passwords.token();
        var administrator = accounts.create("import-admin", password, false, true, false);
        assertAbsent(database);

        var snapshot = snapshot(fixture(), "initial");
        assertTrue(install(database, snapshot));
        assertFalse(install(database, snapshot));
        assertEquals(administrator.id(), accounts.authenticate("import-admin", password).id());
        assertTrue(accounts.authenticate("import-admin", password).admin());
        assertSameSnapshot(snapshot, database.transaction(WorldContentStore::load));
        assertEquals(1, count(database, "game_world.world_content_edition"));
    }

    /**
     * A checked database edition supplies the actual map and positions at ordinary account admission.
     * @throws Exception on test setup, storage or session failure
     */
    @Test
    void entersImportedStartsWithoutLegacyActors() throws Exception {
        var settings = Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", directory.resolve("runtime").toString());
        var database = new Database(settings);
        database.migrate();
        assertThrows(IllegalStateException.class, () -> WorldContentImport.runtime(database));
        var project = fixture();
        write(project, "Levels/HumanVillage.json", 6, """
                "name":{"de":"Dorf"},"map":"map:HumanVillage","visibility":"PUBLIC",
                "points":{"Arrival":[4,5],"Revival":[4,6]},"reviveAt":"Revival"
                """);
        assertTrue(install(database, snapshot(project, "runtime")));
        var accounts = new Accounts(database);
        accounts.create("tester", "fixture-password", false, false, false);
        var sessions = new Sessions(accounts, java.time.Clock.systemUTC());
        sessions.start();
        try {
            var token = sessions.login("tester", "fixture-password", false).token();
            var human = sessions.roster(token, "create", org.jadv.protocol.codec.Roster.command("Valin", "human", null)
                    .choose("warrior")).heroes().getFirst();
            var orc = sessions.roster(token, "create", org.jadv.protocol.codec.Roster.command("Ylka", "orc", null)
                    .choose("warrior")).heroes().stream().filter(hero -> hero.race().equals("orc"))
                    .findFirst().orElseThrow();
            for (var hero : java.util.List.of(human, orc)) {
                var entered = sessions.roster(token, "enter", org.jadv.protocol.codec.Roster.command("", "", hero.id())
                        .choose("warrior"));
                var party = sessions.getWorlds().area(hero.id()).party();
                assertEquals(entered.level(), party.level());
                assertTrue(entered.level().startsWith("authored-"));
                assertEquals(null, party.dragonId());
                assertEquals(hero.race().equals("human") ? 24 : 30, party.terrain().width());
                assertEquals(hero.race().equals("human") ? new org.jadv.protocol.terrain.Point(4,5)
                        : new org.jadv.protocol.terrain.Point(5,7), sessions.getWorlds().location(hero.id()).point());
                assertEquals(1, party.view(hero.id()).actors().size());
                sessions.roster(token, "leave", org.jadv.protocol.codec.Roster.command("", "", hero.id()));
            }
        } finally {
            sessions.halt();
        }
    }

    /**
     * A confirmed map is read only when that level is initialized again. A separate balancing
     * group stays on the previous edition for the rest of the running service.
     * @throws Exception on test setup, storage, lifecycle or session failure
     */
    @Test
    @Tag("JADV-181")
    void activatesOnlyAtTheActualMapLoadAndRestart() throws Exception {
        var settings = Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", directory.resolve("release-runtime").toString());
        var database = new Database(settings);
        database.migrate();
        var project = fixture();
        var initial = snapshot(project, "runtime-initial");
        assertTrue(install(database, initial));
        var accounts = new Accounts(database);
        var wizard = accounts.create("author", "fixture-password", false, false, true);
        accounts.create("visitor", "fixture-password", false, false, false);
        var clock = new VisitClock(1000);
        var sessions = new Sessions(accounts, clock);
        sessions.getWorlds().restartAuthored();
        sessions.start();
        try {
            var token = sessions.login("visitor", "fixture-password", false).token();
            var hero = sessions.roster(token, "create", Roster.command("Valin", "human", null)
                    .choose("warrior")).heroes().getFirst();
            sessions.roster(token, "enter", Roster.command("", "", hero.id()).choose("warrior"));
            var existing = sessions.getWorlds().area(hero.id());
            String human = existing.party().level();
            String orc = AuthoredStartup.load(initial).start("orc").key();
            assertEquals(24, existing.party().terrain().width());

            replaceNumber(project.resolve("Maps/HumanVillage.json"), "size", "[24,24]", "[27,24]");
            replaceNumber(project.resolve("Balancing/Start.json"), "partyRadius", "30", "36");
            var directory = this.directory.resolve("package-release");
            ContentPackage.export(project, directory, initial.edition().fingerprint(), Set.of(), Map.of());
            var candidate = ContentPackage.snapshot(directory, Map.of());
            database.transaction(connection -> WorldReleases.confirm(connection, wizard.id(),
                    WorldReleases.preview(connection, candidate)));
            sessions.getWorlds().releasesConfirmed();
            sessions.getWorlds().maintain(true);

            assertSame(existing, sessions.getWorlds().load(human));
            var other = sessions.getWorlds().load(orc);
            assertEquals(30, other.party().terrain().width());
            assertEquals(24, AuthoredStartup.load(database.transaction(WorldContentStore::load))
                    .start("human").terrain().width());
            assertEquals(30, partyRadius(database));

            sessions.roster(token, "leave", Roster.command("", "", hero.id()));
            clock.advance(61_000);
            sessions.getWorlds().maintain(true);
            sessions.roster(token, "enter", Roster.command("", "", hero.id()).choose("warrior"));
            var fresh = sessions.getWorlds().area(hero.id());
            assertNotSame(existing, fresh);
            assertEquals(27, fresh.party().terrain().width());
            assertEquals(24, existing.party().terrain().width());
            assertEquals(30, partyRadius(database));
        } finally {
            sessions.halt();
        }
        var restarted = new Sessions(accounts, clock);
        restarted.getWorlds().restartAuthored();
        restarted.start();
        try {
            assertEquals(36, partyRadius(database));
        } finally {
            restarted.halt();
        }
    }

    /**
     * @param file original generated definition
     * @param field field of the generated definition to change
     * @param previous exact generated value
     * @param value revised exact value
     * @throws IOException if the fixture cannot be rewritten
     */
    private static void replaceNumber(Path file, String field, String previous, String value) throws IOException {
        var json = Files.readString(file);
        var expected = "\"" + field + "\":" + previous;
        assertTrue(json.contains(expected));
        Files.writeString(file, json.replace(expected, "\"" + field + "\":" + value)
                .replace("\"revision\":1", "\"revision\":2"));
    }

    /**
     * @param database live authored store
     * @return value from its active balancing definition
     * @throws SQLException if the active edition cannot be read
     */
    private static int partyRadius(Database database) throws SQLException {
        return database.transaction(WorldContentStore::load).edition().definitions().stream()
                .filter(row -> row.path().equals("Balancing/Start.json")).findFirst().orElseThrow()
                .data().path("partyRadius").intValue();
    }

    /**
     * Packages archived before shared file storage remain readable without rewriting their contents.
     * @throws Exception if the historical fixture cannot be prepared or restored
     */
    @Test
    void opensEditionWithInlineFiles() throws Exception {
        var database=database("inline");
        database.migrate();
        var original=snapshot(fixture(),"inline");
        assertTrue(install(database,original));
        database.transaction(connection -> {
            try (var insert=connection.prepareStatement("""
                    INSERT INTO game_world.world_content_file (world_id, revision, path, payload) VALUES (?,1,?,?)
                    """); var remove=connection.createStatement()) {
                insert.setObject(1,original.edition().world());
                for (var entry : original.files().entrySet()) {
                    insert.setString(2,entry.getKey());
                    insert.setBytes(3,entry.getValue());
                    insert.executeUpdate();
                }
                remove.executeUpdate("DELETE FROM game_world.world_content_file_ref WHERE revision=1");
            }
            return null;
        });
        assertSameSnapshot(original,database.transaction(WorldContentStore::load));
        assertFalse(install(database,original));
    }

    /**
     * Two connections attempting to import into an empty database produce only one initial edition.
     * @throws Exception on test setup, failed import or stalled worker
     */
    @Test
    void concurrentImportOnEmptyDatabasePublishesOneEdition() throws Exception {
        var database = database("concurrent");
        database.migrate();
        assertAbsent(database);
        var snapshot = snapshot(fixture(), "concurrent");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> compete(database, snapshot, ready, start));
            var second = workers.submit(() -> compete(database, snapshot, ready, start));
            boolean bothReady = ready.await(10, TimeUnit.SECONDS);
            start.countDown();
            assertTrue(bothReady);
            assertNotEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        }
        assertEquals(1, count(database, "game_world.world_content_edition"));
        assertEquals(1, count(database, "game_world.world_content_head"));
        assertSameSnapshot(snapshot, database.transaction(WorldContentStore::load));
    }

    /**
     * Independent authoring errors are reported in one attempt. Repair allows a fresh import.
     * @throws Exception on test setup, package or database failure
     */
    @Test
    void rejectsIncompleteContentBeforeDatabaseWrites() throws Exception {
        var database = database("incomplete");
        database.migrate();
        var project = fixture();
        Path orcMap = project.resolve("Maps/OrcCamp.json");
        Path fur = project.resolve("Items/Fur.json");
        byte[] map = Files.readAllBytes(orcMap);
        byte[] item = Files.readAllBytes(fur);
        Files.delete(orcMap);
        Files.delete(fur);

        var error = assertThrows(IOException.class, () -> snapshot(project, "rejected"));
        assertTrue(error.getMessage().contains("Levels/OrcCamp.json map"), error::getMessage);
        assertTrue(error.getMessage().contains("LootTables/Rabbit.json independentRolls[0].item"), error::getMessage);
        assertFalse(Files.exists(directory.resolve("package-rejected")));
        assertAbsent(database);
        assertEquals(0, count(database, "game_world.world_content_edition"));

        Files.write(orcMap, map);
        Files.write(fur, item);
        var repaired = snapshot(project, "repaired");
        assertTrue(install(database, repaired));
        assertSameSnapshot(repaired, database.transaction(WorldContentStore::load));
    }

    /**
     * Aborting the caller transaction after all writes leaves no head, edition or file rows.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void rollsBackWholeImportOnCallerFailure() throws Exception {
        var database = database("rollback");
        database.migrate();
        var snapshot = snapshot(fixture(), "rollback");
        var failure = assertThrows(SQLException.class, () -> database.transaction(c -> {
            assertTrue(WorldContentStore.initialize(c, snapshot));
            throw new SQLException("Abort the test transaction before commit", "XT001");
        }));
        assertEquals("XT001", failure.getSQLState());
        assertAbsent(database);
        assertEquals(0, count(database, "game_world.world_content_head"));
        assertEquals(0, count(database, "game_world.world_content_edition"));
        assertEquals(0, count(database, "game_world.world_content_file"));
        assertEquals(0, count(database, "game_world.world_content_file_ref"));
        assertEquals(0, count(database, "game_world.world_content_blob"));

        assertTrue(install(database, snapshot));
        assertSameSnapshot(snapshot, database.transaction(WorldContentStore::load));
    }

    /**
     * A restart reads the committed world even after authoring changes. The full export can restore it exactly.
     * @throws Exception on test setup, package or storage failure
     */
    @Test
    void restartAndFullExportPreserveCommittedBytes() throws Exception {
        var database = database("original");
        database.migrate();
        var project = fixture();
        var original = snapshot(project, "original");
        assertTrue(install(database, original));
        database.release();

        var manifest = project.resolve("World.json");
        Files.writeString(manifest, Files.readString(manifest).replace("Importprobe", "Geänderte Importprobe"));
        var changed = snapshot(project, "changed");
        assertNotEquals(original.edition().fingerprint(), changed.edition().fingerprint());

        var reopened = database("original");
        reopened.migrate();
        assertSameSnapshot(original, reopened.transaction(WorldContentStore::load));
        var failure = assertThrows(SQLException.class, () ->
                reopened.transaction(c -> WorldContentStore.initialize(c, changed)));
        assertEquals("JA034", failure.getSQLState());
        assertSameSnapshot(original, reopened.transaction(WorldContentStore::load));

        var exported = directory.resolve("exported");
        ContentPackage.materialize(reopened.transaction(WorldContentStore::load), exported);
        var replay = ContentPackage.snapshot(exported, Map.of());
        assertSameSnapshot(original, replay);
        var restored = database("restored");
        restored.migrate();
        assertTrue(install(restored, replay));
        assertSameSnapshot(original, restored.transaction(WorldContentStore::load));
    }

    /**
     * Waits for the other worker whilst borrowing an independent JDBC transaction.
     * @param database common H2 file
     * @param snapshot the same full content for both workers
     * @param ready latch tracking both opened transactions
     * @param start releases both import calls after the transactions are open
     * @return whether this worker installed the initial world
     * @throws SQLException on failed synchronization or storage failure
     */
    private static boolean compete(Database database, Snapshot snapshot, CountDownLatch ready, CountDownLatch start)
            throws SQLException {
        return database.transaction(c -> {
            ready.countDown();
            try {
                if (!start.await(10, TimeUnit.SECONDS)) throw new SQLException("Timed out waiting for the import start");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new SQLException("Import worker interrupted", interrupted);
            }
            return WorldContentStore.initialize(c, snapshot);
        });
    }

    /**
     * @param name test-specific base name of the H2 file
     * @return an unopened H2 handle within the disposable directory
     */
    private Database database(String name) {
        return new Database(Map.of("JADV_DB_PROFILE", "h2", "JADV_DB_PATH", directory.resolve(name).toString()));
    }

    /**
     * @param database migrated H2 file
     * @param snapshot verified package to store
     * @return whether the first edition was installed
     * @throws SQLException on transaction or storage failure
     */
    private static boolean install(Database database, Snapshot snapshot) throws SQLException {
        return database.transaction(c -> WorldContentStore.initialize(c, snapshot));
    }

    /**
     * @param database migrated H2 file
     * @param table constant test table name
     * @return row count
     * @throws SQLException when the table cannot be read
     */
    private static int count(Database database, String table) throws SQLException {
        return database.transaction(c -> {
            try (var sql = c.createStatement(); var rows = sql.executeQuery("SELECT COUNT(*) FROM " + table)) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        });
    }

    /** @param database migrated database with no world */
    private static void assertAbsent(Database database) {
        var error = assertThrows(SQLException.class, () -> database.transaction(WorldContentStore::load));
        assertEquals("JA032", error.getSQLState());
    }

    /**
     * @param expected original verified edition
     * @param actual materialized edition
     */
    private static void assertSameSnapshot(Snapshot expected, Snapshot actual) {
        assertEquals(expected.edition().world(), actual.edition().world());
        assertEquals(expected.edition().fingerprint(), actual.edition().fingerprint());
        var expectedFiles = expected.files();
        var actualFiles = actual.files();
        assertEquals(expectedFiles.keySet(), actualFiles.keySet());
        expectedFiles.forEach((path, bytes) -> assertArrayEquals(bytes, actualFiles.get(path), path));
    }

    /**
     * @param project folder containing the authored fixture
     * @param name unique suffix for the export's staging directory
     * @return full checked package snapshot
     * @throws IOException on invalid content or unsuccessful export
     */
    private Snapshot snapshot(Path project, String name) throws IOException {
        var archive = directory.resolve("package-" + name);
        ContentPackage.export(project, archive, null, Set.of(), Map.of());
        return ContentPackage.snapshot(archive, Map.of());
    }

    /**
     * Builds two differently sized maps and a rabbit placement with its ordinary fur drop.
     * @return authoring root
     * @throws IOException if a test document cannot be written
     */
    private Path fixture() throws IOException {
        Path project = directory.resolve("project");
        write(project, "World.json", 1, """
                "name":{"de":"Importprobe"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"
                """);
        write(project, "Balancing/Start.json", 2, """
                "combat":{"damageStep":0.05,"cap":0.3},
                "experience":{"perLevel":5,"partyBonus":0.2,"step":0.1,"cap":1.5,"gapFree":5,"gapStep":0.1},
                "partyRadius":30,"spawn":{"lookbackSeconds":300,"restSeconds":3,"divisor":"HUNTING_UNITS"},
                "returnHome":{"healthFractionPerSecond":0.25,"blockedSeconds":1},
                "items":{"pointsPerLevel":10,"slotFactor":{"ONE_HAND":1},"blockPointsPerBudgetUnit":0.25,
                         "intrinsicCount":{"GRAY":0,"WHITE":0,"GREEN":1,"BLUE":2,"SILVER":3,"GOLD":4},"additionalLimit":1}
                """);
        write(project, "Terrain/Path.json", 3, """
                "walkable":true,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"FIRM"
                """);
        write(project, "Maps/HumanVillage.json", 4, """
                "size":[24,24],"cellMeters":1,"chunkSize":12,"seed":9,"theme":"Village","terrain":"terrain:Path"
                """);
        write(project, "Maps/OrcCamp.json", 5, """
                "size":[30,18],"cellMeters":1,"chunkSize":6,"seed":10,"theme":"Camp","terrain":"terrain:Path"
                """);
        write(project, "Levels/HumanVillage.json", 6, """
                "name":{"de":"Dorf"},"map":"map:HumanVillage","visibility":"PUBLIC",
                "points":{"Arrival":[4,5],"Revival":[4,6]},"reviveAt":"Revival",
                "areas":[{"key":"meadow","npc":"npc:Rabbit","center":[14,14],"radius":3,"count":1,"levels":[1],
                          "respawn":{"dynamic":false,"seconds":30}}]
                """);
        write(project, "Levels/OrcCamp.json", 7, """
                "name":{"de":"Lager"},"map":"map:OrcCamp","visibility":"PUBLIC",
                "points":{"Arrival":[5,7],"Revival":[5,8]},"reviveAt":"Revival"
                """);
        write(project, "Races/Human.json", 8, """
                "name":{"de":"Mensch"},"start":{"default":"level:HumanVillage#Arrival"}
                """);
        write(project, "Races/Orc.json", 9, """
                "name":{"de":"Ork"},"start":{"default":"level:OrcCamp#Arrival"}
                """);
        write(project, "Items/Fur.json", 10, """
                "name":{"de":"Hasenfell"},"type":"MATERIAL","sellCopper":1
                """);
        write(project, "NPCs/Rabbit.json", 11, """
                "name":{"de":"Hase"},"behavior":"ROAM_MELEE","loot":"loot:Rabbit"
                """);
        write(project, "LootTables/Rabbit.json", 12, """
                "independentRolls":[{"chanceBp":3300,"item":"item:Fur","count":1}]
                """);
        return project;
    }

    /**
     * @param project disposable authoring root
     * @param path file path within the project
     * @param identity deterministic identity suffix
     * @param fields JSON properties after common metadata
     * @throws IOException if directories or content cannot be written
     */
    private static void write(Path project, String path, int identity, String fields) throws IOException {
        Path file = project.resolve(path);
        Files.createDirectories(file.getParent());
        var id = new UUID(0xa119000000004000L, Long.MIN_VALUE | identity);
        Files.writeString(file, "{\"format\":1,\"id\":\"%s\",\"revision\":1,%s}".formatted(id, fields));
    }
}
