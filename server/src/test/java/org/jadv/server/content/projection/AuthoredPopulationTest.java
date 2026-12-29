package org.jadv.server.content.projection;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage.Snapshot;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.content.level.AuthoredArea;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies the actual bundled inhabitants, their private projections, and their lifetime in the live directory. */
@Tag("JADV-173")
@Tag("JADV-184")
final class AuthoredPopulationTest {
    /** Controlled level-derived draws used only by the isolated integration game. */
    private static final long SEED = 753173L;
    /** Total physical residents in either bundled starting settlement. */
    private static final int EXPECTED_POPULATION = 34;
    /** Stored authoring tree shipped with the game. */
    private static final Path BUNDLED = Path.of("..", "content", "JAdventure");
    /** Unique roles of the protected fixed services in both settlements. */
    private static final Set<String> SERVICES = Set.of("MERCHANT", "COOK", "STEWARD", "WOODWORKER", "STOREKEEPER", "CARETAKER");

    /** Independent sample package and H2 realm. */
    @TempDir
    Path directory;

    /**
     * Both ordinary account visits activate the shipped maps and all of their authored placements.
     * @throws Exception on loading, projection or storage failure
     */
    @Test @Tag("JADV-189")
    void materializesBothBundledSettlementsWithSeededLevelsAndSafeSpacedHomes() throws Exception {
        var sample = exportSample();
        assertEquals(300000/Party.STEP_MILLIS,AuthoredStartup.load(sample.snapshot).spawnDemand().lookbackSteps());
        var database = install(sample.snapshot);
        try (var game = start(database, 500000)) {
            var human = game.enter("population-human", "Lia", "human");
            var orc = game.enter("population-orc", "Rok", "orc");
            var first = checkPopulation(game, human, sample, "Humans", "human");
            var second = checkPopulation(game, orc, sample, "Orcs", "orc");
            var identities = new HashSet<UUID>();
            for (var body : first) assertTrue(identities.add(body.incarnation()), body.toString());
            for (var body : second) assertTrue(identities.add(body.incarnation()), body.toString());
            assertEquals(2 * EXPECTED_POPULATION, identities.size());
        }
    }

    /**
     * Visiting the still loaded map retains damaged bodies. Idle retirement and restart recreate the population.
     * @throws Exception on loading, simulation fixture or storage failure
     */
    @Test @Tag("JADV-189")
    void shortEmptyVisitRetainsDamageButRetirementAndRestartCreateFreshIncarnations() throws Exception {
        var sample = exportSample();
        var database = install(sample.snapshot);
        var first = start(database, 500000);
        Player hunter;
        Map<Placement, Population.Resident> reopened;
        try (first) {
            hunter = first.enter("population-lifetime", "Nia", "human");
            var originalArea = first.sessions.getWorlds().area(hunter.hero);
            var party = originalArea.party();
            var started = index(party.inhabitants());
            var rabbit = party.inhabitants().stream().filter(body -> body.blueprint().equals(blueprint(sample.project, "Hare")))
                    .findFirst().orElseThrow();
            var rabbitKey = placement(rabbit);
            var injured = book(party, rabbit.position());
            int loss = Math.max(1, injured.amount("Leben") / 2);
            injured.adjust("Leben", -loss, first.clock.millis());
            var damaged = index(party.inhabitants()).get(rabbitKey);
            assertTrue(damaged.alive());
            assertTrue(damaged.life() < rabbit.life());

            first.sessions.logout(hunter.token);
            first.advance(12000);
            assertTrue(first.sessions.getWorlds().owns(originalArea));
            hunter = first.reenter(hunter);
            assertSame(party, first.sessions.getWorlds().party(hunter.hero));
            var retained = index(party.inhabitants());
            assertEquals(incarnations(started), incarnations(retained));
            assertEquals(damaged.life(), retained.get(rabbitKey).life());
            assertEquals(rabbit.level(), retained.get(rabbitKey).level());

            var dying = book(party, retained.get(rabbitKey).position());
            dying.adjust("Leben", -dying.amount("Leben"), first.clock.millis());
            first.advance(Party.STEP_MILLIS);
            var defeated = index(party.inhabitants()).get(rabbitKey);
            assertFalse(defeated.alive());
            assertEquals(rabbit.incarnation(), defeated.incarnation());
            first.sessions.logout(hunter.token);
            first.advance(59999);
            assertTrue(first.sessions.getWorlds().owns(originalArea));
            first.advance(1);
            assertFalse(first.sessions.getWorlds().owns(originalArea));
            assertTrue(first.sessions.getWorlds().levels().isEmpty());
            assertTrue(party.inhabitants().isEmpty());
            assertFalse(party.populationDue());
            hunter = first.reenter(hunter);
            var reopenedArea = first.sessions.getWorlds().area(hunter.hero);
            assertNotSame(party, reopenedArea.party());
            assertNotEquals(originalArea.activation().generation(), reopenedArea.activation().generation());
            reopened = index(reopenedArea.party().inhabitants());
            assertFresh(started, reopened);
            var freshRabbit = reopened.get(rabbitKey);
            assertEquals(book(reopenedArea.party(), freshRabbit.position()).maximum("Leben"), freshRabbit.life());
            assertFalse(reopenedArea.party().populationDue());
            first.advance(1000);
            assertEquals(incarnations(reopened), incarnations(index(reopenedArea.party().inhabitants())));
            var beforeRestart=book(reopenedArea.party(),freshRabbit.position());
            beforeRestart.adjust("Leben",-beforeRestart.amount("Leben"),first.clock.millis());
            first.advance(Party.STEP_MILLIS);
            assertFalse(index(reopenedArea.party().inhabitants()).get(rabbitKey).alive());
            assertFalse(reopenedArea.party().populationDue());
        }
        try (var restarted = start(database, first.clock.millis())) {
            var recovered = restarted.reenter(hunter);
            var nextGeneration = index(restarted.sessions.getWorlds().party(recovered.hero).inhabitants());
            assertFresh(reopened, nextGeneration);
        }
    }

    /**
     * @param game ordinary account game
     * @param player admitted observer
     * @param sample bundled authored definitions
     * @param directoryPath race-owned authoring directory name
     * @param race catalogue identifier
     * @return physical inhabitants prior to the first live motion turn
     */
    private static List<Population.Resident> checkPopulation(World game, Player player, Sample sample,
                                                             String directoryPath, String race) {
        var area = game.sessions.getWorlds().area(player.hero);
        var party = area.party();
        var residents = party.inhabitants();
        assertEquals(EXPECTED_POPULATION, residents.size(), race);
        assertNull(party.dragonId());
        assertEquals(EXPECTED_POPULATION, index(residents).size());
        var serviceRoles = residents.stream().filter(Population.Resident::protectedBody).map(Population.Resident::role).toList();
        assertEquals(6, serviceRoles.size());
        assertEquals(SERVICES, Set.copyOf(serviceRoles));
        var animals = residents.stream().filter(body -> !body.protectedBody()).toList();
        assertAnimal(animals, blueprint(sample.project, "Hare"), "hare", 15, Set.of(1, 2));
        assertAnimal(animals, blueprint(sample.project, "Rat"), "rat", 6, Set.of(1));
        assertAnimal(animals, blueprint(sample.project, "Wolf"), "wolf", 5, Set.of(3, 4));
        assertAnimal(animals, blueprint(sample.project, "Alpha"), "alpha", 2, Set.of(5));

        var definition = sample.project.resolve(WorldProject.Kind.LEVELS, "level:" + directoryPath + "/StartingVillage").definition();
        var authored = sample.graph.effective(definition.id()).values();
        var zones = new LinkedHashMap<String, AuthoredArea>();
        for (var zone : authored.path("areas")) zones.put(zone.path("key").asText(), AuthoredArea.read(zone));
        var slots = new LinkedHashMap<Placement, Population.Slot>();
        for (var slot : area.content().population()) slots.put(new Placement(slot.placement(), slot.slot()), slot);
        assertEquals(EXPECTED_POPULATION, slots.size());
        for (var body : residents) {
            var slot = slots.get(placement(body));
            assertEquals(slot.kind().blueprint(), body.blueprint());
            assertEquals(slot.home(), body.home());
            assertEquals(body.home(), body.position());
            assertTrue(Navigation.supportsPlacement(party.terrain(), body.position(), body.footprint()), body.toString());
            if (slot.confinement() != null) assertTrue(slot.confinement().permits(body.home(), body.home(), body.footprint()));
            assertTrue(body.alive());
            if (body.protectedBody()) assertTrue(area.content().protectedAt(body.home()), body.toString());
            else assertTrue(zones.get(body.placement()).contains(body.home()), body.toString());
        }
        for (int first = 0; first < residents.size(); first++) {
            var left = residents.get(first);
            for (int second = first + 1; second < residents.size(); second++) {
                var right = residents.get(second);
                double minimum = left.footprint() + right.footprint();
                if (left.placement().equals(right.placement())) minimum = Math.max(minimum, slots.get(placement(left)).spacing());
                assertTrue(distance(left.home(), right.home()) + 1e-8 >= minimum, left + " and " + right);
            }
        }
        for (var slot:slots.values()) if (slot.kind().protectedBody()) {
            assertNull(slot.huntingArea());
        } else {
            assertTrue(slot.huntingArea().test(slot.home()));
            assertFalse(slot.huntingArea().test(new Point(0.5,0.5)));
            if (Set.of("WOLF","ALPHA").contains(slot.kind().role())) assertNull(slot.confinement());
        }
        var visible = party.view(player.hero).actors();
        assertTrue(visible.size() < EXPECTED_POPULATION + 1, "A visitor projection is not an authoritative population count");
        assertTrue(visible.stream().noneMatch(actor -> actor.name().equals("Alphawolf")));
        return residents;
    }

    /**
     * @param animals physical beasts in the loaded settlement
     * @param blueprint stable authored definition identity
     * @param family non-localized appearance family of the effective role
     * @param count expected number of actual bodies
     * @param expectedLevels all levels exercised by the controlled draw
     */
    private static void assertAnimal(List<Population.Resident> animals, UUID blueprint, String family, int count,
                                     Set<Integer> expectedLevels) {
        var species = animals.stream().filter(body -> body.blueprint().equals(blueprint)).toList();
        assertEquals(count, species.size(), blueprint.toString());
        assertEquals(Set.of(family), species.stream().map(Population.Resident::species).collect(Collectors.toSet()));
        assertEquals(expectedLevels, species.stream().map(Population.Resident::level).collect(Collectors.toSet()));
    }

    /**
     * @param project bundled authored definitions
     * @param name sample blueprint path stem
     * @return stable authored identity shared by differently placed examples
     */
    private static UUID blueprint(WorldProject project, String name) {
        return project.resolve(WorldProject.Kind.NPCS, "npc:Settlements/" + name).definition().id();
    }

    /**
     * @param party currently loaded simulation
     * @param point unique position of the selected resident
     * @return resources of the actual body for deterministic injury setup
     * @throws ReflectiveOperationException if the fixture changes
     */
    private static Abilities book(Party party, Point point) throws ReflectiveOperationException {
        var actors = Party.class.getDeclaredField("residents");
        actors.setAccessible(true);
        var type = Class.forName("de.jadventure.world.combat.Body");
        var position = type.getDeclaredField("position");
        var resources = type.getDeclaredField("book");
        position.setAccessible(true);
        resources.setAccessible(true);
        for (Object actor : (List<?>) actors.get(party)) {
            if (point.equals(position.get(actor))) return (Abilities) resources.get(actor);
        }
        throw new AssertionError("Resident missing at " + point);
    }

    /**
     * @param before prior loaded generation indexed by stable authored keys
     * @param after independently initialized generation of the same level
     */
    private static void assertFresh(Map<Placement, Population.Resident> before, Map<Placement, Population.Resident> after) {
        assertEquals(EXPECTED_POPULATION, after.size());
        assertEquals(before.keySet(), after.keySet());
        assertTrue(java.util.Collections.disjoint(incarnations(before), incarnations(after)));
        for (var key : before.keySet()) {
            var old = before.get(key);
            var fresh = after.get(key);
            assertEquals(old.blueprint(), fresh.blueprint());
            assertEquals(old.home(), fresh.home());
            assertTrue(fresh.alive());
        }
        assertEquals(SERVICES, after.values().stream().filter(Population.Resident::protectedBody)
                .map(Population.Resident::role).collect(Collectors.toSet()));
    }

    /**
     * @param population authoritative rows from one activation
     * @return resident set keyed by placement and slot independently of incarnation
     */
    private static Map<Placement, Population.Resident> index(List<Population.Resident> population) {
        return population.stream().collect(Collectors.toMap(AuthoredPopulationTest::placement, body -> body));
    }

    /**
     * @param population authoritative rows from one activation
     * @return current actor identities
     */
    private static Set<UUID> incarnations(Map<Placement, Population.Resident> population) {
        return population.values().stream().map(Population.Resident::incarnation).collect(Collectors.toSet());
    }

    /**
     * @param body physical inhabitant
     * @return stable placement and slot
     */
    private static Placement placement(Population.Resident body) { return new Placement(body.placement(), body.slot()); }

    /**
     * @param from first inhabitant
     * @param to second inhabitant
     * @return horizontal separation in metres
     */
    private static double distance(Point from, Point to) { return Math.hypot(to.x() - from.x(), to.y() - from.y()); }

    /**
     * @return checked package and its effective authoring source
     * @throws IOException on invalid bundled files or package creation failure
     */
    private Sample exportSample() throws IOException {
        var output = directory.resolve("bundle");
        ContentPackage.export(BUNDLED, output, null, Set.of(), Map.of());
        var snapshot = ContentPackage.snapshot(output, Map.of());
        var project = WorldProject.fromDefinitions(snapshot.edition().definitions());
        return new Sample(snapshot, project, ContentGraph.check(project));
    }

    /**
     * @param snapshot bundled scenario package
     * @return independent migrated H2 store
     * @throws SQLException on storage failure
     */
    private Database install(Snapshot snapshot) throws SQLException {
        var database = new Database(Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_IDLE_SECONDS", "60",
                "JADV_DB_PATH", directory.resolve("world").toString()));
        database.migrate();
        boolean inserted = database.transaction(connection -> WorldContentStore.initialize(connection, snapshot));
        assertTrue(inserted);
        return database;
    }

    /**
     * @param database authoritative account and content store
     * @param millis controlled wall-clock origin
     * @return running server references and test clock
     */
    private static World start(Database database, long millis) {
        var accounts = new Accounts(database);
        var clock = new VisitClock(millis);
        var sessions = new Sessions(accounts, clock, accounts.getPossessions()::receipt, () -> clock.millis() * 1000000L);
        sessions.getWorlds().populationSeed(SEED);
        sessions.getWorlds().restartAuthored();
        sessions.getWorlds().start(null);
        return new World(accounts, clock, sessions);
    }

    /**
     * @param snapshot exact authored package stored in H2
     * @param project bundled definition identities
     * @param graph resolved local placement definitions
     */
    private record Sample(Snapshot snapshot, WorldProject project, ContentGraph graph) {}

    /**
     * @param key stable authored placement within its level
     * @param number slot for one body within that placement
     */
    private record Placement(String key, int number) {}

    /**
     * @param login ordinary account login
     * @param password generated temporary credential
     * @param token current control permit
     * @param hero durable character identity
     */
    private record Player(String login, String password, String token, UUID hero) {}

    /**
     * @param accounts isolated account repositories
     * @param clock controlled idle deadlines
     * @param sessions active ordinary account endpoint
     */
    private record World(Accounts accounts, VisitClock clock, Sessions sessions) implements AutoCloseable {
        /**
         * @param login ordinary test account
         * @param name displayed character name
         * @param race chosen playable race
         * @return new account admitted to the corresponding bundled area
         */
        Player enter(String login, String name, String race) {
            String password = Passwords.token();
            accounts.create(login, password, false, false, false);
            String token = sessions.login(login, password, false).token();
            var hero = sessions.roster(token, "create", Roster.command(name, race, null).choose("warrior")).heroes().getFirst();
            sessions.roster(token, "enter", Roster.command("", "", hero.id()));
            return new Player(login, password, token, hero.id());
        }

        /**
         * @param player previous or disconnected ordinary visitor
         * @return reentered character with freshly authenticated control
         */
        Player reenter(Player player) {
            String token = sessions.login(player.login, player.password, false).token();
            sessions.roster(token, "enter", Roster.command("", "", player.hero));
            return new Player(player.login, player.password, token, player.hero);
        }

        /**
         * @param millis elapsed wall-clock interval before the next simulation turn and idle check
         */
        void advance(long millis) {
            clock.advance(millis);
            sessions.tick();
        }

        @Override public void close() { sessions.stop(); }
    }
}
