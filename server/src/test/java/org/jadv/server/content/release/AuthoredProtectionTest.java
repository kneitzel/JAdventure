package org.jadv.server.content.release;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.combat.model.Revival;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage.Snapshot;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.HeroStarts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests saved recovery in a visited authored level and protection validation in the release path. */
@Tag("JADV-172")
@Tag("JADV-184")
final class AuthoredProtectionTest {
    /** Writer for only the synthetic definitions in each isolated database test. */
    private static final ObjectMapper JSON = new ObjectMapper();
    /** A public named arrival outside the Orc settlement. */
    private static final Point ORC_ROAD = new Point(24.25, 14.75);
    /** Exact named revival in the Orc settlement. */
    private static final Point ORC_REVIVAL = new Point(11.25, 18.75);
    /** Human native revival kept distinct from the current Orc area. */
    private static final Point HUMAN_REVIVAL = new Point(9.25, 19.75);

    /** Independent source, archive and account database for each test. */
    @TempDir
    Path directory;

    /**
     * A Human who legitimately visited the Orc area dies and recovers at its own named point.
     * The ordinary revival endpoint atomically preserves the current level and last visit.
     * @throws Exception on fixture, storage or account admission failure
     */
    @Test
    void humanRecoversAtTheOrcRevivalPointAndKeepsTheCurrentArea() throws Exception {
        var snapshot = snapshot(Scenario.BASE, null);
        var database = install(snapshot);
        var accounts = new Accounts(database);
        var clock = new VisitClock(100000);
        var sessions = start(accounts, clock);
        try {
            var authored = AuthoredStartup.load(snapshot);
            String nativeArea = authored.start("human").key();
            String visitedArea = authored.start("orc").key();
            String password = Passwords.token();
            accounts.create("visitor", password, false, false, false);
            String token = sessions.login("visitor", password, false).token();
            var hero = sessions.roster(token, "create", Roster.command("Lea", "human", null)
                    .choose("warrior").withForm(BodyForm.HUMAN_FEMALE)).heroes().getFirst();
            var enter = Roster.command("", "", hero.id());
            assertEquals(nativeArea, sessions.roster(token, "enter", enter).level());
            sessions.logout(token);

            var destination = new Party.Location(visitedArea, ORC_ROAD);
            // Supply a confirmed offline journey receipt before the own-entry portal exists.
            assertEquals(destination, accounts.getJourneys().book(hero.id(), UUID.randomUUID(), nativeArea,
                    destination, 0, clock.millis()).to());
            assertTrue(accounts.getJourneys().visited(hero.id(), visitedArea));
            token = sessions.login("visitor", password, false).token();
            assertEquals(visitedArea, sessions.roster(token, "enter", enter).level());
            var party = sessions.getWorlds().party(hero.id());
            assertEquals(ORC_ROAD, party.point(hero.id()));
            var stay = sessions.getWorlds().stay(hero.id());
            String arrival = sessions.getWorlds().arrival(hero.id());

            var book = party.abilities(hero.id());
            book.adjust("Leben", -book.amount("Leben"), clock.millis());
            party.tick();
            assertFalse(party.living(hero.id()));
            sessions.getWorlds().settle(hero.id());
            assertEquals(Revival.Phase.DEAD, book.life().phase());
            assertTrue(party.choices(hero.id()).stream().noneMatch(choice -> choice.route() == Revival.Route.POINT));
            clock.advance(10000);
            var offer = party.choices(hero.id()).stream().filter(choice -> choice.route() == Revival.Route.POINT)
                    .findFirst().orElseThrow();
            assertEquals(ORC_REVIVAL, offer.point());
            assertNotEquals(HUMAN_REVIVAL, offer.point());
            var response = sessions.belongings(token,
                    Wizard.data("action", "revive", "choice", offer.id().toString(), "reference", ""));
            assertEquals("revived", response.getFieldsOrThrow("decision").getStringValue());
            assertTrue(party.living(hero.id()));
            var revived = new Party.Location(visitedArea, ORC_REVIVAL);
            assertEquals(revived, sessions.getWorlds().location(hero.id()));
            assertEquals(revived, accounts.getPositions().load(hero.id()));
            assertSame(party, sessions.getWorlds().party(hero.id()));
            assertEquals(stay, sessions.getWorlds().stay(hero.id()));
            assertEquals(arrival, sessions.getWorlds().arrival(hero.id()));
            assertEquals(nativeArea, new HeroStarts(database).load(hero.id()).level());
        } finally {
            sessions.stop();
        }
    }

    /**
     * Import and release validation reject an absent recovery point and a birth outside protection.
     * @throws Exception on fixture or storage failure
     */
    @Test
    void refusesMissingRevivalAndBirthOutsideProtectionBeforeActivating() throws Exception {
        var initial = snapshot(Scenario.BASE, null);
        var database = install(initial);
        for (var scenario : Set.of(Scenario.NO_REVIVAL, Scenario.UNPROTECTED_BIRTH)) {
            var candidate = snapshot(scenario, initial.edition().fingerprint());
            var invalid = assertThrows(IOException.class, () -> check(candidate));
            assertTrue(invalid.getMessage().contains("Orc"), invalid.getMessage());
            var refused = assertThrows(SQLException.class,
                    () -> database.transaction(connection -> WorldReleases.preview(connection, candidate)));
            assertEquals(WorldContentStore.INVALID, refused.getSQLState());
            assertTrue(refused.getMessage().contains("Orc"), refused.getMessage());
        }
        assertEquals(initial.edition().fingerprint(), database.transaction(WorldContentStore::load).edition().fingerprint());
    }

    /**
     * A qualifying enemy near a portal arrival requires an explicit exception on that exit.
     * @throws Exception on fixture or storage failure
     */
    @Test
    void needsExplicitDangerousArrivalExceptionToPreviewTheRelease() throws Exception {
        var initial = snapshot(Scenario.BASE, null);
        var database = install(initial);
        String base = initial.edition().fingerprint();
        var dangerous = snapshot(Scenario.DANGEROUS, base);
        var refused = assertThrows(SQLException.class,
                () -> database.transaction(connection -> WorldReleases.preview(connection, dangerous)));
        assertEquals(WorldContentStore.INVALID, refused.getSQLState());
        assertTrue(refused.getMessage().contains("Road"), refused.getMessage());
        var excepted = snapshot(Scenario.ACCEPTED_DANGER, base);
        check(excepted);
        var preview = database.transaction(connection -> WorldReleases.preview(connection, excepted));
        assertEquals(base, preview.base());
        assertFalse(preview.plan().groups().isEmpty());
        assertEquals(base, database.transaction(WorldContentStore::load).edition().fingerprint());
    }

    /**
     * @param candidate complete authored package
     * @throws IOException when the normal import checks refuse the candidate
     */
    private static void check(Snapshot candidate) throws IOException {
        WorldContentImport.checkPlayable(WorldProject.fromDefinitions(candidate.edition().definitions()));
    }

    /**
     * @param snapshot approved initial edition
     * @return migrated H2 account and release store
     * @throws SQLException on storage failure
     */
    private Database install(Snapshot snapshot) throws SQLException {
        var database = new Database(Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", directory.resolve("world").toString()));
        database.migrate();
        boolean inserted = database.transaction(connection -> WorldContentStore.initialize(connection, snapshot));
        assertTrue(inserted);
        return database;
    }

    /**
     * @param accounts isolated repositories
     * @param clock controlled wall time for recovery deadlines
     * @return sessions using the same restart admission as the authored game server
     */
    private static Sessions start(Accounts accounts, Clock clock) {
        var sessions = new Sessions(accounts, clock);
        sessions.getWorlds().restartAuthored();
        sessions.getWorlds().start(null);
        return sessions;
    }

    /**
     * @param scenario precise authoring modification on top of the protected baseline
     * @param base current release fingerprint or null for initial import
     * @return checked package with protected symmetric levels and a named public exit
     * @throws IOException on invalid fixture or write failure
     */
    private Snapshot snapshot(Scenario scenario, String base) throws IOException {
        var source = directory.resolve("source-" + scenario.name());
        int revision = scenario == Scenario.BASE ? 1 : 2;
        write(source, "World.json", 1, revision, object("""
                {"name":{"de":"Wiesenland"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"}
                """));
        write(source, "Balancing/Start.json", 2, 1, object("{\"partyRadius\":30}"));
        write(source, "Terrain/Path.json", 3, 1, object("""
                {"walkable":true,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"FIRM"}
                """));
        write(source, "Maps/Shared.json", 4, 1, object("""
                {"size":[32,32],"cellMeters":1,"terrain":"terrain:Path"}
                """));
        var human = object("""
                {"name":{"de":"Dorf"},"map":"map:Shared","visibility":"PUBLIC",
                 "safeArea":{"rect":[4,8,16,24]},"reviveAt":"Revival",
                 "points":{"Arrival":{"position":[12.25,14.75]},"Revival":{"position":[9.25,19.75]}},
                 "exits":[{"rect":[24,11,26,13],"to":"level:OrcCamp#Road","trigger":"OWN_ENTRY"}]}
                """);
        if (scenario == Scenario.ACCEPTED_DANGER) ((ObjectNode) human.path("exits").get(0)).put("allowDangerousArrival", true);
        write(source, "Levels/HumanVillage.json", 5, scenario == Scenario.ACCEPTED_DANGER ? revision : 1, human);
        var orc = object("""
                {"name":{"de":"Lager"},"map":"map:Shared","visibility":"PUBLIC",
                 "safeArea":{"rect":[4,8,16,24]},"reviveAt":"Revival",
                 "points":{"Arrival":{"position":[12.25,14.75]},"Birth":{"position":[8.25,14.75]},
                           "Revival":{"position":[11.25,18.75]},"Road":{"position":[24.25,14.75]}}}
                """);
        if (scenario == Scenario.NO_REVIVAL) orc.remove("reviveAt");
        if (scenario == Scenario.UNPROTECTED_BIRTH) ((ObjectNode) orc.path("safeArea")).putArray("rect").add(10).add(8).add(16).add(24);
        if (scenario == Scenario.DANGEROUS || scenario == Scenario.ACCEPTED_DANGER) {
            orc.putArray("areas").add(object("""
                    {"key":"wolves","npc":"npc:Wolf","center":[29,19],"radius":1,"count":1,"confined":true,
                     "levels":[1],"respawn":{"dynamic":false,"seconds":30}}
                    """));
            write(source, "NPCs/Wolf.json", 9, 1, object("""
                    {"name":{"de":"Wolf"},"role":"WOLF","aggro":"PROXIMITY","radius":3,"roam":1,"chase":6,"range":2}
                    """));
        }
        write(source, "Levels/OrcCamp.json", 6, revision, orc);
        write(source, "Races/Human.json", 7, 1, object("""
                {"name":{"de":"Mensch"},"start":{"default":"level:HumanVillage#Arrival"}}
                """));
        write(source, "Races/Orc.json", 8, 1, object("""
                {"name":{"de":"Ork"},"start":{"default":"level:OrcCamp#Birth"}}
                """));
        var output = directory.resolve("package-" + scenario.name());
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
    private static void write(Path source, String relative, long key, int revision, ObjectNode data) throws IOException {
        var file = source.resolve(relative);
        Files.createDirectories(file.getParent());
        data.put("format", 1).put("id", new UUID(0xa119400000004000L, Long.MIN_VALUE | key).toString())
                .put("revision", revision);
        JSON.writeValue(file.toFile(), data);
    }

    /** Mutations affecting protection, revivals and danger at an authored arrival. */
    private enum Scenario { BASE, NO_REVIVAL, UNPROTECTED_BIRTH, DANGEROUS, ACCEPTED_DANGER }
}
