package org.jadv.server.content.release;

import de.jadventure.world.content.exchange.ContentPackage.Snapshot;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises checked world release transitions on a disposable file-backed H2 store. */
@Tag("JADV-180")
@Tag("JADV-181")
@Tag("JADV-199")
final class WorldReleasesTest {
    /** Contains the test databases and all authored package fragments. */
    @TempDir Path directory;

    /** Created by JUnit. */
    WorldReleasesTest() {}

    /**
     * Preview gives neither an ordinary account nor a revoked wizard permission to release.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void checksRoleAtConfirmation() throws Exception {
        var fixture = setup();
        var changed = contents("candidate", fixture.initial.edition().fingerprint(), 2, "Quarz", 30, 4);
        var preview = fixture.database.transaction(connection -> WorldReleases.preview(connection, changed));
        var player = fixture.accounts.create("ordinary", Passwords.token(), false, false, false);

        assertThrows(SecurityException.class, () -> confirm(fixture.database, player.id(), preview));
        assertThrows(SecurityException.class, () -> confirm(fixture.database, fixture.admin, preview));
        fixture.accounts.flags(fixture.author, true, false, false);
        assertThrows(SecurityException.class, () -> confirm(fixture.database, fixture.author, preview));

        assertEquals(fixture.initial.edition().fingerprint(), active(fixture.database).edition().fingerprint());
        assertTrue(fixture.database.transaction(WorldReleases::status).isEmpty());
    }

    /**
     * Independent H2 transactions both start from the same head, but only one can confirm its preview.
     * @throws Exception on test setup or failed worker synchronization
     */
    @Test
    void serializesCompetingConfirmations() throws Exception {
        var fixture = setup();
        var base = fixture.initial.edition().fingerprint();
        var a = contents("first", base, 2, "Quarz", 30, 4);
        var b = contents("second", base, 2, "Granit", 30, 4);
        var first = fixture.database.transaction(connection -> WorldReleases.preview(connection, a));
        var second = fixture.database.transaction(connection -> WorldReleases.preview(connection, b));
        var other = fixture.accounts.create("other-wizard", Passwords.token(), false, false, true);
        var opened = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = workers.submit(() -> compete(fixture.database, fixture.author, first, opened, go));
            var right = workers.submit(() -> compete(fixture.database, other.id(), second, opened, go));
            boolean bothOpened = opened.await(10, TimeUnit.SECONDS);
            go.countDown();
            assertTrue(bothOpened);
            assertFalse(left.get(15, TimeUnit.SECONDS).equals(right.get(15, TimeUnit.SECONDS)));
        }

        var states = fixture.database.transaction(WorldReleases::status);
        assertEquals(1, states.stream().map(WorldReleases.State::release).distinct().count());
        var active = advance(fixture.database, WorldActivation.Point.IMMEDIATE);
        assertTrue(Set.of("Quarz", "Granit").contains(itemName(active)));
        assertEquals(30, radius(active));
    }

    /**
     * A checked item definition can take effect independently of a factor due at the common restart.
     * @throws Exception on test setup or storage error
     */
    @Test
    void appliesImmediateAndRestartGroupsSeparately() throws Exception {
        var fixture = setup();
        var contents = contents("staged", fixture.initial.edition().fingerprint(), 2, "Quarz", 45, 4);

        var preview = fixture.database.transaction(connection -> WorldReleases.preview(connection, contents));
        assertEquals(Set.of(WorldActivation.Point.IMMEDIATE, WorldActivation.Point.RESTART),
                Set.copyOf(preview.plan().groups().stream().map(WorldActivation.Group::point).toList()));
        confirm(fixture.database, fixture.author, preview);

        var immediate = advance(fixture.database, WorldActivation.Point.IMMEDIATE);
        assertEquals("Quarz", itemName(immediate));
        assertEquals(30, radius(immediate));
        assertEquals(30, radius(advance(fixture.database, WorldActivation.Point.NEXT_LEVEL_LOAD)));

        var restarted = advance(fixture.database, WorldActivation.Point.RESTART);
        assertEquals("Quarz", itemName(restarted));
        assertEquals(45, radius(restarted));
        assertEquals(restarted.edition().fingerprint(),
                advance(fixture.database, WorldActivation.Point.RESTART).edition().fingerprint());
        assertEquals(restarted.edition().fingerprint(), active(fixture.database).edition().fingerprint());
    }

    /**
     * The new quest, dialogue and NPC become visible together with their usable level placement.
     * @throws Exception on test setup or storage error
     */
    @Test
    void publishesDependentQuestOnlyWhenTheLevelCanLoadItsCook() throws Exception {
        var fixture = setup();
        var candidate = cookCandidate("cook", fixture.initial.edition().fingerprint(), 8);

        var preview = fixture.database.transaction(connection -> WorldReleases.preview(connection, candidate));
        confirm(fixture.database, fixture.author, preview);
        assertEquals("Quarz", itemName(advance(fixture.database, WorldActivation.Point.IMMEDIATE)));
        var early = advance(fixture.database, WorldActivation.Point.NEXT_SPAWN);
        assertFalse(hasDefinition(early, "Quests/Soup.json"));
        assertFalse(hasDefinition(early, "Dialogs/Cook.json"));
        assertFalse(hasDefinition(early, "NPCs/Cook.json"));

        var atLoad = advance(fixture.database, WorldActivation.Point.NEXT_LEVEL_LOAD);
        assertTrue(hasDefinition(atLoad, "Quests/Soup.json"));
        assertTrue(hasDefinition(atLoad, "Dialogs/Cook.json"));
        assertTrue(hasDefinition(atLoad, "NPCs/Cook.json"));
        var level = atLoad.edition().definitions().stream()
                .filter(entry -> entry.path().equals("Levels/HumanVillage.json")).findFirst().orElseThrow();
        assertEquals("cook", level.data().path("services").get(0).path("key").asText());
        assertEquals(atLoad.edition().fingerprint(), active(fixture.database).edition().fingerprint());
    }

    /**
     * Restoring the first edition publishes a new revision and keeps the original package bytes.
     * @throws Exception on test setup or storage error
     */
    @Test
    void rollbackCreatesAnEditionAndRetainsHistoricalPackageBytes() throws Exception {
        var fixture = setup();
        var candidate = contents("replacement", fixture.initial.edition().fingerprint(), 2, "Quarz", 45, 4);
        var preview = fixture.database.transaction(connection -> WorldReleases.preview(connection, candidate));
        long published = confirm(fixture.database, fixture.author, preview);
        var pendingTarget = assertThrows(SQLException.class,
                () -> fixture.database.transaction(connection -> WorldReleases.rollback(connection, published)));
        assertEquals(WorldContentStore.CONFLICT, pendingTarget.getSQLState());
        var replacement = advance(fixture.database, WorldActivation.Point.RESTART);

        var rollback = fixture.database.transaction(connection -> WorldReleases.rollback(connection, 1));
        assertEquals(replacement.edition().fingerprint(), rollback.base());
        long restored = confirm(fixture.database, fixture.author, rollback);
        assertTrue(restored > published);

        var active = advance(fixture.database, WorldActivation.Point.RESTART);
        assertEquals("Kies", itemName(active));
        assertEquals(30, radius(active));
        assertTrue(revision(active) > revision(replacement));
        assertArrayEquals(fixture.initial.files().get("Manifest.json"), originalManifest(fixture.database));
    }

    /**
     * Renaming an existing content file retains its definition identity, authored values and revision.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void permitsPathRenameWithUnchangedDefinitionRevision() throws Exception {
        var fixture = setup();
        var original = fixture.initial.edition().definitions().stream()
                .filter(entry -> entry.path().equals("Items/Pebble.json")).findFirst().orElseThrow();
        var renamed = authoring("renamed", 2, "Kies", 30, 4);
        Files.move(renamed.resolve("Items/Pebble.json"), renamed.resolve("Items/Shingle.json"));
        var proposed = export("renamed", fixture.initial.edition().fingerprint(), renamed);
        var preview = fixture.database.transaction(connection -> WorldReleases.preview(connection, proposed));
        confirm(fixture.database, fixture.author, preview);

        var active = advance(fixture.database, WorldActivation.Point.IMMEDIATE);
        assertFalse(hasDefinition(active, "Items/Pebble.json"));
        var moved = active.edition().definitions().stream()
                .filter(entry -> entry.path().equals("Items/Shingle.json")).findFirst().orElseThrow();
        assertEquals(original.id(), moved.id());
        assertEquals(original.revision(), moved.revision());
        assertEquals(original.data(), moved.data());
    }

    /**
     * A definition removed from the current world cannot return with unrelated values under its old revision.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void refusesDifferentContentsForRemovedHistoricalRevision() throws Exception {
        var fixture = setup();
        var removal = authoring("remove", 2, "Kies", 30, 4);
        Files.delete(removal.resolve("Items/Pebble.json"));
        var removedPackage = export("remove", fixture.initial.edition().fingerprint(), removal);
        var removalPreview = fixture.database.transaction(connection -> WorldReleases.preview(connection, removedPackage));
        confirm(fixture.database, fixture.author, removalPreview);
        var withoutItem = advance(fixture.database, WorldActivation.Point.IMMEDIATE);
        assertFalse(hasDefinition(withoutItem, "Items/Pebble.json"));

        var source = authoring("reused", revision(withoutItem) + 1, "Kies", 30, 4);
        write(source, "Items/Pebble.json", 10, 1,
                """
                "name":{"de":"Quarz"},"type":"MATERIAL","sellCopper":10
                """);
        var reusedPackage = export("reused", withoutItem.edition().fingerprint(), source);
        var reusedPreview = fixture.database.transaction(connection -> WorldReleases.preview(connection, reusedPackage));
        var conflict = assertThrows(SQLException.class, () -> confirm(fixture.database, fixture.author, reusedPreview));
        assertEquals(WorldContentStore.CONFLICT, conflict.getSQLState());
        assertEquals(withoutItem.edition().fingerprint(), active(fixture.database).edition().fingerprint());

        write(source, "Items/Pebble.json", 10, 2,
                """
                "name":{"de":"Quarz"},"type":"MATERIAL","sellCopper":10
                """);
        var revisedPackage = export("revised", withoutItem.edition().fingerprint(), source);
        var revisedPreview = fixture.database.transaction(connection -> WorldReleases.preview(connection, revisedPackage));
        confirm(fixture.database, fixture.author, revisedPreview);
        assertEquals("Quarz", itemName(advance(fixture.database, WorldActivation.Point.IMMEDIATE)));
    }

    /**
     * A valid authoring graph alone does not make an out-of-map start suitable for a release.
     * @throws Exception on test setup or storage error
     */
    @Test
    void rejectsUnplayableCandidateWithoutChangingTheHead() throws Exception {
        var fixture = setup();
        var unsafe = contents("outside", fixture.initial.edition().fingerprint(), 2, "Quarz", 30, 400);

        assertThrows(SQLException.class,
                () -> fixture.database.transaction(connection -> WorldReleases.preview(connection, unsafe)));
        assertEquals(fixture.initial.edition().fingerprint(), active(fixture.database).edition().fingerprint());
        assertTrue(fixture.database.transaction(WorldReleases::status).isEmpty());
    }

    /**
     * The existence of a placement key does not make an out-of-map quest service reachable.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void rejectsUnreachableQuestPlacement() throws Exception {
        var fixture = setup();
        var unsafe = cookCandidate("unreachable-cook", fixture.initial.edition().fingerprint(), 400);

        assertThrows(SQLException.class,
                () -> fixture.database.transaction(connection -> WorldReleases.preview(connection, unsafe)));
        assertEquals(fixture.initial.edition().fingerprint(), active(fixture.database).edition().fingerprint());
        assertTrue(fixture.database.transaction(WorldReleases::status).isEmpty());
    }

    /**
     * A boundary rejection retains the last valid edition and records why no future retry is attempted.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void keepsLastValidEditionAndDoesNotRetryAnIncompatibleGroup() throws Exception {
        var fixture = setup();
        var candidate = contents("incompatible", fixture.initial.edition().fingerprint(), 2, "Quarz", 30, 4);
        var preview = fixture.database.transaction(connection -> WorldReleases.preview(connection, candidate));
        confirm(fixture.database, fixture.author, preview);

        String reason = "Unvereinbar mit der geladenen Levelversion";
        var failed = fixture.database.transaction(connection ->
                WorldReleases.advance(connection, WorldActivation.Point.IMMEDIATE, change -> {
                    throw new IllegalArgumentException(reason);
                }));
        assertEquals(fixture.initial.edition().fingerprint(), failed.edition().fingerprint());
        var states = fixture.database.transaction(WorldReleases::status);
        assertFalse(states.isEmpty());
        assertTrue(states.stream().allMatch(state -> state.status().equals("FAILED")));
        assertTrue(states.stream().anyMatch(state -> state.reason().equals(reason)), states::toString);

        var retried = fixture.database.transaction(connection ->
                WorldReleases.advance(connection, WorldActivation.Point.RESTART, change -> {
                    throw new AssertionError("A terminal failure was retried");
                }));
        assertEquals(failed.edition().fingerprint(), retried.edition().fingerprint());
        assertEquals(states, fixture.database.transaction(WorldReleases::status));
    }

    /**
     * An interrupted activation transaction is fully rolled back and can be safely retried.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void rollsBackAnInterruptedActivationAndRetriesOnce() throws Exception {
        var fixture = setup();
        var candidate = contents("interrupted", fixture.initial.edition().fingerprint(), 2, "Quarz", 30, 4);
        var preview = fixture.database.transaction(connection -> WorldReleases.preview(connection, candidate));
        confirm(fixture.database, fixture.author, preview);
        var waiting = fixture.database.transaction(WorldReleases::status);

        assertThrows(SQLTransientException.class, () -> fixture.database.transaction(connection -> {
            assertEquals("Quarz", itemName(WorldReleases.advance(connection, WorldActivation.Point.IMMEDIATE)));
            throw new SQLTransientException("Test abort before commit");
        }));
        assertEquals(fixture.initial.edition().fingerprint(), active(fixture.database).edition().fingerprint());
        assertEquals(waiting, fixture.database.transaction(WorldReleases::status));

        var retry = advance(fixture.database, WorldActivation.Point.IMMEDIATE);
        assertEquals("Quarz", itemName(retry));
        assertEquals(retry.edition().fingerprint(),
                advance(fixture.database, WorldActivation.Point.IMMEDIATE).edition().fingerprint());
    }

    /**
     * Losing authority before a deferred boundary cannot change the active balancing values.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void checksRoleAgainWhenRestartWouldActivateDeferredFactors() throws Exception {
        var fixture = setup();
        var candidate = contents("withdrawn", fixture.initial.edition().fingerprint(), 2, "Quarz", 45, 4);
        var preview = fixture.database.transaction(connection -> WorldReleases.preview(connection, candidate));
        confirm(fixture.database, fixture.author, preview);
        assertEquals("Quarz", itemName(advance(fixture.database, WorldActivation.Point.IMMEDIATE)));
        var lastValid = active(fixture.database);

        fixture.accounts.flags(fixture.author, true, false, false);
        var restart = advance(fixture.database, WorldActivation.Point.RESTART);
        assertEquals(30, radius(restart));
        assertEquals(lastValid.edition().fingerprint(), restart.edition().fingerprint());
        var states = fixture.database.transaction(WorldReleases::status);
        assertTrue(states.stream().anyMatch(state -> state.status().equals("FAILED")));
        assertTrue(states.stream().anyMatch(state -> state.status().equals("ACTIVE")));
    }

    /**
     * @param database test store
     * @param author author id
     * @param preview server-side preview being confirmed
     * @return the confirmed release number
     * @throws SQLException if publication is rejected
     */
    private static long confirm(Database database, UUID author, WorldReleases.Preview preview) throws SQLException {
        return database.transaction(connection -> WorldReleases.confirm(connection, author, preview));
    }

    /**
     * @param database test store
     * @param author authenticated wizard identifier
     * @param preview server-side preview built before the other author publishes
     * @param opened counts independently opened transactions
     * @param go permits both transactions to attempt confirmation together
     * @return whether the author's confirmation succeeded
     * @throws SQLException if any error other than a conflicting release occurs
     */
    private static boolean compete(Database database, UUID author, WorldReleases.Preview preview,
                                   CountDownLatch opened, CountDownLatch go) throws SQLException {
        try {
            return database.transaction(connection -> {
                opened.countDown();
                try {
                    if (!go.await(10, TimeUnit.SECONDS)) throw new SQLException("Timed out waiting to confirm");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("Interrupted while waiting to confirm", interrupted);
                }
                WorldReleases.confirm(connection, author, preview);
                return true;
            });
        } catch (SQLException failure) {
            if (!WorldContentStore.CONFLICT.equals(failure.getSQLState())) throw failure;
            return false;
        }
    }

    /**
     * @param database active test world
     * @return checked active content as seen by a new reader
     * @throws SQLException when a package cannot be read
     */
    private static Snapshot active(Database database) throws SQLException {
        return database.transaction(WorldContentStore::load);
    }

    /**
     * @param database test world
     * @param point boundary reached by a runtime consumer
     * @return effective snapshot
     * @throws SQLException on storage failure
     */
    private static Snapshot advance(Database database, WorldActivation.Point point) throws SQLException {
        return database.transaction(connection -> WorldReleases.advance(connection, point));
    }

    /**
     * @param database test world that imported revision one
     * @return exact retained initial inventory
     * @throws SQLException on storage failure
     */
    private static byte[] originalManifest(Database database) throws SQLException {
        return database.transaction(connection ->
                WorldContentStore.historical(connection,1).files().get("Manifest.json"));
    }

    /**
     * @param snapshot active content
     * @param path unique authoring path
     * @return whether the definition is in the effective edition
     */
    private static boolean hasDefinition(Snapshot snapshot, String path) {
        return snapshot.edition().definitions().stream().anyMatch(entry -> entry.path().equals(path));
    }

    /**
     * @param snapshot active content
     * @return effective German display name of the fixture item
     */
    private static String itemName(Snapshot snapshot) {
        return snapshot.edition().definitions().stream().filter(entry -> entry.path().equals("Items/Pebble.json"))
                .findFirst().orElseThrow().data().path("name").path("de").asText();
    }

    /**
     * @param snapshot active content
     * @return effective balancing factor
     */
    private static int radius(Snapshot snapshot) {
        return snapshot.edition().definitions().stream().filter(entry -> entry.path().equals("Balancing/Start.json"))
                .findFirst().orElseThrow().data().path("partyRadius").asInt();
    }

    /**
     * @param snapshot active content
     * @return authored world revision
     */
    private static long revision(Snapshot snapshot) {
        return snapshot.edition().definitions().stream().filter(entry -> entry.path().equals("World.json"))
                .findFirst().orElseThrow().revision();
    }

    /**
     * Initializes a temporary world and a wizard unconnected to the account administration role.
     * @return independent release test fixture
     * @throws SQLException on database failure
     * @throws IOException on invalid input fixture
     */
    private Fixture setup() throws SQLException, IOException {
        var database = new Database(Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", directory.resolve("world").toString()));
        database.migrate();
        var initial = contents("initial", null, 1, "Kies", 30, 4);
        boolean initialized = database.transaction(connection -> WorldContentStore.initialize(connection, initial));
        assertTrue(initialized);
        var accounts = new Accounts(database);
        var administrator = accounts.create("operator", Passwords.token(), false, true, false);
        var author = accounts.create("author", Passwords.token(), false, false, true);
        return new Fixture(database, accounts, administrator.id(), author.id(), initial);
    }

    /**
     * @param database prepared H2 database
     * @param accounts repository for temporary role grants
     * @param admin temporary administrator without wizard access
     * @param author temporary wizard account id
     * @param initial exact initially imported package
     */
    private record Fixture(Database database, Accounts accounts, UUID admin, UUID author, Snapshot initial) {}

    /**
     * Exports complete original test definitions for two flat starting areas.
     * @param suffix unique authoring and package directory suffix
     * @param base fingerprint of the shared ancestor, absent on first import
     * @param revision proposed world revision
     * @param itemName German fixture item name
     * @param partyRadius fixture balancing factor
     * @param humanX author-specified horizontal start coordinate
     * @return a checked full package with no media
     * @throws IOException if a test definition cannot be written or validated
     */
    private Snapshot contents(String suffix, String base, long revision, String itemName,
                              int partyRadius, int humanX) throws IOException {
        return export(suffix, base, authoring(suffix, revision, itemName, partyRadius, humanX));
    }

    /**
     * @param suffix unique authoring and package directory suffix
     * @param base fingerprint of the shared ancestor
     * @param cookX authored horizontal cook coordinate
     * @return world candidate with a cook, dialogue and quest using the authored placement
     * @throws IOException if a test definition cannot be written
     */
    private Snapshot cookCandidate(String suffix, String base, int cookX) throws IOException {
        var source = authoring(suffix, 2, "Quarz", 30, 4);
        write(source, "Levels/HumanVillage.json", 6, 2,
                """
                "name":{"de":"Dorf"},"map":"map:HumanVillage","visibility":"PUBLIC",
                "points":{"Arrival":[4,5],"Revival":[4,6]},"reviveAt":"Revival",
                "services":[{"key":"cook","npc":"npc:Cook","position":[%d,9],"dialog":"dialog:Cook"}]
                """.formatted(cookX));
        write(source, "NPCs/Cook.json", 11, 1,
                """
                "name":{"de":"Koch"},"protected":true,"role":"QUEST_GIVER"
                """);
        write(source, "Quests/Soup.json", 12, 1,
                """
                "name":{"de":"Suppe"},"offerAndReturn":["level:HumanVillage#cook"]
                """);
        write(source, "Dialogs/Cook.json", 13, 1, "\"quest\":\"quest:Soup\"");
        return export(suffix, base, source);
    }

    /**
     * Writes an editable world containing two original flat starting areas and a fixture item.
     * @param suffix unique authoring directory suffix
     * @param revision proposed world revision
     * @param itemName German fixture item name
     * @param partyRadius fixture balancing factor
     * @param humanX author-specified horizontal start coordinate
     * @return authoring root
     * @throws IOException on write failure
     */
    private Path authoring(String suffix, long revision, String itemName, int partyRadius, int humanX)
            throws IOException {
        Path source = directory.resolve("source-" + suffix);
        write(source, "World.json", 1, revision,
                """
                "name":{"de":"Freigabeprobe"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"
                """);
        write(source, "Balancing/Start.json", 2, partyRadius == 30 ? 1 : revision,
                "\"partyRadius\":" + partyRadius);
        write(source, "Terrain/Path.json", 3, 1,
                """
                "walkable":true,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"FIRM"
                """);
        write(source, "Maps/HumanVillage.json", 4, 1, "\"size\":[24,24],\"cellMeters\":1,\"terrain\":\"terrain:Path\"");
        write(source, "Maps/OrcCamp.json", 5, 1, "\"size\":[30,18],\"cellMeters\":1,\"terrain\":\"terrain:Path\"");
        write(source, "Levels/HumanVillage.json", 6, humanX == 4 ? 1 : revision,
                """
                "name":{"de":"Dorf"},"map":"map:HumanVillage","visibility":"PUBLIC",
                "points":{"Arrival":[%d,5],"Revival":[4,6]},"reviveAt":"Revival"
                """.formatted(humanX));
        write(source, "Levels/OrcCamp.json", 7, 1,
                """
                "name":{"de":"Lager"},"map":"map:OrcCamp","visibility":"PUBLIC",
                "points":{"Arrival":[5,7],"Revival":[5,8]},"reviveAt":"Revival"
                """);
        write(source, "Races/Human.json", 8, 1,
                """
                "name":{"de":"Mensch"},"start":{"default":"level:HumanVillage#Arrival"}
                """);
        write(source, "Races/Orc.json", 9, 1,
                """
                "name":{"de":"Ork"},"start":{"default":"level:OrcCamp#Arrival"}
                """);
        write(source, "Items/Pebble.json", 10, itemName.equals("Kies") ? 1 : revision,
                "\"name\":{\"de\":\"%s\"},\"type\":\"MATERIAL\",\"sellCopper\":1".formatted(itemName));
        return source;
    }

    /**
     * @param suffix unique package directory suffix
     * @param base fingerprint of the shared ancestor, absent on first import
     * @param source authoring root
     * @return validated full package snapshot
     * @throws IOException if the candidate is invalid or cannot be exported
     */
    private Snapshot export(String suffix, String base, Path source) throws IOException {
        var output = directory.resolve("package-" + suffix);
        ContentPackage.export(source, output, base, Set.of(), Map.of());
        return ContentPackage.snapshot(output, Map.of());
    }

    /**
     * @param source fixture root
     * @param name relative definition path
     * @param key stable UUID suffix
     * @param revision authored revision
     * @param fields editable fixture fields
     * @throws IOException on write failure
     */
    private static void write(Path source, String name, int key, long revision, String fields) throws IOException {
        Path file = source.resolve(name);
        Files.createDirectories(file.getParent());
        var id = new UUID(0xa119000000004000L, Long.MIN_VALUE | key);
        Files.writeString(file, "{\"format\":1,\"id\":\"%s\",\"revision\":%d,%s}".formatted(id, revision, fields));
    }
}
