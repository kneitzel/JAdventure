package org.jadv.server.session.facade;

import com.google.protobuf.Struct;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.TestStore;
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.content.release.WorldContentStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Produces authorised ordinary account views for the native animal-rendering check. */
@Tag("JADV-174")
final class AnimalVisitProofTest {
    /** Disposable store and checked package. */
    @TempDir
    Path directory;

    /**
     * Each actual bundled animal reaches an ordinary recipient with its family and a live selection reference.
     * An explicit output directory retains these same releases for the native renderer.
     * @throws Exception on invalid authoring data, selection, transport encoding or proof output
     */
    @Test
    void publishesSelectableAnimalAppearancesAndPermittedTerrain() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(directory.resolve("bundle"));
        String destination=System.getProperty("jadventure.animal.proof","");
        capture(AuthoredLootH2Test.database(directory.resolve("world"),snapshot),snapshot.edition().fingerprint(),destination,new VisitClock(600000));
    }

    /** Read actual animal and terrain frames with an ordinary account from a disposable Compose store. */
    @Test @Tag("JADV-202")
    @EnabledIfEnvironmentVariable(named="JADV_TEST_M2_ANIMAL_JDBC",matches=".+")
    void publishesSelectableAnimalAppearancesFromPostgres() throws Exception {
        String address=System.getenv("JADV_TEST_M2_ANIMAL_JDBC");
        assertTrue(address.matches("jdbc:postgresql://127[.]0[.]0[.]1:[1-9][0-9]{0,4}/jadventure"));
        var secret=Path.of(System.getenv("JADV_TEST_M2_ANIMAL_PASSWORD_FILE")).toRealPath();
        assertEquals(PosixFilePermissions.fromString("rw-------"),Files.getPosixFilePermissions(secret));
        var database=new Database(Map.of("JADV_MODE","STANDALONE","JADV_LOCAL_TEST","1",
                "JADV_ACCOUNT_LEVEL","jadventure","JADV_DB_PROFILE","postgresql","JADV_DB_URL",address,
                "JADV_DB_USER","jadventure_app","JADV_DB_PASSWORD",Files.readString(secret).strip()),false);
        var expected=BundledWorldFixture.snapshot(directory.resolve("expected")).edition().fingerprint();
        try {
            database.verify(true,true);
            TestStore.verifyMode(database);
            database.retain();
            // The Compose game process must have released its own PostgreSQL writer lock.
            database.allowStart();
            capture(database,expected,System.getProperty("jadventure.animal.proof",""),new VisitClock(System.currentTimeMillis()));
        } finally {
            database.release();
        }
    }

    private static void capture(Database database,String expected,String destination,VisitClock clock) throws Exception {
        assertEquals(expected,database.transaction(WorldContentStore::activeFingerprint));
        try (var game=new AuthoredLootH2Test.World(database,clock)) {
            var accounts=game.accounts;
            var sessions=game.sessions;
            String password = Passwords.token();
            accounts.create("animal-viewer", password, false, false, false);
            String token = sessions.login("animal-viewer", password, false).token();
            var hero = sessions.roster(token, "create", Roster.command("Asta", "human", null)
                    .choose("warrior")).heroes().getFirst();
            var roster = sessions.roster(token, "enter", Roster.command("", "", hero.id()));
            assertFalse(sessions.privileged(token));
            var party = sessions.getWorlds().party(hero.id());
            Path output = destination.isBlank() ? null : Files.createDirectories(Path.of(destination));
            var references = new java.util.HashSet<Long>();
            for (var appearance : AnimalAppearance.values()) {
                var sample = observe(sessions, party, roster, token, appearance);
                assertTrue(references.add(sample.actor.reference()), sample.actor.toString());
                String reference = Long.toString(sample.actor.reference());
                var selected = sessions.belongings(token, Wizard.data("action", "battle", "reference", reference));
                assertEquals(reference, Wizard.text(selected, "reference"));
                assertTrue(Wizard.text(selected, "target").contains(sample.actor.name()));
                if (output != null) {
                    String key = appearance.name().toLowerCase(Locale.ROOT);
                    Files.write(output.resolve(key + ".packet"), sample.bytes);
                    var definitions = new ArrayList<Struct>();
                    var symbols = java.util.stream.IntStream.range(0, sample.patch.cells().length())
                            .filter(index -> !sample.patch.remembered(index))
                            .map(index -> sample.patch.cells().charAt(index)).filter(Surface::dynamic).distinct().toArray();
                    for (int symbol : symbols) definitions.add(sessions.resource(token,
                            Wizard.data("action", "definition", "symbol", symbol), sample.updates));
                    Files.write(output.resolve(key + ".terrain"), Wizard.data("definitions", definitions).toByteArray());
                    Files.writeString(output.resolve(key + ".selection"), sample.actor.key());
                }
                System.out.printf("ORDINARY_ANIMAL %s reference=%d at %.3f/%.3f%n",
                        appearance, sample.actor.reference(), sample.actor.x(), sample.actor.y());
            }
        }
        assertEquals(4, AnimalAppearance.values().length);
        System.out.println("ORDINARY_ANIMAL_EDITION "+expected);
    }

    /**
     * @param sessions ordinary account authority
     * @param party currently visited bundled level
     * @param roster admitted character roster
     * @param token ordinary authenticated session
     * @param appearance requested view family
     * @return ordinary wire release and its selected animal
     * @throws Exception when no legal nearby observation can be captured
     */
    private static Sample observe(Sessions sessions, Party party, Roster roster, String token,
                                  AnimalAppearance appearance) throws Exception {
        String species = appearance.name().toLowerCase(Locale.ROOT);
        for (var inhabitant : party.inhabitants()) {
            if (!inhabitant.species().equals(species)) continue;
            var frame = near(sessions, party, roster, token, appearance, inhabitant);
            if (frame != null) return frame;
        }
        throw new AssertionError("No ordinary authorised view for " + appearance);
    }

    /**
     * Positions the ordinary viewer using a fixture-only teleport, then captures the normal frame endpoint.
     * @param sessions ordinary account authority
     * @param party currently visited bundled level
     * @param roster admitted character roster
     * @param token ordinary authenticated session
     * @param appearance requested view family
     * @param inhabitant actual placed NPC used to choose the fixture viewpoint
     * @return complete release and actor, or null when nearby observations are obstructed
     * @throws Exception on wire decoding failure
     */
    private static Sample near(Sessions sessions, Party party, Roster roster, String token,
                               AnimalAppearance appearance, Population.Resident inhabitant) throws Exception {
        var animal = inhabitant.position();
        for (var distance : new double[]{3.5, 2.4, 4.5}) {
            for (int step = 0; step < 16; step++) {
                double angle = step * Math.PI / 8;
                var eye = new Point(animal.x() + distance * Math.cos(angle), animal.y() + distance * Math.sin(angle));
                if (!Navigation.supportsPlacement(party.terrain(), eye, Game.PLAYER_RADIUS)) continue;
                try {
                    party.intervene("teleport", roster.selected().toString(), eye, "", change -> {});
                } catch (IllegalArgumentException blocked) {
                    continue;
                }
                var updates = new Updates();
                var reply = sessions.play(token, AccountPacket.command(1, "frame", "", "", "", ""), updates);
                var bytes = AccountPacket.command(1, "frame", "", "", "", "").withRoster(roster).withPlay(reply).encode();
                var play = AccountPacket.decode(bytes, true).play();
                var received = new Updates();
                var view = received.apply(play);
                assertNotNull(view);
                var patch = received.terrain();
                assertNotNull(patch);
                var actor = view.actors().stream().filter(row -> row.animal() == appearance && row.reference() > 0
                        && Math.hypot(row.x() - animal.x(), row.y() - animal.y()) < .02)
                        .findFirst().orElse(null);
                if (actor != null) return new Sample(patch, updates, actor, bytes);
            }
        }
        return null;
    }

    /**
     * @param patch reconstructed ordinary terrain after binary encoding and decoding
     * @param updates session window authorising its terrain resource definitions
     * @param actor selected observed individual
     * @param bytes original wire release without account credentials
     */
    private record Sample(Patch patch, Updates updates, Actor actor, byte[] bytes) {}
}
