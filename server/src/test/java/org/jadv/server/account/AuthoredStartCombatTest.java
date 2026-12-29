package org.jadv.server.account;

import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.server.account.AuthoredStartKitTest.find;
import static org.jadv.server.account.AuthoredStartKitTest.owned;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Starter weapons release distinct ordinary attacks for ordinary players in the bundled world. */
@Tag("JADV-187")
@Tag("JADV-193")
final class AuthoredStartCombatTest {
    /** Isolated authoritative package and persistent item stack ledger. */
    @TempDir
    Path directory;

    /** Staff melee and wand ranged impulse each release while the actual mana pool is empty.
     * @throws Exception if a weapon command or ordinary account response fails */
    @Test
    void releasesStaffAndWandWithAnEmptyManaPool() throws Exception {
        try (var game = new AuthoredStartKitTest.StartGame(directory)) {
            var priest = game.enter("priest", "Clemens");
            var mage = game.enter("mage", "Thea");
            var prior = attackWithoutMana(game, mage, "wand", 6, "Arkanimpuls", null);
            attackWithoutMana(game, priest, "staff", 1.65, "Stabschlag", prior);
        }
    }

    /** Bow cancellation preserves all arrows while the released one-shot consumes exactly one.
     * @throws Exception if account setup, the bow equip or a shot fails */
    @Test
    void consumesOneStarterArrowOnlyWhenOneShotReleases() throws Exception {
        try (var game = new AuthoredStartKitTest.StartGame(directory)) {
            var rogue = game.enter("rogue", "Lena");
            var bow = find(owned(game, rogue), "bow");
            var arrows = find(owned(game, rogue), "arrow");
            var equipped = game.frame(rogue, new Command("equip", UUID.randomUUID().toString(), bow.id(), 0, 0));
            assertEquals(bow.id(), self(equipped).slots().get("main"));
            var party = game.party(rogue);
            var target = target(game, rogue, 6, null);
            var initial = resident(party, target.incarnation).life();
            var prepared = game.frame(rogue, command("once", target.reference));
            assertEquals("attack", self(prepared).action());
            assertEquals(40, prepared.amounts().get(arrows.id()));
            game.frame(rogue, command("stop", 0));
            advance(game, 45);
            assertEquals(40, game.frame(rogue, null).amounts().get(arrows.id()));
            assertEquals(initial, resident(party, target.incarnation).life());

            var next = target(game, rogue, 6, target.incarnation);
            game.frame(rogue, command("once", next.reference));
            var feedback = release(game, rogue, "Bogenschuss");
            var after = game.frame(rogue, null);
            assertEquals(39, after.amounts().get(arrows.id()));
            advance(game, 60);
            assertEquals(39, game.frame(rogue, null).amounts().get(arrows.id()));
            var exact = game.accounts.getPossessions().load().pieces().get(arrows.id());
            assertEquals(39, exact.units());
            assertEquals("start", exact.lot().properties());
            System.out.printf("AUTHORED_STANDARD bow %s ammo=40/40/39%n", feedback);
        }
    }

    /** Execute a regular attack and check that its released action was issued in place.
     * @param game active packaged authority
     * @param player real admitted class
     * @param weapon currently worn item type
     * @param distance intended distance to an ordinary passive target in metres
     * @param label expected weapon release label
     * @param excluded optional prior fixture incarnation
     * @return the exact target incarnation for fixture exclusion
     * @throws IOException if a normal view cannot be decoded */
    private static UUID attackWithoutMana(AuthoredStartKitTest.StartGame game, AuthoredStartKitTest.Player player,
                                          String weapon, double distance, String label, UUID excluded) throws IOException {
        var hero = player.hero().id();
        var party = game.party(player);
        var mana = party.abilities(hero);
        mana.adjust("Mana", -mana.amount("Mana"), game.clock.millis());
        assertEquals(0, mana.amount("Mana"));
        assertEquals(find(owned(game, player), weapon).id(), self(game.frame(player, null)).slots().get("main"));
        var target = target(game, player, distance, excluded);
        var originalPosition = party.point(hero);
        game.frame(player, command("once", target.reference));
        String feedback = release(game, player, label);
        assertEquals(originalPosition, party.point(hero));
        assertEquals(0, mana.amount("Mana"));
        System.out.printf("AUTHORED_STANDARD %s %s mana=0 distance=%.2f%n", weapon, feedback, distance);
        return target.incarnation;
    }

    /** Drive the regular serial game loop up to one complete weapon windup.
     * @param game active packaged authority
     * @param player attacking observer
     * @param label expected action release label
     * @return the ordinary visible action feedback
     * @throws IOException if an ordinary response cannot be decoded */
    private static String release(AuthoredStartKitTest.StartGame game, AuthoredStartKitTest.Player player,
                                  String label) throws IOException {
        var party = game.party(player);
        for (int step = 0; step < 55; step++) {
            game.sessions.tick();
            var notice = party.view(player.hero().id()).notice();
            if (notice.startsWith(label)) {
                assertTrue(notice.contains("Trefferwert"), notice);
                assertEquals(notice, game.frame(player, null).notice());
                return notice;
            }
        }
        throw new AssertionError("Expected ordinary " + label + " release: " + party.view(player.hero().id()).notice());
    }

    /** Choose an existing bundled hare and arrange an unobstructed legal attack viewpoint.
     * @param game active ordinary authority
     * @param player actual ordinary visitor
     * @param distance distance from the fixture target
     * @param excluded previously used specimen or null
     * @return personally granted reference and the matching fixture incarnation
     * @throws IOException if an ordinary view cannot be decoded */
    private static Target target(AuthoredStartKitTest.StartGame game, AuthoredStartKitTest.Player player,
                                 double distance, UUID excluded) throws IOException {
        var party = game.party(player);
        for (var animal : party.inhabitants()) {
            if (!animal.species().equals("hare") || !animal.alive() || animal.incarnation().equals(excluded)) continue;
            for (int step = 0; step < 16; step++) {
                double angle = step * Math.PI / 8;
                var home = animal.position();
                var eye = new Point(home.x() + distance * Math.cos(angle), home.y() + distance * Math.sin(angle));
                if (!Navigation.supportsPlacement(party.terrain(), eye, Game.PLAYER_RADIUS)) continue;
                try {
                    party.intervene("teleport", player.hero().id().toString(), eye, "", change -> {});
                } catch (IllegalArgumentException blocked) {
                    continue;
                }
                var actors = game.frame(player, null).actors();
                var observed = actors.stream().filter(row -> row.animal() == AnimalAppearance.HARE && row.harmfulTarget()
                        && Math.hypot(row.x() - home.x(), row.y() - home.y()) < .02).findFirst().orElse(null);
                if (observed != null) return new Target(observed.reference(), animal.incarnation());
            }
        }
        throw new AssertionError("A bundled hare at this sight distance is required");
    }

    /** @param frame ordinary recipient's frame
     * @return the authorised self row */
    private static Actor self(Frame frame) {
        return frame.actors().stream().filter(row -> row.observation() == 0).findFirst().orElseThrow();
    }

    /** @param operation ordinary requested action
     * @param reference personally granted target reference or zero for stop
     * @return independent normal gameplay request */
    private static Command command(String operation, long reference) {
        return new Command(operation, UUID.randomUUID().toString(), reference == 0 ? "" : Long.toString(reference), 0, 0);
    }

    /** @param party currently occupied bundled zone
     * @param incarnation exact control specimen
     * @return the privileged read-only summary used only to compare fixture life */
    private static Population.Resident resident(Party party, UUID incarnation) {
        return party.inhabitants().stream().filter(row -> row.incarnation().equals(incarnation)).findFirst().orElseThrow();
    }

    /** @param game active packaged authority
     * @param steps number of actual turns */
    private static void advance(AuthoredStartKitTest.StartGame game, int steps) {
        for (int step = 0; step < steps; step++) game.sessions.tick();
    }

    /** @param reference personal action grant from the actual account endpoint
     * @param incarnation fixture identity used only for checking before and after state */
    private record Target(long reference, UUID incarnation) {}
}
