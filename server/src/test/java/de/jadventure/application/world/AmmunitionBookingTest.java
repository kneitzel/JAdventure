package de.jadventure.application.world;

import de.jadventure.application.world.CombatService.NpcTarget;
import de.jadventure.application.world.CombatService.Order;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.ItemTemplate.Kind;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Action;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.EquippedBag;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static de.jadventure.application.world.CombatService.Decision.*;
import static de.jadventure.business.world.combat.CombatActionId.ATTACK;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verify exact projectile expenditure through combat release and atomic JSON ownership booking.
 *
 * <p>Inject faults both before and after the write. A retry resolves the version of the original charge, and a
 * different compatible ammunition stack cannot replace the original staged source.</p>
 */
@Tag("JADV-245")
@Tag("JADV-245/D")
class AmmunitionBookingTest {
    /** Each scenario uses a disposable, independently reopening store. */
    @TempDir Path directory;

    /** Fail before the write, then lose an acknowledgment and independently re-open the durable result. */
    @Test
    void confirmsOneCompatibleQuiverRoundAtReleaseAndSurvivesAReplay() throws IOException {
        var runtime = new TestArea(directory);
        var rejected = runtime.fire();
        runtime.advance(1);
        assertEquals(2, runtime.quantity());
        assertEquals(30, runtime.health());
        runtime.store.fail = true;
        var failed = runtime.advance(2).releases().getFirst();
        assertEquals(AMMUNITION_BOOKING, failed.result());
        assertEquals(0, failed.damage());
        assertEquals(2, runtime.quantity());
        assertEquals(12, runtime.player.combatVitals().energy());
        assertEquals(30, runtime.health());
        assertEquals(rejected, runtime.combat.submit(runtime.visit, rejected.order()));

        var accepted = runtime.fire();
        runtime.advance(3);
        runtime.store.loseResponse = true;
        var success = runtime.advance(4).releases().getFirst();
        assertEquals(ACCEPTED, success.result());
        assertEquals("BOW", success.weapon());
        assertEquals(13, success.damage());
        assertEquals(1, success.ammunition());
        assertEquals(17, runtime.health());
        assertEquals(1, runtime.quantity());
        assertEquals(9, runtime.player.combatVitals().energy());
        assertEquals(accepted, runtime.combat.submit(runtime.visit, accepted.order()));

        var reopened = new Persistence(new JsonAttributeStore(directory));
        Player saved = reopened.load(PersistenceId.getId(runtime.player));
        var owned = saved.ownership().possessions();
        var receipt = owned.receipt(accepted.order().id()).orElseThrow();
        assertEquals(Action.FIRE_AMMUNITION, receipt.order().action());
        assertEquals(runtime.arrows.pieceId(), receipt.order().pieceId());
        assertEquals(runtime.quiver.pieceId(), receipt.order().target());
        assertEquals(BigInteger.ONE, owned.bags().getFirst().contents().getFirst().quantity());
        assertEquals(9, saved.combatVitals().energy());

        var newObjects = new ObjectManagement(reopened);
        var newWorlds = new WorldMaps(newObjects);
        var newVisits = new PlayerVisits(newObjects, newWorlds);
        reopened.save(runtime.area);
        var newCombat = new CombatService(newVisits, null, new AmmunitionBooking(reopened));
        Visit restored = newVisits.restore(saved);
        newCombat.advance(restored, 20, Instant.EPOCH, java.util.Map.of());
        assertEquals(RELEASE_RECORDED, newCombat.submit(restored, accepted.order()).decision());
        assertTrue(newCombat.advance(restored, 21, Instant.EPOCH, java.util.Map.of()).releases().isEmpty());
        assertEquals(BigInteger.ONE, saved.ownership().possessions().bags().getFirst().contents().getFirst().quantity());
    }

    /** A committed charge with unreadable proof stalls only its original phase until readback works. */
    @Test
    @Tag("JADV-245/G")
    void retriesTheOriginalReleaseAfterBothWriteAndReadResponsesFail() throws IOException {
        var runtime = new TestArea(directory);
        var accepted = runtime.fire();
        runtime.advance(1);
        Instant due = Instant.EPOCH.plusSeconds(1);
        int writes = runtime.store.batchWrites;
        runtime.store.loseResponse = true;
        runtime.store.failPlayerReads = 2;
        assertThrows(IOException.class, () -> runtime.advance(2, due));
        assertEquals(1, runtime.combat.completedStep(runtime.visit));
        assertEquals(30, runtime.health());
        assertEquals(2, runtime.quantity());
        assertEquals(12, runtime.player.combatVitals().energy());

        var other = runtime.worlds.createInstance(runtime.area.map().id());
        var otherId = new AreaId("instance:" + other.instanceId());
        assertThrows(IOException.class, () -> runtime.visits.enter(runtime.player, otherId, "start"));
        assertThrows(IOException.class, () -> runtime.bagOrder(Action.UNPACK, runtime.arrows.pieceId(), runtime.quiver.pieceId(), null));
        assertThrows(IllegalStateException.class, () -> runtime.combat.beforeTravel(runtime.visit, 2, due, java.util.Map.of()));
        assertFalse(runtime.combat.cancel(runtime.visit, accepted.order().id()));
        assertFalse(runtime.visits.leave(runtime.visit));
        runtime.combat.stopControls(runtime.visit);
        assertEquals(2, runtime.combat.advance(otherId, 2, due, java.util.Map.of()).step());
        assertThrows(IOException.class, () -> runtime.advance(2, due.plusSeconds(60)));
        assertEquals(1, runtime.combat.completedStep(runtime.visit));
        assertEquals(30, runtime.health());

        var released = runtime.advance(2, due.plusSeconds(120)).releases().getFirst();
        assertEquals(accepted.order(), released.order());
        assertEquals(ACCEPTED, released.result());
        assertEquals(13, released.damage());
        assertEquals(1, released.ammunition());
        assertEquals(17, runtime.health());
        assertEquals(1, runtime.quantity());
        assertEquals(9, runtime.player.combatVitals().energy());
        assertTrue(runtime.advance(3, due.plusMillis(50)).releases().isEmpty());
        assertEquals(writes + 1, runtime.store.batchWrites);
        var reopened = new Persistence(new JsonAttributeStore(directory));
        Player saved = reopened.load(PersistenceId.getId(runtime.player));
        assertEquals(due, saved.ownership().possessions().receipt(accepted.order().id()).orElseThrow().decidedAt());
        assertEquals(accepted, runtime.combat.submit(runtime.visit, accepted.order()));
    }

    /** A write that really failed can only be rejected once the previous ownership is readable. */
    @Test
    @Tag("JADV-245/G")
    void rejectsWithoutConsumingOnlyAfterTheBeforeVersionIsProven() throws IOException {
        var runtime = new TestArea(directory);
        var accepted = runtime.fire();
        runtime.advance(1);
        int writes = runtime.store.batchWrites;
        runtime.store.fail = true;
        runtime.store.failPlayerReads = 1;
        assertThrows(IOException.class, () -> runtime.advance(2));
        assertTrue(runtime.visit.ammunitionPending());
        assertEquals(1, runtime.combat.completedStep(runtime.visit));
        var rejected = runtime.advance(2).releases().getFirst();
        assertEquals(accepted.order(), rejected.order());
        assertEquals(AMMUNITION_BOOKING, rejected.result());
        assertFalse(runtime.visit.ammunitionPending());
        assertEquals(30, runtime.health());
        assertEquals(2, runtime.quantity());
        assertEquals(12, runtime.player.combatVitals().energy());
        assertEquals(writes + 1, runtime.store.batchWrites);
        assertTrue(runtime.advance(3).releases().isEmpty());
    }

    /** Moving the bound stack out of its original quiver invalidates the shot without consuming the loose reserve. */
    @Test
    void refusesToReplaceAChangedExactSourceWithAnotherCompatibleStack() throws IOException {
        var runtime = new TestArea(directory);
        runtime.fire();
        runtime.advance(1);
        runtime.bagOrder(Action.UNPACK, runtime.arrows.pieceId(), runtime.quiver.pieceId(), null);
        var failed = runtime.advance(2).releases().getFirst();
        assertEquals(AMMUNITION, failed.result());
        assertEquals(30, runtime.health());
        assertEquals(12, runtime.player.combatVitals().energy());
        assertTrue(runtime.player.ownership().possessions().bags().getFirst().contents().isEmpty());
        assertEquals(2, runtime.player.ownership().possessions().carriedPiece(runtime.arrows.pieceId()).quantity().intValueExact());
        assertEquals(3, runtime.player.ownership().possessions().carriedPiece(runtime.reserve.pieceId()).quantity().intValueExact());
    }

    /** Production services connected to a versioned test arena. */
    private static final class TestArea {
        /** Real JSON-backed store with controls for write and confirmation failures. */
        private final FaultStore store;
        /** Ordinary map service used to open the fixture's instance. */
        private final WorldMaps worlds;
        /** Authority for the shooter's visit and area membership. */
        private final PlayerVisits visits;
        /** Combat engine that schedules release and books projectile consumption. */
        private final CombatService combat;
        /** Confirmed inventory authority used to prepare the bow and ammunition. */
        private final PossessionService possessions;
        /** Live practice instance containing the sole target. */
        private final Instance area;
        /** Address of the exact instance created for this test. */
        private final AreaId id;
        /** Quiver used as the expected repository of the bound stack. */
        private final ItemPiece quiver = fixture("practice-quiver", Kind.QUIVER, "");
        /** Two rounds packed in the equipped quiver and selected for release. */
        private final ItemPiece arrows = fixture("starter-arrows", Kind.AMMUNITION, "2/100");
        /** Separate compatible stack that must stay outside the booking. */
        private final ItemPiece reserve = fixture("starter-arrows", Kind.AMMUNITION, "3/100");
        /** Shooter whose confirmed ownership and combat resources are asserted. */
        private final Player player;
        /** Authorized visit used for possession changes and combat orders. */
        private final Visit visit;

        /**
         * Build an instance, admit the shooter and prepare both ammunition stacks.
         * @param path isolated snapshot directory for the fixture
         * @throws IOException if fixture state cannot be saved or restored
         */
        private TestArea(Path path) throws IOException {
            store = new FaultStore(new JsonAttributeStore(path));
            var persistence = new Persistence(store);
            var objects = new ObjectManagement(persistence);
            worlds = new WorldMaps(objects);
            visits = new PlayerVisits(objects, worlds);
            combat = new CombatService(visits, null, new AmmunitionBooking(persistence));
            possessions = new PossessionService(visits, persistence, combat);
            var npc = new NpcTemplate("practice-npc", "Practice opponent", 30);
            persistence.save(npc);
            var map = new Map("bow-field", 7, 3, new Cell(1, 1), java.util.Map.of(),
                    List.of(new NpcPlacement("practice", new Cell(4, 1), npc.id())));
            persistence.save(map);
            area = worlds.createInstance(map.id());
            id = new AreaId("instance:" + area.instanceId());
            var bow = fixture("starter-bow", Kind.TWO_HANDED, "");
            player = new Player("BowTest", new Inventory(List.of(bow, quiver, arrows, reserve)));
            visit = visits.enter(player, id, "start");
            assertEquals(PossessionReceipt.Result.APPLIED, possessions.submit(visit,
                    new PossessionReceipt.Order(UUID.randomUUID(), Action.EQUIP, bow.pieceId()), Instant.EPOCH).result());
            bagOrder(Action.EQUIP_BAG, quiver.pieceId(), null, EquippedBag.Slot.BAG_1);
            bagOrder(Action.PACK, arrows.pieceId(), quiver.pieceId(), null);
            advance(0);
        }

        /**
         * Apply a possession order against the shooter's current inventory revision.
         * @param action bag operation to submit
         * @param piece exact piece affected by the operation
         * @param target destination bag when the operation uses one
         * @param bagSlot chosen equipment slot when equipping a bag
         * @throws IOException if the test store cannot confirm the order
         */
        private void bagOrder(Action action, UUID piece, UUID target, EquippedBag.Slot bagSlot) throws IOException {
            long revision = player.ownership().possessions().revision();
            var order = new PossessionReceipt.Order(UUID.randomUUID(), action, piece, target, 0, "", revision, "", bagSlot, false);
            assertEquals(PossessionReceipt.Result.APPLIED, possessions.submit(visit, order, Instant.EPOCH).result());
        }

        /**
         * Advance at the fixture's fixed wall-clock origin.
         * @param step logical simulation step
         * @return the exact simulation phase result
         * @throws IOException if the store outcome remains uncertain
         */
        private CombatService.SimulationStep advance(long step) throws IOException {
            return advance(step, Instant.EPOCH);
        }

        /**
         * Process one logical step using the given wall time.
         * @param step logical simulation step
         * @param now decision time for this step
         * @return the exact simulation phase result
         * @throws IOException if the store outcome remains uncertain
         */
        private CombatService.SimulationStep advance(long step, Instant now) throws IOException {
            return combat.advance(visit, step, now, java.util.Map.of());
        }

        /**
         * Schedule a weapon attack against the only practice target.
         * @return accepted order receipt identifying the delayed release
         */
        private CombatService.Receipt fire() {
            var order = new Order(UUID.randomUUID(), ATTACK, new NpcTarget(area.npcs().getFirst().npcId()));
            var accepted = combat.submit(visit, order);
            assertEquals(ACCEPTED, accepted.decision());
            return accepted;
        }

        /**
         * Read the target's confirmed health after applying any completed release.
         * @return current health of the only practice opponent
         */
        private int health() {
            return area.npcs().getFirst().health();
        }

        /**
         * Read the rounds remaining in the quiver's original stack.
         * @return confirmed stack quantity
         */
        private int quantity() {
            return player.ownership().possessions().bags().getFirst().contents().getFirst().quantity().intValueExact();
        }

        /**
         * Create a fresh piece with an exact template category and stack representation.
         * @param template authored base template key
         * @param kind gameplay item category
         * @param count stack count and maximum, or empty for a whole item
         * @return independently identifiable fixture piece
         */
        private static ItemPiece fixture(String template, Kind kind, String count) {
            return new ItemPiece(new ItemTemplate(template, template, kind, count));
        }
    }

    /** Two deterministic failure stages around a real versioned write. */
    private static final class FaultStore implements Store {
        /** Real backing store that publishes the versioned ownership update. */
        private final Store target;
        /** Whether the next batch should fail before reaching the backing store. */
        private boolean fail;
        /** Whether the next committed batch should lose its success response. */
        private boolean loseResponse;
        /** Remaining player reads to fail during the recovery path. */
        private int failPlayerReads;
        /** Number of attempted atomic writes, including attempts that fail. */
        private int batchWrites;

        /**
         * Wrap the adapter that will own the durable fixture state.
         * @param target backing store with normal version checks
         */
        private FaultStore(Store target) {
            this.target = target;
        }

        /** {@inheritDoc} */
        @Override public void save(String id, AttributeMap attributes) throws IOException {
            target.save(id, attributes);
        }

        /** {@inheritDoc} Inject the selected failure at most once around a durable write. */
        @Override public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            batchWrites++;
            if (fail) {
                fail = false;
                throw new IOException("Controlled failure before writing");
            }
            target.saveAll(snapshots);
            if (loseResponse) {
                loseResponse = false;
                throw new IOException("Controlled lost confirmation after writing");
            }
        }

        /** {@inheritDoc} A controlled read failure can defer recovery of a player's committed state. */
        @Override public AttributeMap load(String id) throws IOException {
            if (id.startsWith("player/") && failPlayerReads > 0) {
                failPlayerReads--;
                throw new IOException("Controlled failure while querying the exact booking");
            }
            return target.load(id);
        }
    }
}
