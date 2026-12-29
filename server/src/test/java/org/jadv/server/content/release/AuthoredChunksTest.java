package org.jadv.server.content.release;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage.Snapshot;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies authored terrain through ordinary accounts, immutable releases and file-backed H2. */
@Tag("JADV-180")
@Tag("JADV-183")
final class AuthoredChunksTest {
    /** Temporary source folders, packages and H2 store. */
    @TempDir Path directory;

    /** Codec for original test data. */
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Width and depth in metres of the test map. */
    private static final int SIZE = 128;
    /** Number of chunks on each side. */
    private static final int SIDE = SIZE / ChunkMap.EDGE;
    /** Chunk with an authored water cell moved by the update. */
    private static final String EDITED_CHUNK = "Chunks/Grid-2-2.json";
    /** One adjacent unchanged chunk. */
    private static final String NEARBY_CHUNK = "Chunks/Grid-2-3.json";

    /** Created by JUnit. */
    AuthoredChunksTest() {}

    /**
     * All sixteen chunks load in the authored orientation, including their walkable outer edges.
     * H2 export restores exact files and the same effective geometry.
     * @throws Exception on test setup, export or storage failure
     */
    @Test
    void importsSixteenChunksAndReconstructsTheFullGridAfterExport() throws Exception {
        var original = snapshot("initial", null, 1, false, false);
        var database = install(original);
        var grid = grid(original);
        assertEquals(SIZE, grid.width());
        assertEquals(SIZE, grid.height());
        assertEquals(SIDE, grid.columns());
        assertEquals(SIDE, grid.rows());
        assertEquals(16, original.edition().definitions().stream()
                .filter(row -> row.kind() == WorldProject.Kind.CHUNKS).count());
        for (int coordinate = 0; coordinate < SIZE; coordinate++) {
            assertFalse(grid.solid(coordinate, 0), "north edge " + coordinate);
            assertFalse(grid.solid(coordinate, SIZE - 1), "south edge " + coordinate);
            assertFalse(grid.solid(0, coordinate), "west edge " + coordinate);
            assertFalse(grid.solid(SIZE - 1, coordinate), "east edge " + coordinate);
        }
        assertTrue(grid.solid(67,69));
        assertFalse(grid.solid(68,69));
        assertFalse(grid.solid(69,67));

        var stored = database.transaction(WorldContentStore::load);
        var exported = directory.resolve("exported");
        ContentPackage.materialize(stored, exported);
        var restored = ContentPackage.snapshot(exported, Map.of());
        assertEquals(original.edition().fingerprint(), restored.edition().fingerprint());
        var actualFiles = restored.files();
        original.files().forEach((path, bytes) -> assertArrayEquals(bytes, actualFiles.get(path), path));
        var reloaded = grid(restored);
        for (int row = 0; row < SIZE; row++) {
            for (int column = 0; column < SIZE; column++) {
                assertEquals(grid.cell(column, row), reloaded.cell(column, row));
            }
        }
    }

    /**
     * A syntactically valid package listing only fifteen chunks cannot initialize or replace the playable map.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void refusesMissingGridSlotOnImportAndReleaseEvenWithATerrainDefault() throws Exception {
        var original = snapshot("initial", null, 1, false, false);
        var database = install(original);
        var missing = snapshot("missing", original.edition().fingerprint(), 2, true, false);
        assertThrows(IOException.class, () ->
                WorldContentImport.checkPlayable(WorldProject.fromDefinitions(missing.edition().definitions())));
        assertThrows(SQLException.class, () ->
                database.transaction(connection -> WorldReleases.preview(connection, missing)));

        assertEquals(original.edition().fingerprint(),
                database.transaction(WorldContentStore::load).edition().fingerprint());
        assertTrue(database.transaction(WorldReleases::status).isEmpty());
    }

    /**
     * Editing a single chunk retains unchanged authored bytes and their shared physical payload.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void reusesUnchangedPhysicalChunkPayloadAcrossConfirmedEdit() throws Exception {
        var original = snapshot("initial", null, 1, false, false);
        var database = install(original);
        var author = new Accounts(database).create("author", Passwords.token(), false, false, true);
        var changed = snapshot("changed", original.edition().fingerprint(), 2, false, false);
        var preview = database.transaction(connection -> WorldReleases.preview(connection, changed));
        database.transaction(connection -> WorldReleases.confirm(connection, author.id(), preview));
        database.transaction(connection -> WorldReleases.advance(connection, WorldActivation.Point.IMMEDIATE));
        var edited = database.transaction(connection ->
                WorldReleases.advance(connection, WorldActivation.Point.NEXT_LEVEL_LOAD));

        var newFiles = edited.files();
        original.files().forEach((path, bytes) -> {
            if (!Set.of(EDITED_CHUNK, "World.json", "Manifest.json").contains(path)) {
                assertArrayEquals(bytes, newFiles.get(path), path);
            }
        });
        String originalPayload = contentFingerprint(database, original, NEARBY_CHUNK);
        assertEquals(originalPayload, contentFingerprint(database, edited, NEARBY_CHUNK));
        assertNotEquals(contentFingerprint(database, original, EDITED_CHUNK),
                contentFingerprint(database, edited, EDITED_CHUNK));
        assertFalse(grid(edited).solid(67,69));
        assertTrue(grid(edited).solid(68,69));
    }

    /**
     * The same source map supports two distinct visits. Crossing the chunk edge on ordinary movement
     * retains the first stay and reveals newly reached terrain to its visitor alone.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void crossesChunkWithoutChangingStayAndKeepsExplorationPrivateAcrossSharedMapLevels() throws Exception {
        var database = install(snapshot("travel", null, 1, false, false));
        var accounts = new Accounts(database);
        var clock = new TurnClock();
        var sessions = new Sessions(accounts, clock, accounts.getPossessions()::receipt, clock::nanos);
        try {
            sessions.getWorlds().start(null);
            var human = enter(accounts, sessions, "traveller", "Lio", "human");
            var orc = enter(accounts, sessions, "observer", "Ira", "orc");
            var first = sessions.getWorlds().party(human.hero);
            var second = sessions.getWorlds().party(orc.hero);
            var stay = sessions.getWorlds().stay(human.hero);
            String arrival = sessions.getWorlds().arrival(human.hero);

            assertNotEquals(human.level, orc.level);
            assertNotSame(first, second);
            assertEquals(new Point(31,16), first.point(human.hero));
            assertEquals(new Point(31.5,16.5), second.point(orc.hero));
            assertEquals('?', first.knowledge(human.hero).known(65,16));
            assertEquals('?', second.knowledge(orc.hero).known(65,16));
            moveEast(sessions, clock, human, first);

            assertEquals(40d, first.point(human.hero).x(), 0.02);
            assertEquals(16, first.point(human.hero).y(), 0.02);
            assertEquals(stay, sessions.getWorlds().stay(human.hero));
            assertEquals(arrival, sessions.getWorlds().arrival(human.hero));
            assertSame(first, sessions.getWorlds().party(human.hero));
            assertNotEquals('?', first.knowledge(human.hero).known(65,16));
            assertEquals('?', second.knowledge(orc.hero).known(65,16));
            assertEquals(new Point(31.5,16.5), second.point(orc.hero));
            assertTrue(first.view(human.hero).actors().stream().noneMatch(actor -> actor.name().equals("Ira")));
        } finally {
            sessions.stop();
        }
    }

    /**
     * A named point supplies its authored position and heading to a newly admitted account character.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void honoursNamedPointHeadingOnFirstAdmission() throws Exception {
        var database = install(snapshot("named", null, 1, false, true));
        var accounts = new Accounts(database);
        var clock = new TurnClock();
        var sessions = new Sessions(accounts, clock, accounts.getPossessions()::receipt, clock::nanos);
        try {
            sessions.getWorlds().start(null);
            var orc = enter(accounts, sessions, "named", "Ira", "orc");
            var party = sessions.getWorlds().party(orc.hero);
            assertEquals(new Point(30.25,17.75), party.point(orc.hero));
            var actor = party.view(orc.hero).actors().stream().filter(view -> view.name().equals("Ira"))
                    .findFirst().orElseThrow();
            assertEquals(135d, actor.heading(), .0001);
        } finally {
            sessions.stop();
        }
    }

    /**
     * A palette change forgets only dynamic cells of the selected hero's selected level.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void forgetsReusedDynamicSymbolsOnlyForTheAffectedPersonalMap() throws Exception {
        var original = snapshot("memory", null, 1, false, false);
        var database = install(original);
        var startup = AuthoredStartup.load(original);
        String first = startup.start("human").key();
        String otherLevel = startup.start("orc").key();
        var accounts = new Accounts(database);
        var owner = accounts.create("memory-owner", Passwords.token(), false, false, false);
        UUID hero = accounts.getHeroes().create(owner.id(), "Lio", "human", "warrior").id();
        UUID anotherHero = accounts.getHeroes().create(owner.id(), "Nara", "human", "warrior").id();
        char reused = (char) Surface.FIRST;
        var old = new Surface(reused, "ground", 1, "Tritt", "Ebener Boden", "#746247", "", true, 100, 100, 1);
        var replacement = new Surface(reused, "ground", 2, "Mulde", "Tiefer Boden", "#746247", "", true, 80, 100, 5);
        var originalPalette = List.of(old);
        var replacedPalette = List.of(replacement);
        var firstLocation = new Party.Location(first, new Point(31,16));
        var secondLocation = new Party.Location(otherLevel, new Point(31.5,16.5));
        String untouched = "g" + reused + "?".repeat(ChunkMap.EDGE * ChunkMap.EDGE - 2);
        String invalidated = "g" + "?".repeat(ChunkMap.EDGE * ChunkMap.EDGE - 1);
        var page = Map.of(0, untouched);

        accounts.getPositions().authoredExploration(hero, first, originalPalette);
        accounts.getPositions().authoredExploration(hero, otherLevel, originalPalette);
        accounts.getPositions().authoredExploration(anotherHero, first, originalPalette);
        accounts.getPositions().save(Map.of(hero, firstLocation, anotherHero, firstLocation),
                Map.of(hero, page, anotherHero, page));
        accounts.getPositions().save(Map.of(hero, secondLocation), Map.of(hero, page));

        accounts.getPositions().authoredExploration(hero, first, originalPalette);
        assertEquals(page, accounts.getPositions().memory(hero, first));
        accounts.getPositions().authoredExploration(hero, first, replacedPalette);
        assertEquals(Map.of(0, invalidated), accounts.getPositions().memory(hero, first));
        assertEquals(page, accounts.getPositions().memory(hero, otherLevel));
        assertEquals(page, accounts.getPositions().memory(anotherHero, first));
        accounts.getPositions().authoredExploration(hero, first, replacedPalette);
        assertEquals(Map.of(0, invalidated), accounts.getPositions().memory(hero, first));
    }

    /**
     * @param sessions real account session authority
     * @param clock controlled simulation time
     * @param traveller authenticated visit
     * @param party live level instance
     */
    private static void moveEast(Sessions sessions, TurnClock clock, Visit traveller, Party party) {
        var request = AccountPacket.command(1, "play", "", "", "", "").withPlay(Play.request(
                new Command("move", "chunk-crossing", "", 40, 16), 0));
        sessions.play(traveller.token, request, new Updates());
        for (int step = 0; step < 160 && party.point(traveller.hero).x() < 39.99; step++) {
            clock.advance();
            sessions.tick();
        }
    }

    /**
     * @param accounts test account repository
     * @param sessions real session admission path
     * @param login stable fixture account name
     * @param name display name of the test character
     * @param race playable race identifier
     * @return the controlling visit and the stable level
     */
    private static Visit enter(Accounts accounts, Sessions sessions, String login, String name, String race) {
        String password = Passwords.token();
        accounts.create(login, password, false, false, false);
        String token = sessions.login(login, password, false).token();
        var hero = sessions.roster(token, "create", Roster.command(name, race, null).choose("warrior")).heroes().getFirst();
        var entered = sessions.roster(token, "enter", Roster.command("", "", hero.id()));
        return new Visit(token, hero.id(), entered.level());
    }

    /**
     * @param original validated world edition
     * @return migrated database containing that edition
     * @throws SQLException on storage failure
     */
    private Database install(Snapshot original) throws SQLException {
        var database = new Database(Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", directory.resolve("world").toString()));
        database.migrate();
        boolean inserted = database.transaction(connection -> WorldContentStore.initialize(connection, original));
        assertTrue(inserted);
        return database;
    }

    /**
     * @param snapshot checked package
     * @return independent chunk view of the human start map
     * @throws IOException if the world cannot be loaded
     */
    private static ChunkMap grid(Snapshot snapshot) throws IOException {
        return assertInstanceOf(ChunkMap.class, AuthoredStartup.load(snapshot).start("human").newTerrain());
    }

    /**
     * @param database test world
     * @param snapshot effective edition selecting the file reference
     * @param path original authored chunk path
     * @return stored key of the associated physical payload
     * @throws SQLException on storage failure
     */
    private static String contentFingerprint(Database database, Snapshot snapshot, String path) throws SQLException {
        long revision = snapshot.edition().definitions().stream()
                .filter(row -> row.kind() == WorldProject.Kind.WORLD).findFirst().orElseThrow().revision();
        return database.transaction(connection -> {
            try (var sql = connection.prepareStatement("""
                    SELECT ref.fingerprint
                    FROM game_world.world_content_file_ref ref
                    JOIN game_world.world_content_blob blob ON blob.fingerprint=ref.fingerprint
                    WHERE ref.world_id=? AND ref.revision=? AND ref.path=?
                    """)) {
                sql.setObject(1, snapshot.edition().world());
                sql.setLong(2, revision);
                sql.setString(3, path);
                try (var rows = sql.executeQuery()) {
                    assertTrue(rows.next(), path);
                    return rows.getString(1);
                }
            }
        });
    }

    /**
     * @param suffix unique authoring and package directory suffix
     * @param base predecessor fingerprint, absent for first import
     * @param revision proposed world revision
     * @param omitLast whether to omit the last slot from the map's chunk list
     * @param namedPoint whether to put the orc at a named point with a heading
     * @return complete checked package in the requested authoring scenario
     * @throws IOException if a test definition cannot be written
     */
    private Snapshot snapshot(String suffix, String base, int revision, boolean omitLast, boolean namedPoint)
            throws IOException {
        var source = directory.resolve("source-" + suffix);
        write(source, "World.json", 1, revision, object("""
                {"name":{"de":"Weites Feld"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"}
                """));
        write(source, "Balancing/Start.json", 2, 1, object("{\"partyRadius\":30}"));
        write(source, "Terrain/Path.json", 3, 1, object("""
                {"walkable":true,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"FIRM"}
                """));
        write(source, "Terrain/Water.json", 4, 1, object("""
                {"walkable":false,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"WATER"}
                """));
        var map = object("""
                {"size":[128,128],"cellMeters":1,"chunkSize":32,"terrain":"terrain:Path"}
                """);
        var refs = map.putArray("chunks");
        for (int row = 0; row < SIDE; row++) {
            for (int col = 0; col < SIDE; col++) {
                String name = "Grid-" + col + "-" + row;
                if (!omitLast || col != SIDE - 1 || row != SIDE - 1) refs.add("chunk:" + name);
                writeChunk(source, name, col, row, revision);
            }
        }
        write(source, "Maps/Shared.json", 5, omitLast ? revision : 1, map);
        write(source, "Levels/HumanVillage.json", 6, 1, object("""
                {"name":{"de":"Dorf"},"map":"map:Shared","visibility":"PUBLIC"}
                """));
        write(source, "Levels/OrcCamp.json", 7, 1, object("""
                {"name":{"de":"Lager"},"map":"map:Shared","visibility":"PUBLIC",
                 "points":{"Arrival":{"position":[30.25,17.75],"facing":135}}}
                """));
        write(source, "Races/Human.json", 8, 1, object("""
                {"name":{"de":"Mensch"},"start":{"default":"level:HumanVillage#31,16"}}
                """));
        String point = namedPoint ? "Arrival" : "31.5,16.5";
        write(source, "Races/Orc.json", 9, 1, object("""
                {"name":{"de":"Ork"},"start":{"default":"level:OrcCamp#%s"}}
                """.formatted(point)));
        var output = directory.resolve("package-" + suffix);
        ContentPackage.export(source, output, base, Set.of(), Map.of());
        return ContentPackage.snapshot(output, Map.of());
    }

    /**
     * @param source authoring root
     * @param name unique chunk base name
     * @param col page column
     * @param row page row
     * @param revision world revision, shared only by the edited local chunk
     * @throws IOException on write failure
     */
    private static void writeChunk(Path source, String name, int col, int row, int revision) throws IOException {
        boolean water = col == 2 && row == 2;
        var chunk = JSON.createObjectNode();
        chunk.putArray("origin").add(col * ChunkMap.EDGE).add(row * ChunkMap.EDGE);
        chunk.putArray("size").add(ChunkMap.EDGE).add(ChunkMap.EDGE);
        var terrain = chunk.putArray("terrain");
        for (int y = 0; y < ChunkMap.EDGE; y++) {
            for (int x = 0; x < ChunkMap.EDGE; x++) {
                terrain.add(water && y == 5 && x == (revision == 1 ? 3 : 4) ? "terrain:Water" : "terrain:Path");
            }
        }
        write(source, "Chunks/" + name + ".json", 16 + row * SIDE + col, water ? revision : 1, chunk);
    }

    /**
     * @param contents JSON object of fixture fields
     * @return parsed metadata-free definition
     * @throws IOException if the fixture fields are invalid
     */
    private static ObjectNode object(String contents) throws IOException {
        return (ObjectNode) JSON.readTree(contents);
    }

    /**
     * @param source fixture root
     * @param path file path beneath that root
     * @param key stable UUID suffix
     * @param revision authored revision
     * @param fields editable fixture metadata
     * @throws IOException on write failure
     */
    private static void write(Path source, String path, int key, int revision, ObjectNode fields) throws IOException {
        var file = source.resolve(path);
        Files.createDirectories(file.getParent());
        fields.put("format", 1).put("id", new UUID(0xa119000000004000L, Long.MIN_VALUE | key).toString())
                .put("revision", revision);
        JSON.writeValue(file.toFile(), fields);
    }

    /**
     * @param token authenticated temporary account
     * @param hero verified character id
     * @param level stable admitted level
     */
    private record Visit(String token, UUID hero, String level) {}

    /** Controlled wall and monotonic clocks for deterministic live session turns. */
    private static final class TurnClock extends Clock {
        /** Epoch independent of the workstation clock. */
        private static final Instant ORIGIN = Instant.parse("2026-01-01T00:00:00Z");
        /** Logical elapsed milliseconds. */
        private long elapsed;

        /** Advances one turn. */
        void advance() { elapsed += Party.STEP_MILLIS; }

        /** @return controlled monotonic nanoseconds */
        long nanos() { return elapsed * 1_000_000; }

        /** @return fixed UTC zone */
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        /**
         * @param zone presentation zone
         * @return a fixed view of the current time
         */
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }

        /** @return current controlled wall time */
        @Override public Instant instant() { return ORIGIN.plusMillis(elapsed); }
    }
}
