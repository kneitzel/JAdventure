package org.jadv.server.session.facade;

import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.release.WorldContentStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Actual bundled hares and an independently admitted namesake share one ordinary release. */
@Tag("JADV-174")
final class AnimalSelectionTest {
    /** Disposable authority database and checked content package. */
    @TempDir
    Path directory;

    /** Distinct ordinary selection references resolve both bundled animals independently.
     * @throws Exception if packaging, an ordinary session or retained evidence fails */
    @Test
    void distinguishesTwoBundledHaresAndAPlayerNamedHase() throws Exception {
        var sample = BundledWorldFixture.snapshot(directory.resolve("bundle"));
        var database = new Database(Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", directory.resolve("world").toString()));
        database.migrate();
        boolean inserted = database.transaction(connection -> WorldContentStore.initialize(connection, sample));
        assertTrue(inserted);
        var accounts = new Accounts(database);
        var sessions = new Sessions(accounts, new VisitClock(600000));
        try {
            sessions.getWorlds().populationSeed(753173L);
            sessions.getWorlds().restartAuthored();
            sessions.getWorlds().start(null);
            var viewer = enter(sessions, accounts, "namesake-viewer", "Asta");
            var person = enter(sessions, accounts, "namesake-player", "Hase");
            assertFalse(sessions.privileged(viewer.token));
            assertFalse(sessions.privileged(person.token));
            var party = sessions.getWorlds().party(viewer.roster.selected());
            assertEquals(party, sessions.getWorlds().party(person.roster.selected()));

            var together = observeTogether(sessions, party, viewer, person);
            var namesakes = together.actors;
            assertEquals(3L, namesakes.stream().map(Actor::key).distinct().count());
            assertEquals(3L, namesakes.stream().map(Actor::reference).distinct().count());
            assertTrue(namesakes.stream().allMatch(row -> row.reference() > 0));
            var human = namesakes.stream().filter(row -> row.animal() == null).findFirst().orElseThrow();
            assertNotNull(human.form());
            assertFalse(human.harmfulTarget());
            assertEquals(2L, namesakes.stream().filter(row -> row.animal() == AnimalAppearance.HARE).count());

            for (var hare : namesakes) {
                if (hare.animal() != AnimalAppearance.HARE) continue;
                assertTrue(hare.harmfulTarget());
                assertNull(hare.form());
                assertNotNull(hare.inspection());
                assertTrue(hare.inspection().level() >= 1 && hare.inspection().level() <= 2);
                String reference = Long.toString(hare.reference());
                var detail = sessions.belongings(viewer.token, Wizard.data("action", "battle", "reference", reference));
                assertEquals(reference, Wizard.text(detail, "reference"));
                assertTrue(Wizard.text(detail, "target").contains("Hase"));
                assertTrue(Wizard.text(detail, "target").contains("Stufe " + hare.inspection().level()));
            }
            writeEvidence(together);
        } finally {
            sessions.stop();
        }
    }

    /** Create and admit a standard ordinary account.
     * @param sessions active local authority
     * @param accounts test account repository
     * @param login distinct fixture login
     * @param name displayed character name
     * @return authenticated token and admission roster */
    private static Entry enter(Sessions sessions, Accounts accounts, String login, String name) {
        String password = Passwords.token();
        accounts.create(login, password, false, false, false);
        String token = sessions.login(login, password, false).token();
        var hero = sessions.roster(token, "create", Roster.command(name, "human", null)
                .choose("warrior")).heroes().getFirst();
        return new Entry(token, sessions.roster(token, "enter", Roster.command("", "", hero.id())));
    }

    /** Find a naturally unobstructed view of a pair of existing hares and their player namesake.
     * @param sessions active local authority
     * @param party actual bundled starting area
     * @param viewer observing participant
     * @param person independently admitted character named Hase
     * @return personally released namesakes and their ordinary binary response
     * @throws Exception if the ordinary response cannot be delivered or read */
    private static Sample observeTogether(Sessions sessions, Party party, Entry viewer, Entry person) throws Exception {
        var hares = party.inhabitants().stream().filter(row -> row.species().equals("hare"))
                .map(Population.Resident::position).toList();
        var pairs = new ArrayList<Pair>();
        for (int first = 0; first < hares.size(); first++) {
            for (int second = first + 1; second < hares.size(); second++) {
                pairs.add(new Pair(hares.get(first), hares.get(second)));
            }
        }
        pairs.sort(Comparator.comparingDouble(Pair::distance));
        for (var pair : pairs) {
            double midX = (pair.first.x() + pair.second.x()) / 2;
            double midY = (pair.first.y() + pair.second.y()) / 2;
            for (int step = 0; step < 16; step++) {
                double angle = step * Math.PI / 8;
                var eye = new Point(midX + 3.2 * Math.cos(angle), midY + 3.2 * Math.sin(angle));
                var namesake = new Point(eye.x() + 1.6 * Math.cos(angle + Math.PI / 2),
                        eye.y() + 1.6 * Math.sin(angle + Math.PI / 2));
                if (!land(party, viewer, eye) || !land(party, person, namesake)) continue;
                var sender = new Updates();
                var reply = sessions.play(viewer.token, AccountPacket.command(1, "frame", "", "", "", ""), sender);
                var bytes = AccountPacket.command(1, "frame", "", "", "", "").withRoster(viewer.roster)
                        .withPlay(reply).encode();
                var receiver = new Updates();
                var frame = receiver.apply(AccountPacket.decode(bytes, true).play());
                assertNotNull(frame);
                var visible = frame.actors().stream().filter(row -> row.name().equals("Hase")).toList();
                var humanoid = visible.stream().filter(row -> row.animal() == null && row.form() != null).toList();
                var animals = visible.stream().filter(row -> row.animal() == AnimalAppearance.HARE).toList();
                if (humanoid.size() == 1 && animals.size() >= 2) {
                    var selected = List.of(animals.get(0), animals.get(1), humanoid.getFirst());
                    return new Sample(selected, bytes);
                }
            }
        }
        throw new AssertionError("Two bundled hares and their player namesake must share one ordinary view");
    }

    /** Position an ordinary player for a repeatable line-of-sight fixture.
     * @param party actual bundled starting area
     * @param player already admitted participant
     * @param point candidate observation position
     * @return whether the site is navigable and unoccupied */
    private static boolean land(Party party, Entry player, Point point) {
        if (!Navigation.supportsPlacement(party.terrain(), point, Game.PLAYER_RADIUS)) return false;
        try {
            party.intervene("teleport", player.roster.selected().toString(), point, "", change -> {});
            return true;
        } catch (IllegalArgumentException blocked) {
            return false;
        }
    }

    /** Retain the ordinary account response and personal observation keys for the native proof.
     * @param sample personally released namesakes and wire response
     * @throws java.io.IOException if the evidence directory or files cannot be written */
    private static void writeEvidence(Sample sample) throws java.io.IOException {
        var destination = System.getProperty("jadventure.selection.proof", "");
        if (destination.isBlank()) return;
        var output = Files.createDirectories(Path.of(destination));
        Files.write(output.resolve("namesakes.packet"), sample.packet);
        Files.write(output.resolve("namesakes.selection"), sample.actors.stream().map(Actor::key).toList());
        System.out.printf("ANIMAL_SELECTION_H2 %s%n", sample.actors.stream().map(Actor::key).toList());
    }

    /** @param token authenticated ordinary session key
     * @param roster admitted character roster */
    private record Entry(String token, Roster roster) {}
    /** @param actors authorised namesakes in proof order
     * @param packet ordinary binary view without authentication credentials */
    private record Sample(List<Actor> actors, byte[] packet) {}
    /** @param first actual location of the first hare
     * @param second actual location of the second hare */
    private record Pair(Point first, Point second) {
        /** @return centre distance in metres */
        private double distance() { return Math.hypot(first.x() - second.x(), first.y() - second.y()); }
    }
}
