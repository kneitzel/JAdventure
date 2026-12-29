package de.jadventure.world.movement;

import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.ResidentNpc;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ordinary participant releases disclose each authored animal only at the permitted sight tier. */
@Tag("JADV-174")
final class AnimalInspectionTest {
    /** Fixed resting point of the single authored slot. */
    private static final Point HOME = new Point(40.5, 15.5);
    /** Unobstructed position within recognition distance. */
    private static final Point NEAR = new Point(37.5, 15.5);
    /** Canonical observer strength and footprint. */
    private static final Race HUMAN = new Race("human", "Mensch", "", 180, 43, 100, 100, "human", true);

    /** A distant outline and an opaque wall withdraw all granted details from the receiver.
     * @throws IOException if a projected response cannot be decoded */
    @Test
    void delineatesIdentifiedAnimalOutlineAndOpaqueWall() throws IOException {
        var scene = scene(0);
        var known = at(scene.read(), HOME);
        assertEquals(AnimalAppearance.HARE, known.animal());
        assertEquals("Hase", known.name());
        assertEquals(new Actor.Inspection(2, 100, true), known.inspection());
        assertTrue(known.harmfulTarget());

        scene.party.land(scene.hero, new Point(18.5, 15.5));
        var outline = at(scene.read(), HOME);
        assertNotNull(outline);
        assertTrue(outline.name().startsWith("Gestalt · "), outline.toString());
        assertNotEquals(known.reference(), outline.reference());
        assertNotEquals(known.key(), outline.key());
        assertNull(outline.animal());
        assertNull(outline.inspection());
        assertFalse(outline.harmfulTarget());
        scene.reject(known.reference(), "outline");

        scene.party.land(scene.hero, new Point(57.5, 15.5));
        assertNull(at(scene.read(), HOME));
        scene.reject(known.reference(), "wall");
    }

    /** Defeat preserves the observation while withdrawing actionable identity.
     * @throws ReflectiveOperationException if the fixture cannot set the resident health
     * @throws IOException if a projected response cannot be decoded */
    @Test
    void withdrawsActionsAtDeathAndShowsASeparateReincarnation() throws ReflectiveOperationException, IOException {
        var scene = scene(2000);
        var live = at(scene.read(), HOME);
        var incarnation = scene.party.inhabitants().getFirst().incarnation();

        // Supply a defeated body directly so this test isolates publication from weapon damage rolls.
        var body = resident(scene.party);
        body.getBook().adjust("Leben", -body.getBook().maximum("Leben") / 2, 0);
        var wounded = at(scene.read(), HOME);
        assertEquals(live.key(), wounded.key());
        assertEquals(new Actor.Inspection(2, 50, true), wounded.inspection());
        body.getBook().adjust("Leben", -body.getBook().amount("Leben"), 0);
        scene.party.tick();
        var dying = at(scene.read(), HOME);
        assertEquals(live.key(), dying.key());
        assertEquals(AnimalAppearance.HARE, dying.animal());
        assertEquals("death", dying.action());
        assertEquals(0, dying.reference());
        assertEquals(new Actor.Inspection(2, 0, false), dying.inspection());
        assertFalse(dying.harmfulTarget());
        scene.reject(live.reference(), "death");

        advance(scene.party, AnimalAppearance.DEATH_STEPS);
        var corpse = at(scene.read(), HOME);
        assertEquals(live.key(), corpse.key());
        assertEquals("dead", corpse.action());
        assertEquals(0, corpse.reference());
        assertFalse(corpse.harmfulTarget());

        advance(scene.party, 2 * Body.HZ - AnimalAppearance.DEATH_STEPS);
        var together = scene.read().actors().stream()
                .filter(row -> Math.hypot(row.x() - HOME.x(), row.y() - HOME.y()) < .02).toList();
        assertEquals(2, together.size());
        var retained = together.stream().filter(row -> row.key().equals(live.key())).findFirst().orElseThrow();
        assertEquals("dead", retained.action());
        assertEquals(0, retained.reference());
        var returned = together.stream().filter(row -> row.reference() > 0).findFirst().orElseThrow();
        assertEquals(live.name(), returned.name());
        assertEquals(AnimalAppearance.HARE, returned.animal());
        assertNotEquals(incarnation, scene.party.inhabitants().getFirst().incarnation());
        assertNotEquals(live.key(), returned.key());
        assertNotEquals(live.reference(), returned.reference());
        assertTrue(returned.harmfulTarget());
        scene.reject(live.reference(), "replaced");

        advance(scene.party, 28 * Body.HZ);
        var survivors = scene.read().actors();
        assertFalse(survivors.stream().anyMatch(row -> row.key().equals(live.key())));
        assertTrue(survivors.stream().anyMatch(row -> row.key().equals(returned.key()) && row.harmfulTarget()));
        scene.reject(live.reference(), "withdrawal");
    }

    /** Prepare one stationary approved specimen, an observer and a fixed opaque wall.
     * @param respawnMillis delay between defeat and a fresh incarnation
     * @return ordinary participant and independent protocol endpoints */
    private static Scene scene(long respawnMillis) {
        var kind = new Population.Kind(UUID.randomUUID(), "Hase", "HARE", "hare", false, .4,
                Population.Aggression.PASSIVE, 0, 8, 0, 1, true);
        var slot = new Population.Slot("Wiese", 0, kind, HOME, null, 3,
                List.of(new Population.LevelWeight(2, 1)), respawnMillis, respawnMillis, false, null);
        var map = new ChunkMap(80, 40, 16, (x, y) -> x == 54 ? '#' : 'g');
        var party = new Party(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), new Party.Store() {
            @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
            @Override public boolean commit(ItemStock value, UUID id, String request) { return true; }
            @Override public void delete(UUID owner, UUID id, ItemStock value) {}
        }, "habitat", map, NEAR, null);
        party.inhabitants(List.of(slot), new Random(2));
        var hero = UUID.randomUUID();
        party.enter(new Hero(hero, "Una", "human", "warrior"), HUMAN, new Party.Location("habitat", NEAR));
        return new Scene(party, hero, new Updates(), new Updates());
    }

    /** Run only the required number of simulation steps.
     * @param party owning session simulation
     * @param steps number of 50 ms simulation turns */
    private static void advance(Party party, int steps) {
        for (int step = 0; step < steps; step++) party.tick();
    }

    /** Access the single authored specimen to set controlled health conditions.
     * @param party owning fixture simulation
     * @return exact body of the sole initial resident
     * @throws ReflectiveOperationException if the fixture cannot find its collection */
    private static ResidentNpc resident(Party party) throws ReflectiveOperationException {
        var field = Party.class.getDeclaredField("residents");
        field.setAccessible(true);
        return (ResidentNpc) ((List<?>) field.get(party)).getFirst();
    }

    /** Read a personally released appearance at the known fixture position.
     * @param frame received view
     * @param point fixture point
     * @return the released actor, or null when it is hidden */
    private static Actor at(Frame frame, Point point) {
        return frame.actors().stream().filter(a -> Math.hypot(a.x() - point.x(), a.y() - point.y()) < .02)
                .findFirst().orElse(null);
    }

    /** @param party simulated authority
     * @param hero verified participant
     * @param sender authority sequence and baseline
     * @param receiver participant sequence and baseline */
    private record Scene(Party party, UUID hero, Updates sender, Updates receiver) {
        /** Apply the next delta through the ordinary binary codec.
         * @return independently reconstructed participant view
         * @throws IOException when the response cannot be decoded */
        private Frame read() throws IOException {
            var play = sender.send(party.view(hero), party.step(), receiver.sequence());
            var bytes = AccountPacket.command(1, "frame", "", "", "", "").withPlay(play).encode();
            var view = receiver.apply(AccountPacket.decode(bytes, true).play());
            assertNotNull(view);
            return view;
        }

        /** Exercise both detail and action requests using a formerly granted reference.
         * @param reference expired personal reference
         * @param request distinct action request key */
        private void reject(long reference, String request) {
            var key = Long.toString(reference);
            assertEquals("", party.battle(hero, key).target());
            party.command(hero, new Command("once", request, key, 0, 0));
            assertEquals("Ziel nicht freigegeben", party.view(hero).notice());
        }
    }
}
