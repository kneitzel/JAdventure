package de.jadventure.world.movement;

import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises real offensive actions, movement and existing harmful effects at settlement edges. */
@Tag("JADV-184")
final class SettlementProtectionTest {
    /** Logical combat steps advance while the real-time fixture remains steady. */
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(100), ZoneOffset.UTC);
    /** Stable body proportions for ordinary player collision and detection. */
    private static final Race HUMAN = new Race("human", "Mensch", "", 180, 43, 100, 100, "human", true);
    /** Fully trained inputs isolate the spatial rule from progression. */
    private static final List<Integer> STATS = List.of(12, 16, 13, 7, 11, 10);
    /** One explicit no-combat region and the same closed geometry for physical sweeps. */
    private static final Strip HALF = new Strip(0, 15);

    /**
     * Both directions are blocked at the boundary, including through a strip between unprotected endpoints.
     * @throws ReflectiveOperationException if the deterministic patrol fixture cannot be read
     */
    @Test
    void blocksNewOffenceInBothDirectionsAndAcrossTheProtectedStrip() throws ReflectiveOperationException {
        var party = party(new Store(), new Point(22, 15), new Strip(12, 15));
        var patrol = patrol(party);
        var sheltered = enter(party, "Lea", "warrior", new Point(13.5, 15));
        var across = enter(party, "Mia", "warrior", new Point(10, 15));
        var open = enter(party, "Nia", "warrior", new Point(18, 15));
        assertTrue(party.detects(patrol, open), "Unobstructed hostile perception should still work");
        assertFalse(party.detects(patrol, sheltered));
        assertFalse(party.detects(patrol, across));
        party.command(sheltered, new Command("once", "safe-attack", reference(party, sheltered), 0, 0));
        party.command(across, new Command("once", "across-attack", reference(party, across), 0, 0));
        assertEquals("Ziel nicht freigegeben", party.view(sheltered).notice());
        assertEquals("Ziel nicht freigegeben", party.view(across).notice());
        int life = patrol.getBook().amount("Leben");
        for (int step = 0; step < 35; step++) party.tick();
        assertEquals(life, patrol.getBook().amount("Leben"));
        assertEquals(0, patrol.getThreat().amount(body(party, sheltered)));
        assertEquals(0, patrol.getThreat().amount(body(party, across)));
    }

    /**
     * Ordinary movement into the zone ends pursuit of just the protected entrant.
     * @throws ReflectiveOperationException if the deterministic patrol fixture cannot be read
     */
    @Test
    void dropsTheTravellerWhoEntersProtectionAndKeepsTheOtherOpponent() throws ReflectiveOperationException {
        var party = party(new Store(), new Point(24, 15), HALF);
        var patrol = patrol(party);
        var stays = enter(party, "Ila", "warrior", new Point(20, 17));
        var enters = enter(party, "Ari", "warrior", new Point(17, 15));
        provoke(party, stays);
        provoke(party, enters);
        var outside = body(party, stays);
        var protectedOne = body(party, enters);
        assertTrue(patrol.getThreat().amount(outside) > 0);
        assertTrue(patrol.getThreat().amount(protectedOne) > 0);
        party.command(enters, new Command("move", "walk-into-protection", "", 12, 15));
        for (int step = 0; step < 45 && !HALF.contains(party.point(enters)); step++) party.tick();
        assertTrue(HALF.contains(party.point(enters)));
        assertFalse(HALF.contains(party.point(stays)));
        assertEquals(0, patrol.getThreat().amount(protectedOne));
        assertTrue(patrol.getThreat().amount(outside) > 0);
        assertFalse(party.detects(patrol, enters));
        assertTrue(party.detects(patrol, stays));
    }

    /**
     * Even a previously queued active path cannot take a hostile body footprint into a settlement.
     * @throws ReflectiveOperationException if the deterministic patrol fixture cannot be read
     */
    @Test
    void hostileMovementRechecksPreviouslyPlannedSweepsAgainstTheClosedBoundary() throws ReflectiveOperationException {
        var party = party(new Store(), new Point(16.2, 15), HALF);
        var patrol = patrol(party);
        var opponent = enter(party, "Ila", "warrior", new Point(23, 15));
        provoke(party, opponent);
        assertTrue(patrol.getThreat().amount(body(party, opponent)) > 0);
        var formerPath = new Point(12, 15);
        assertTrue(HALF.crosses(patrol.getPosition(), formerPath, patrol.getRadius()));
        patrol.getPath().addLast(formerPath);
        for (int step = 0; step < 45; step++) {
            var before = patrol.getPosition();
            party.tick();
            assertFalse(HALF.crosses(before, patrol.getPosition(), patrol.getRadius()), "Hostile sweep at step " + step);
        }
        assertNotEquals(new Point(16.2, 15), patrol.getPosition(), "Patrol should still move on the permitted side");
    }

    /** A player who stays outside can still be pursued around a settlement's closed footprint.
     * @throws ReflectiveOperationException if the deterministic patrol fixture cannot be read */
    @Test
    void pursuesAroundInsteadOfThroughProtection() throws ReflectiveOperationException {
        var close = new Point(14,15);
        var boundary = new SettlementProtection() {
            @Override public boolean contains(Point point) { return Navigation.distance(close,point)<=2; }
            @Override public boolean crosses(Point from,Point to,double radius) {
                return !Navigation.separated(from.x()-close.x(),from.y()-close.y(),
                        to.x()-close.x(),to.y()-close.y(),Math.nextUp(2+radius));
            }
        };
        var party = party(new Store(), new Point(22,15), boundary);
        var patrol = patrol(party);
        var opponent = enter(party,"Ila","warrior",new Point(18,15));
        provoke(party,opponent);
        var pursuer = body(party,opponent);
        party.land(opponent,new Point(9,15));
        assertTrue(patrol.getThreat().amount(pursuer)>0);
        for (int step=0;step<150 && patrol.getPosition().x()>=close.x();step++) {
            var before=patrol.getPosition();
            party.tick();
            assertFalse(boundary.crosses(before,patrol.getPosition(),patrol.getRadius()));
        }
        assertTrue(patrol.getPosition().x()<close.x());
        assertTrue(patrol.getThreat().amount(pursuer)>0);
    }

    /**
     * An already applied dose continues to pulse after its attacker walks inside, with no second charge or pursuit.
     * @throws ReflectiveOperationException if the deterministic patrol fixture cannot be read
     */
    @Test
    void appliedPoisonSurvivesItsOwnersEntryIntoSafety() throws ReflectiveOperationException {
        var stores = new Store();
        var party = party(stores, new Point(18.25, 15), HALF);
        var patrol = patrol(party);
        UUID rogue = UUID.randomUUID();
        var blade = coatedBlade(rogue);
        stores.stock = new ItemStock(Map.of(), Map.of(blade.id(), blade), Map.of());
        enter(party, rogue, "Ira", "rogue", new Point(16.85, 15));
        var other = enter(party, "Tia", "warrior", new Point(22, 15));
        provoke(party, other);
        party.technique(rogue, UUID.randomUUID(), "Schneller Schnitt", reference(party, rogue), "", false);
        party.tick();
        assertEquals(2, stores.stock.pieces().get(blade.id()).craft().coating().charges());
        assertTrue(patrol.getThreat().amount(body(party, other)) > 0);
        party.command(rogue, new Command("move", "walk-after-poison", "", 12, 15));
        boolean observedProtectedPulse = false;
        for (int step = 0; step < 45; step++) {
            party.tick();
            if (HALF.contains(party.point(rogue))) {
                observedProtectedPulse |= party.credits().stream().anyMatch(credit -> rogue.equals(credit.source().getHero())
                        && credit.target() == patrol && credit.type().equals("poison") && credit.amount() > 0);
            }
        }
        assertTrue(HALF.contains(party.point(rogue)));
        assertTrue(observedProtectedPulse);
        assertEquals(2, stores.stock.pieces().get(blade.id()).craft().coating().charges());
        assertEquals(0, patrol.getThreat().amount(body(party, rogue)));
        assertTrue(patrol.getThreat().amount(body(party, other)) > 0);
    }

    /**
     * @param owner ordinary simulated rogue
     * @return equipped blade holding three deterministic charges
     */
    private static ItemInstance coatedBlade(UUID owner) {
        var craft = new Craft.State("Testmesser", Craft.Quality.POOR, 1, 0, 100, 100, -1, Craft.Clock.REAL, 0,
                new Craft.Binding(Craft.Trigger.ACQUIRE, Craft.Target.CHARACTER, owner), Craft.Extraction.SMITH, Map.of());
        return new ItemInstance(UUID.randomUUID().toString(), "dagger", null, null, owner.toString(), true, null, "main")
                .crafted(craft.coat(new Craft.Coating(3, Long.MAX_VALUE)));
    }

    /**
     * @param stores in-memory committed items
     * @param dragon actual patrol centre
     * @param strip installed settlement geometry
     * @return live simulation before the first admission
     */
    private static Party party(Store stores, Point dragon, SettlementProtection strip) {
        var party = new Party(CLOCK, stores, "settlement", new ChunkMap(64, 32, (x, y) -> 'g'), new Point(8, 15), dragon);
        party.settlementProtection(strip);
        party.setRolls(new Random(23));
        return party;
    }

    /**
     * @param party current simulation
     * @param name displayed character name
     * @param vocation ordinary published class
     * @param point initial position
     * @return admitted character
     */
    private static UUID enter(Party party, String name, String vocation, Point point) {
        UUID id = UUID.randomUUID();
        enter(party, id, name, vocation, point);
        return id;
    }

    /**
     * @param party current simulation
     * @param id admitted character
     * @param name displayed character name
     * @param vocation ordinary published class
     * @param point initial position
     */
    private static void enter(Party party, UUID id, String name, String vocation, Point point) {
        party.enter(new Hero(id, name, "human", vocation), HUMAN, new Party.Location("settlement", point));
        party.train(id, vocation.equals("rogue") ? "ROGUE" : "WARRIOR", 50, vocation.equals("rogue") ? "Assassine" : "", STATS);
        party.abilities(id).physical(!vocation.equals("rogue"));
    }

    /**
     * @param party current simulation
     * @param warrior admitted character
     */
    private static void provoke(Party party, UUID warrior) {
        party.technique(warrior, UUID.randomUUID(), "Provokation", reference(party, warrior), "", false);
    }

    /**
     * @param party current simulation
     * @param viewer admitted observer
     * @return locally issued opaque target reference
     */
    private static String reference(Party party, UUID viewer) {
        var dragon = party.view(viewer).actors().stream().filter(actor -> actor.name().equals(Game.ACCOUNT_DRAGON))
                .findFirst().orElseThrow();
        return Long.toString(dragon.reference());
    }

    /**
     * @param party current simulation
     * @return actual hostile patrol for movement and threat observations
     * @throws ReflectiveOperationException when the test fixture changes
     */
    private static Npc patrol(Party party) throws ReflectiveOperationException {
        return (Npc) fixture(party, "patrol");
    }

    /**
     * @param party current simulation
     * @param hero verified character
     * @return current actor for individual threat observations
     * @throws ReflectiveOperationException when the test fixture changes
     */
    private static Body body(Party party, UUID hero) throws ReflectiveOperationException {
        return (Body) ((Map<?, ?>) fixture(party, "walkers")).get(hero);
    }

    /**
     * @param party current simulation
     * @param field field used solely as a deterministic test fixture
     * @return observed simulation object
     * @throws ReflectiveOperationException when the test fixture changes
     */
    private static Object fixture(Party party, String field) throws ReflectiveOperationException {
        var declared = Party.class.getDeclaredField(field);
        declared.setAccessible(true);
        return declared.get(party);
    }

    /** Vertical test region extending through the map from north to south.
     * @param left inclusive western edge
     * @param right inclusive eastern edge
     */
    private record Strip(double left, double right) implements SettlementProtection {
        @Override public boolean contains(Point point) {
            return point.x() >= left && point.x() <= right;
        }

        @Override public boolean crosses(Point from, Point to, double radius) {
            return Math.max(from.x(), to.x()) + radius >= left && Math.min(from.x(), to.x()) - radius <= right;
        }
    }

    /** An in-memory store that accepts the real coating consumption path. */
    private static final class Store implements Party.Store {
        /** Proposed inventory replaces this only on confirmed writes. */
        private ItemStock stock = ItemStock.fresh(Map.of());

        @Override public ItemStock load() { return stock; }

        @Override public boolean commit(ItemStock value, UUID owner, String request) {
            stock = value;
            return true;
        }

        @Override public void delete(UUID owner, UUID id, ItemStock next) { stock = next; }
    }
}
