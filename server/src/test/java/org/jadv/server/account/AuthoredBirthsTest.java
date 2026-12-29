package org.jadv.server.account;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.exchange.ContentPackage.Snapshot;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.content.release.WorldReleases;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.travel.Journeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises permanent authored birth assignments through ordinary accounts and the H2 world. */
@Tag("JADV-172")
final class AuthoredBirthsTest {
    /** Writer for the original synthetic fixture definitions. */
    private static final ObjectMapper JSON = new ObjectMapper();
    /** One complete map tile, with just one deliberately misplaced terrain cell. */
    private static final int SIDE = 32;
    /** Exact named start of people. */
    private static final Point HUMAN_START = new Point(10.25, 12.75);
    /** Human mage exception, on that same map. */
    private static final Point HUMAN_MAGE = new Point(14.75, 12.25);
    /** Exact named start of orcs in the original edition. */
    private static final Point ORC_START = new Point(8.25, 14.75);
    /** Revised assignment for new orcs only. */
    private static final Point NEW_ORC_START = new Point(15.75, 14.25);
    /** Explicit safe fallback for a statically blocked saved location. */
    private static final Point REVIVE = new Point(9.25, 18.75);
    /** An otherwise valid saved point a short distance from the orc birth. */
    private static final Point SAVED = new Point(16.125, 18.625);
    /** Centre of the one impassable terrain cell. */
    private static final Point WATER = new Point(20.5, 20.5);

    /** Independent inputs and account world for each test. */
    @TempDir
    Path directory;

    /**
     * Every selectable race, class and body form enters and returns to its authored location.
     * A single class-specific exception applies only to human mages.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void admitsAndResumesEveryClassAndBodyFormWithOneRaceSpecificOverride() throws Exception {
        var edition = snapshot("initial", null, 1, "Arrival", "Mage", false);
        var database = install(edition);
        var accounts = new Accounts(database);
        var births = new HeroStarts(database);
        var startup = AuthoredStartup.load(edition);
        var sessions = start(accounts);
        try {
            int checked = 0;
            for (var form : BodyForm.values()) {
                var user = account(accounts, "shapes-" + form.key());
                String token = user.login(sessions);
                var heroes = new ArrayList<Hero>();
                for (var vocation : Vocation.HUMAN) {
                    heroes.add(create(sessions, token, "Bryn-" + form.key() + "-" + vocation.key(), form, vocation.key()));
                }
                sessions.logout(token);
                String level = startup.start(form.race()).key();
                for (var hero : heroes) {
                    boolean human = form.race().equals("human");
                    boolean mage = human && hero.vocation().equals("mage");
                    Point point = mage ? HUMAN_MAGE : human ? HUMAN_START : ORC_START;
                    double heading = mage ? 37 : human ? 90 : 135;
                    assertEquals(new HeroStarts.Start(level, point, heading), births.load(hero.id()), hero.toString());
                    for (int visit = 0; visit < 2; visit++) {
                        token = user.login(sessions);
                        assertEntered(sessions, token, hero, level, point);
                        var party = sessions.getWorlds().party(hero.id());
                        assertFalse(party.terrain().solid((int) point.x(), (int) point.y()));
                        var self = party.view(hero.id()).actors().stream().filter(actor -> actor.observation() == 0)
                                .findFirst().orElseThrow();
                        assertSame(form, self.form(), hero.toString());
                        if (visit == 0) assertEquals(heading, self.heading(), .0001, hero.toString());
                        sessions.logout(token);
                    }
                    checked++;
                }
            }
            assertEquals(20, checked);
        } finally {
            sessions.stop();
        }
    }

    /** All supported race, class and body-form combinations enter the bundled M1 edition.
     * @throws Exception on package loading, account admission or binary frame failure */
    @Test
    void bundledM1AdmitsAllTwentyBodyFormStarts() throws Exception {
        var edition = BundledWorldFixture.snapshot(directory.resolve("bundle"));
        var database = install(edition);
        var accounts = new Accounts(database);
        var sessions = start(accounts);
        try {
            int entered = 0;
            for (var form : BodyForm.values()) {
                var user = account(accounts, "m1-" + form.key());
                boolean human = form.race().equals("human");
                String level = human ? "authored-0ae55775-95a5-5730-93e8-abb1c10b09ef" : "authored-01449905-061d-53d5-8b33-3b15dc7a4d66";
                Point position = human ? new Point(24.5, 60.5) : new Point(95.5, 60.5);
                for (var vocation : Vocation.HUMAN) {
                    String token = user.login(sessions);
                    try {
                        var hero = create(sessions, token, "M1-" + form.key() + "-" + vocation.key(), form, vocation.key());
                        assertEntered(sessions, token, hero, level, position);
                        assertEquals(vocation.key(), hero.vocation());
                        var request = AccountPacket.command(1, "frame", "", "", "", "").withPlay(Play.request(null, 0));
                        var response = sessions.play(token, request, new Updates());
                        var decoded = AccountPacket.decode(request.withPlay(response).encode(), true);
                        var scene = new Updates().apply(decoded.play());
                        var self = scene.actors().stream().filter(actor -> actor.observation() == 0).findFirst().orElseThrow();
                        assertSame(form, self.form(), hero.toString());
                        assertEquals(human ? 90 : 270, self.heading(), .0001, hero.toString());
                        entered++;
                    } finally { sessions.logout(token); }
                }
            }
            assertEquals(20, entered);
            System.out.printf("M1_BUNDLED_BIRTHS count=%d edition=%s%n", entered, edition.edition().fingerprint());
        } finally {
            try { sessions.stop(); }
            finally { database.release(); }
        }
    }

    /**
     * Two overlapping ordinary arrivals have independent identities and references for a third observer.
     * @throws Exception on test setup, storage or actor admission failure
     */
    @Test
    void simultaneousArrivalsShareTheExactPointAndKeepDistinctSelectionReferences() throws Exception {
        var edition = snapshot("initial", null, 1, "Arrival", "Mage", false);
        var accounts = new Accounts(install(edition));
        var sessions = start(accounts);
        try (var workers = Executors.newFixedThreadPool(2)) {
            String level = AuthoredStartup.load(edition).start("human").key();
            String observer = account(accounts, "observer").login(sessions);
            var witness = create(sessions, observer, "Ila", BodyForm.HUMAN_FEMALE, "priest");
            assertEntered(sessions, observer, witness, level, HUMAN_START);
            String first = account(accounts, "first").login(sessions);
            var firstHero = create(sessions, first, "Lio", BodyForm.HUMAN_MALE, "warrior");
            String second = account(accounts, "second").login(sessions);
            var secondHero = create(sessions, second, "Mia", BodyForm.HUMAN_FEMALE, "rogue");
            var ready = new CyclicBarrier(2);
            var arrivingFirst = workers.submit(() -> {
                ready.await(10, TimeUnit.SECONDS);
                return enter(sessions, first, firstHero);
            });
            var arrivingSecond = workers.submit(() -> {
                ready.await(10, TimeUnit.SECONDS);
                return enter(sessions, second, secondHero);
            });
            assertEquals(level, arrivingFirst.get(20, TimeUnit.SECONDS).level());
            assertEquals(level, arrivingSecond.get(20, TimeUnit.SECONDS).level());
            var party = sessions.getWorlds().party(witness.id());
            assertSame(party, sessions.getWorlds().party(firstHero.id()));
            assertSame(party, sessions.getWorlds().party(secondHero.id()));
            assertEquals(HUMAN_START, party.point(firstHero.id()));
            assertEquals(HUMAN_START, party.point(secondHero.id()));
            var visible = party.view(witness.id()).actors();
            var firstActor = visible.stream().filter(actor -> actor.name().equals(firstHero.name())).findFirst().orElseThrow();
            var secondActor = visible.stream().filter(actor -> actor.name().equals(secondHero.name())).findFirst().orElseThrow();
            assertNotEquals(0L, firstActor.reference());
            assertNotEquals(0L, secondActor.reference());
            assertNotEquals(firstActor.reference(), secondActor.reference());
        } finally {
            sessions.stop();
        }
    }

    /**
     * Recording a new release between creation and admission preserves the stored old assignment.
     * A later terrain release is blocked if it would make that unentered character unable to spawn.
     * Logging out before any trip and restarting keeps the older orc in the orc camp.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void releasedAssignmentAffectsNewCharactersAndOldBirthSurvivesFirstEntryAndRestart() throws Exception {
        var initial = snapshot("initial", null, 1, "Arrival", "Mage", false);
        var database = install(initial);
        var accounts = new Accounts(database);
        var older = account(accounts, "older");
        var later = account(accounts, "later");
        var author = accounts.create("world-author", Passwords.token(), false, false, true);
        var first = start(accounts);
        String level = AuthoredStartup.load(initial).start("orc").key();
        UUID old;
        try {
            String token = older.login(first);
            var hero = create(first, token, "Rok", BodyForm.ORC_MALE, "mage");
            old = hero.id();
            assertNull(accounts.getPositions().load(old));
            var updated = snapshot("updated", initial.edition().fingerprint(), 2, "NewArrival", "Mage", false);
            database.transaction(connection -> WorldReleases.confirm(connection, author.id(),
                    WorldReleases.preview(connection, updated)));
            first.getWorlds().releasesConfirmed();
            first.getWorlds().maintain(true);
            var active = database.transaction(WorldContentStore::load);
            assertEquals(NEW_ORC_START, AuthoredStartup.load(active).start("orc").start());
            long activeRevision = active.edition().definitions().stream()
                    .filter(definition -> definition.path().equals("World.json"))
                    .findFirst().orElseThrow().revision();
            var blocksOldBirth = snapshot("blocks-old-birth", active.edition().fingerprint(), activeRevision + 1,
                    "NewArrival", "Mage", true);
            assertEquals(NEW_ORC_START, AuthoredStartup.load(blocksOldBirth).start("orc").start());
            var refused = assertThrows(SQLException.class,
                    () -> database.transaction(connection -> WorldReleases.preview(connection, blocksOldBirth)));
            assertEquals(WorldContentStore.INVALID, refused.getSQLState());
            assertTrue(refused.getMessage().contains("gespeicherter Figurenstart"), refused.getMessage());
            assertEntered(first, token, hero, level, ORC_START);
            assertFalse(new Journeys(database).visited(old, level));
            first.logout(token);

            String newToken = later.login(first);
            var newer = create(first, newToken, "Urg", BodyForm.ORC_FEMALE, "mage");
            assertEquals(new HeroStarts.Start(level, NEW_ORC_START, 210d), new HeroStarts(database).load(newer.id()));
            assertEntered(first, newToken, newer, level, NEW_ORC_START);
            first.logout(newToken);
        } finally {
            first.stop();
        }
        var restarted = start(new Accounts(database));
        try {
            var persisted = new HeroStarts(database).load(old);
            assertEquals(new HeroStarts.Start(level, ORC_START, 135d), persisted);
            String token = older.login(restarted);
            assertEquals(level, restarted.roster(token, "enter", Roster.command("", "", old)).level());
            assertEquals(ORC_START, restarted.getWorlds().party(old).point(old));
            assertFalse(new Journeys(database).visited(old, level));
        } finally {
            restarted.stop();
        }
    }

    /**
     * Saved safe locations have priority. Invalid same-level and unvisited different-level saves
     * resolve to the permitted safe point and original birth respectively.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void restoresOnlyAuthorizedAndWalkableSavedPositions() throws Exception {
        var edition = snapshot("initial", null, 1, "Arrival", "Mage", false);
        var database = install(edition);
        var accounts = new Accounts(database);
        var sessions = start(accounts);
        try {
            var startup = AuthoredStartup.load(edition);
            String level = startup.start("orc").key();
            String unvisited = startup.start("human").key();
            var player = account(accounts, "positions");
            String token = player.login(sessions);
            var hero = create(sessions, token, "Gro", BodyForm.ORC_FEMALE, "paladin");
            assertEntered(sessions, token, hero, level, ORC_START);
            sessions.logout(token);

            accounts.getPositions().save(Map.of(hero.id(), new Party.Location(level, SAVED)));
            token = player.login(sessions);
            assertEntered(sessions, token, hero, level, SAVED);
            sessions.logout(token);

            accounts.getPositions().save(Map.of(hero.id(), new Party.Location(level, WATER)));
            token = player.login(sessions);
            assertEntered(sessions, token, hero, level, REVIVE);
            sessions.logout(token);

            accounts.getPositions().save(Map.of(hero.id(), new Party.Location(unvisited, HUMAN_START)));
            token = player.login(sessions);
            assertEntered(sessions, token, hero, level, ORC_START);
            assertFalse(new Journeys(database).visited(hero.id(), unvisited));
        } finally {
            sessions.stop();
        }
    }

    /**
     * A valid package with an override linked to impassable ground is blocked before activation.
     * @throws Exception on test setup or storage failure
     */
    @Test
    void rejectsReleaseWithAClassOverrideOnImpassableTerrain() throws Exception {
        var initial = snapshot("initial", null, 1, "Arrival", "Mage", false);
        var database = install(initial);
        var blocked = snapshot("blocked", initial.edition().fingerprint(), 2, "Arrival", "Blocked", false);
        var invalid = assertThrows(IOException.class, () -> AuthoredStartup.load(blocked));
        assertTrue(invalid.getMessage().contains("Races/Human.json start.byClass"), invalid.getMessage());
        var refused = assertThrows(SQLException.class,
                () -> database.transaction(connection -> WorldReleases.preview(connection, blocked)));
        assertEquals(WorldContentStore.INVALID, refused.getSQLState());
        assertEquals(initial.edition().fingerprint(), database.transaction(WorldContentStore::load).edition().fingerprint());
    }

    /**
     * An already present player does not obstruct the exact start. A live patrol causes a short,
     * bounded wait in the real roster endpoint before a retry can admit the character unchanged.
     * @throws Exception on test setup, storage or patrol fixture failure
     */
    @Test
    void waitsForLiveNpcAndThenRetriesTheSameExactPoint() throws Exception {
        var edition = snapshot("initial", null, 1, "Arrival", "Mage", false);
        var accounts = new Accounts(install(edition));
        var sessions = start(accounts);
        try {
            String level = AuthoredStartup.load(edition).start("human").key();
            String observing = account(accounts, "observer").login(sessions);
            var witness = create(sessions, observing, "Lia", BodyForm.HUMAN_FEMALE, "warrior");
            assertEntered(sessions, observing, witness, level, HUMAN_START);
            String arriving = account(accounts, "arriving").login(sessions);
            var hero = create(sessions, arriving, "Leo", BodyForm.HUMAN_MALE, "mage");
            var party = sessions.getWorlds().party(witness.id());
            var race = accounts.getHeroes().races().stream().filter(type -> type.id().equals("human")).findFirst().orElseThrow();
            assertDoesNotThrow(() -> party.requireAuthoredStart(race, HUMAN_START));
            assertThrowsExactly(IllegalArgumentException.class, () -> party.requireAuthoredStart(race, WATER));

            var patrol = Party.class.getDeclaredField("patrol");
            patrol.setAccessible(true);
            patrol.set(party, patrol.get(withPatrol(level, party)));
            try {
                assertThrows(Party.StartOccupied.class, () -> party.requireAuthoredStart(race, HUMAN_MAGE));
                long before = System.nanoTime();
                assertThrows(Party.StartOccupied.class, () -> enter(sessions, arriving, hero));
                long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before);
                assertTrue(waited >= 450 && waited < 5000, "Waited " + waited + "ms for the occupied start");
                assertNull(accounts.getPositions().load(hero.id()));
                assertFalse(party.present(hero.id()));
                assertFalse(claimed(accounts.getDatabase(), hero.id()));
            } finally {
                patrol.set(party, null);
            }
            assertEntered(sessions, arriving, hero, level, HUMAN_MAGE);
            assertTrue(claimed(accounts.getDatabase(), hero.id()));
        } finally {
            sessions.stop();
        }
    }

    /**
     * @param database test world store
     * @param hero acknowledged character
     * @return whether the first durable visit was claimed
     * @throws SQLException on storage failure
     */
    private static boolean claimed(Database database, UUID hero) throws SQLException {
        return database.transaction(connection -> {
            try (var sql = connection.prepareStatement("SELECT 1 FROM game_world.checkpoint_head WHERE hero_id=?")) {
                sql.setObject(1, hero);
                try (var row = sql.executeQuery()) {
                    return row.next();
                }
            }
        });
    }

    /**
     * Supplies a real simulation patrol before authored NPC placements enter production.
     * @param level stable identity of the test map
     * @param live authored level observed through an ordinary account
     * @return test fixture with a patrol on that level's mage start
     */
    private static Party withPatrol(String level, Party live) {
        var store = new Party.Store() {
            @Override
            public ItemStock load() { return new ItemStock(Map.of(), Map.of(), Map.of()); }

            @Override
            public boolean commit(ItemStock next, UUID owner, String request) { return true; }

            @Override
            public void delete(UUID owner, UUID hero, ItemStock next) {}
        };
        return new Party(Clock.systemUTC(), store, level, live.terrain(), HUMAN_START, HUMAN_MAGE);
    }

    /**
     * @param initial first validated authoring package
     * @return fresh migrated H2 account store
     * @throws SQLException when the initial content cannot be installed
     */
    private Database install(Snapshot initial) throws SQLException {
        var database = new Database(Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", directory.resolve("world").toString()));
        database.migrate();
        boolean inserted = database.transaction(connection -> WorldContentStore.initialize(connection, initial));
        assertTrue(inserted);
        return database;
    }

    /**
     * @param accounts isolated repositories
     * @return running server session directory with the authored writer initialized
     */
    private static Sessions start(Accounts accounts) {
        var sessions = new Sessions(accounts);
        sessions.getWorlds().restartAuthored();
        sessions.getWorlds().start(null);
        return sessions;
    }

    /**
     * @param accounts isolated repositories
     * @param login test principal name
     * @return credentials for an ordinary player
     */
    private static User account(Accounts accounts, String login) {
        var password = Passwords.token();
        accounts.create(login, password, false, false, false);
        return new User(login, password);
    }

    /**
     * @param sessions authenticated server entry point
     * @param token controlling roster token
     * @param name displayed character name
     * @param form explicitly chosen body form and race
     * @param vocation selected published class key
     * @return character acknowledged by the roster endpoint
     */
    private static Hero create(Sessions sessions, String token, String name, BodyForm form, String vocation) {
        var created = sessions.roster(token, "create", Roster.command(name, form.race(), null).choose(vocation).withForm(form));
        return created.heroes().stream().filter(hero -> hero.name().equals(name)).findFirst().orElseThrow();
    }

    /**
     * @param sessions authenticated server entry point
     * @param token controlling roster token
     * @param hero character to admit
     * @return acknowledged roster and active level
     */
    private static Roster enter(Sessions sessions, String token, Hero hero) {
        return sessions.roster(token, "enter", Roster.command("", "", hero.id()));
    }

    /**
     * @param sessions authenticated server entry point
     * @param token controlling roster token
     * @param hero character to admit
     * @param level expected authorized level
     * @param point expected exact position
     */
    private static void assertEntered(Sessions sessions, String token, Hero hero, String level, Point point) {
        var entered = enter(sessions, token, hero);
        assertEquals(hero.id(), entered.selected(), hero.toString());
        assertEquals(level, entered.level(), hero.toString());
        assertEquals(point, sessions.getWorlds().party(hero.id()).point(hero.id()), hero.toString());
    }

    /**
     * @param name isolated authoring and package directory suffix
     * @param base release comparison fingerprint or null for the initial package
     * @param revision authored revision of changed race definitions and world
     * @param orcPoint chosen named standard for new orcs
     * @param magePoint chosen named exception for human mages
     * @param blockFormerOrcStart whether to make the earlier orc start cell impassable
     * @return package with real authored references and one impassable cell
     * @throws IOException on invalid fixture or write failure
     */
    private Snapshot snapshot(String name, String base, long revision, String orcPoint, String magePoint,
                              boolean blockFormerOrcStart) throws IOException {
        var source = directory.resolve("source-" + name);
        write(source, "World.json", 1, revision, object("""
                {"name":{"de":"Wiesenland"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"}
                """));
        write(source, "Balancing/Start.json", 2, 1, object("{\"partyRadius\":30}"));
        write(source, "Terrain/Path.json", 3, 1, object("""
                {"walkable":true,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"FIRM"}
                """));
        write(source, "Terrain/Water.json", 4, 1, object("""
                {"walkable":false,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"WATER"}
                """));
        write(source, "Maps/Shared.json", 5, 1, object("""
                {"size":[32,32],"cellMeters":1,"chunkSize":32,"terrain":"terrain:Path","chunks":["chunk:Ground"]}
                """));
        var chunk = object("{\"origin\":[0,0],\"size\":[32,32]}");
        var cells = chunk.putArray("terrain");
        for (int y = 0; y < SIDE; y++) {
            for (int x = 0; x < SIDE; x++) {
                boolean water = x == 20 && y == 20
                        || blockFormerOrcStart && x == (int) ORC_START.x() && y == (int) ORC_START.y();
                cells.add(water ? "terrain:Water" : "terrain:Path");
            }
        }
        write(source, "Chunks/Ground.json", 6, blockFormerOrcStart ? revision : 1, chunk);
        write(source, "Levels/HumanVillage.json", 7, 1, object("""
                {"name":{"de":"Dorf"},"map":"map:Shared","visibility":"PUBLIC",
                 "points":{"Arrival":{"position":[10.25,12.75],"facing":90},
                           "Mage":{"position":[14.75,12.25],"facing":37},
                           "Blocked":{"position":[20.5,20.5],"facing":180}}}
                """));
        write(source, "Levels/OrcCamp.json", 8, 1, object("""
                {"name":{"de":"Lager"},"map":"map:Shared","visibility":"PUBLIC","reviveAt":"Revive",
                 "points":{"Arrival":{"position":[8.25,14.75],"facing":135},
                           "NewArrival":{"position":[15.75,14.25],"facing":210},
                           "Revive":{"position":[9.25,18.75],"facing":15}}}
                """));
        write(source, "Races/Human.json", 9, magePoint.equals("Mage") ? 1 : revision, object("""
                {"name":{"de":"Mensch"},"start":{"default":"level:HumanVillage#Arrival",
                 "byClass":{"class:mage":"level:HumanVillage#%s"}}}
                """.formatted(magePoint)));
        write(source, "Races/Orc.json", 10, orcPoint.equals("Arrival") ? 1 : 2, object("""
                {"name":{"de":"Ork"},"start":{"default":"level:OrcCamp#%s"}}
                """.formatted(orcPoint)));
        write(source, "Classes/mage.json", 11, 1, object("{\"name\":{\"de\":\"Magier\"}}"));
        var output = directory.resolve("package-" + name);
        ContentPackage.export(source, output, base, Set.of(), Map.of());
        return ContentPackage.snapshot(output, Map.of());
    }

    /**
     * @param data metadata-free fixture fields
     * @return parsed JSON object
     * @throws IOException on invalid fixture JSON
     */
    private static ObjectNode object(String data) throws IOException {
        return (ObjectNode) JSON.readTree(data);
    }

    /**
     * @param source fixture root
     * @param relative definition path
     * @param key stable UUID suffix
     * @param revision authored definition revision
     * @param data definition fields
     * @throws IOException on write failure
     */
    private static void write(Path source, String relative, long key, long revision, ObjectNode data) throws IOException {
        var file = source.resolve(relative);
        Files.createDirectories(file.getParent());
        data.put("format", 1).put("id", new UUID(0xa119300000004000L, Long.MIN_VALUE | key).toString())
                .put("revision", revision);
        JSON.writeValue(file.toFile(), data);
    }

    /**
     * @param name ordinary test login
     * @param password generated credential for this local run
     */
    private record User(String name, String password) {
        /**
         * @param sessions current server session directory, including after restart
         * @return fresh controlling token
         */
        String login(Sessions sessions) { return sessions.login(name, password, false).token(); }
    }
}
