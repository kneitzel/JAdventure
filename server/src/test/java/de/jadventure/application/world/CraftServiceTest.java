package de.jadventure.application.world;

import de.jadventure.application.world.CraftService.Intent;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.craft.CraftBook.Action;
import de.jadventure.business.world.craft.CraftBook.Unit;
import de.jadventure.business.world.item.EquipmentValue;
import de.jadventure.business.world.item.EquipmentValue.Quality;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Order;
import de.jadventure.business.world.player.EquippedBag.Slot;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise workshop reservations and durable results using an authored recipe and real snapshots.
 *
 * <p>Check tool and piece identity across ownership and work changes. The cases verify cancellation after movement and
 * recover an original salvage result after the confirmation response is lost.</p>
 */
class CraftServiceTest {
    /** Fixed time at the beginning of the workshop exercises. */
    private static final Instant NOW = Instant.parse("2026-01-03T11:00:00Z");
    /** Public zone holding the bundled demonstration forge. */
    private static final AreaId FORGE = new AreaId("zone:uebungsplatz");
    /** Normal offline recipe key. */
    private static final String RECIPE = "schwertprobe";
    /** Individual store for each file-backed case. */
    @TempDir
    Path directory;

    /**
     * Compare both exact ring positions and displace one original through the ordinary service.
     * @throws IOException if a test piece or ownership snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-237/J")
    void considersBothRingsAndHandsWithTheSameEquipAuthority() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        var ring = new ItemTemplate("test-band", "Test band", ItemTemplate.Kind.MATERIAL, "");
        var first = rated(ring, EquipmentValue.Slot.RING, 1, 4);
        var second = rated(ring, EquipmentValue.Slot.RING, 2, 8);
        var replacement = rated(ring, EquipmentValue.Slot.RING, 3, 12);
        var sword = rated(new ItemTemplate("test-main", "Test main", ItemTemplate.Kind.SWORD, ""),
                EquipmentValue.Slot.MAIN_HAND, 1, 10);
        var shield = rated(new ItemTemplate("test-off", "Test off", ItemTemplate.Kind.SHIELD, ""),
                EquipmentValue.Slot.OFF_HAND, 1, 10);
        var longblade = rated(new ItemTemplate("test-long", "Test long", ItemTemplate.Kind.TWO_HANDED, ""),
                EquipmentValue.Slot.TWO_HANDS, 2, 40);
        var player = new Player("Bandbearer", new Inventory(List.of(first, second, replacement, sword, shield, longblade)));
        var visit = runtime.visits.enter(player, FORGE, "start");
        runtime.persistence.save(player);
        var equip = PossessionReceipt.Action.EQUIP;
        assertEquals(PossessionReceipt.Result.APPLIED, runtime.possessions.submit(visit,
                new Order(UUID.randomUUID(), equip, first.pieceId()), NOW).result());
        var free = runtime.crafts.compare(visit, second.pieceId());
        assertEquals(List.of(), free.displaced());
        assertEquals(List.of(first.pieceId()), free.alternatives().getFirst().displaced());
        assertEquals(List.of(), free.alternatives().getLast().displaced());
        for (var item : List.of(second, sword, shield)) {
            assertEquals(PossessionReceipt.Result.APPLIED, runtime.possessions.submit(visit,
                    new Order(UUID.randomUUID(), equip, item.pieceId()), NOW).result());
        }
        var full = runtime.crafts.compare(visit, replacement.pieceId());
        assertEquals(List.of(first.pieceId()), full.alternatives().getFirst().displaced());
        assertEquals(List.of(second.pieceId()), full.alternatives().getLast().displaced());
        assertEquals(PossessionReceipt.Result.APPLIED, runtime.possessions.submit(visit,
                new Order(UUID.randomUUID(), equip, replacement.pieceId()), NOW).result());
        assertEquals(replacement.pieceId(), player.ownership().possessions().equipmentSlots().get("RING_LEFT"));
        assertEquals(second.pieceId(), player.ownership().possessions().equipmentSlots().get("RING_RIGHT"));
        assertEquals(PossessionReceipt.Result.APPLIED, runtime.possessions.submit(visit,
                new Order(UUID.randomUUID(), PossessionReceipt.Action.UNEQUIP, replacement.pieceId()), NOW).result());
        var persisted = runtime.persistence.<Player>load("player/bandbearer").ownership().possessions();
        assertEquals(second.pieceId(), persisted.equipmentSlots().get("RING_RIGHT"));
        assertFalse(persisted.equipmentSlots().containsKey("RING_LEFT"));
        var projected = runtime.crafts.compare(visit, longblade.pieceId());
        assertEquals(Set.of(sword.pieceId(), shield.pieceId()), Set.copyOf(projected.displaced()));
        assertEquals(List.of("MAIN", "OFF"), projected.alternatives().getFirst().slots());
        assertEquals(PossessionReceipt.Result.APPLIED, runtime.possessions.submit(visit,
                new Order(UUID.randomUUID(), equip, longblade.pieceId()), NOW).result());
        assertEquals(List.of(longblade.pieceId()), runtime.crafts.compare(visit, shield.pieceId()).displaced());
    }

    /**
     * Construct an individually rated synthetic test piece for a confirmed slot.
     * @param template reusable fixture type
     * @param slot actual accounted position
     * @param level fixed original produced level
     * @param budget raw original points allocated to strength
     * @return exact individually identified rated piece
     */
    private static ItemPiece rated(ItemTemplate template, EquipmentValue.Slot slot, int level, int budget) {
        var points = BigDecimal.valueOf(budget);
        return new ItemPiece(template).withValue(new EquipmentValue(template.id(), 1, slot, Quality.WHITE, level,
                points, java.util.Map.of("STRENGTH", points)));
    }

    /**
     * Compare a second rated robe against the exact piece occupying its wearable slot.
     * @throws IOException if a confirmed item or test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-237/D")
    @Tag("JADV-244/I")
    void comparesClothingAgainstItsActualReplacementSlot() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        ItemTemplate template = runtime.persistence.load("item/starter-robe");
        var rating = new EquipmentValue(template.id(), 1, EquipmentValue.Slot.CHEST, Quality.WHITE,
                1, BigDecimal.TEN, java.util.Map.of("STRENGTH", BigDecimal.TEN));
        var first = new ItemPiece(template).withValue(rating);
        var spare = new ItemPiece(template).withValue(rating);
        var player = new Player("Weaver", new Inventory(List.of(first, spare)));
        var visit = runtime.visits.enter(player, FORGE, "start");
        runtime.persistence.save(player);
        var equip = new Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP, first.pieceId(), null, 0,
                "", player.ownership().possessions().revision(), "", null, false);
        assertEquals(PossessionReceipt.Result.APPLIED, runtime.possessions.submit(visit, equip, NOW).result());
        var comparison = runtime.crafts.compare(visit, spare.pieceId());
        assertEquals(List.of(first.pieceId()), comparison.displaced());
        assertEquals(0, comparison.difference());
    }

    /**
     * Forge, improve, equip and store one independently rated piece before recovering it after restart.
     * @throws IOException if a confirmed item or work snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-237/A")
    @Tag("JADV-237/B")
    void retainsTheExactSwordAndBudgetAcrossWorkAndOwnershipChanges() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        var owner = runtime.enter("Robin", 9);
        ItemPiece hammer = owner.player().ownership().possessions().carried().getFirst();
        var recipe = runtime.crafts.learn(owner, RECIPE);
        runtime.crafts.learn(owner, RECIPE);
        assertEquals(1, runtime.crafts.status(owner).known().size());

        assertThrows(IllegalArgumentException.class, () -> runtime.crafts.begin(owner,
                intent(owner, Action.FORGE, UUID.randomUUID(), null), NOW));
        var forge = intent(owner, Action.FORGE, hammer.pieceId(), null);
        assertEquals(NOW.plusSeconds(2), runtime.crafts.begin(owner, forge, NOW).work().ready());
        assertThrows(IllegalArgumentException.class, () -> runtime.crafts.finish(owner, forge.order(), NOW.plusSeconds(1)));
        assertTrue(runtime.crafts.status(owner).pending().isPresent());
        var result = runtime.crafts.finish(owner, forge.order(), NOW.plusSeconds(2));
        UUID swordId = result.pieces().getFirst();
        assertEquals(11, result.remaining());
        assertEquals(1, runtime.crafts.status(owner).experience().get("schmieden"));
        assertEquals(result, runtime.crafts.begin(owner, forge, NOW.plusSeconds(2)).receipt().orElseThrow());
        assertEquals(result, runtime.crafts.finish(owner, forge.order(), NOW.plusSeconds(3)));
        var original = runtime.crafts.compare(owner, swordId);
        assertEquals(40, original.piece().value().budget().intValueExact());
        assertEquals(new BigDecimal("26.8"), original.piece().value().points().get("PRIMARY"));
        assertEquals(recipe.revision(), original.piece().value().revision());

        var improvement = intent(owner, Action.IMPROVE, hammer.pieceId(), swordId);
        runtime.crafts.begin(owner, improvement, NOW.plusSeconds(3));
        var improved = runtime.crafts.finish(owner, improvement.order(), NOW.plusSeconds(5));
        assertEquals(List.of(swordId), improved.pieces());
        var comparison = runtime.crafts.compare(owner, swordId);
        assertEquals(5, comparison.effective().globalLevel());
        assertEquals(4, comparison.effective().usableLevel());
        assertEquals(1, comparison.effective().dormant().size());
        assertEquals(Quality.WHITE, comparison.piece().value().quality());
        var equipment = de.jadventure.business.world.item.PossessionReceipt.Action.EQUIP;
        runtime.possessions.submit(owner, new Order(UUID.randomUUID(), equipment, swordId), NOW.plusSeconds(6));
        assertEquals(swordId, owner.player().ownership().possessions().equipped().getFirst().pieceId());
        assertEquals(0, runtime.crafts.compare(owner, swordId).difference());
        var unequip = de.jadventure.business.world.item.PossessionReceipt.Action.UNEQUIP;
        runtime.possessions.submit(owner, new Order(UUID.randomUUID(), unequip, swordId), NOW.plusSeconds(7));
        var bag = owner.player().ownership().possessions().carried().stream().filter(piece -> piece.kind().container())
                .findFirst().orElseThrow().pieceId();
        var equipBag = new Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP_BAG, bag, null, 0, "",
                owner.player().ownership().possessions().revision(), "", Slot.BAG_1, false);
        assertEquals(PossessionReceipt.Result.APPLIED, runtime.possessions.submit(owner, equipBag, NOW.plusSeconds(7)).result());
        var pack = new Order(UUID.randomUUID(), PossessionReceipt.Action.PACK, swordId, bag, 0, "",
                owner.player().ownership().possessions().revision(), "", null, false);
        assertEquals(PossessionReceipt.Result.APPLIED, runtime.possessions.submit(owner, pack, NOW.plusSeconds(7)).result());
        assertEquals(comparison.piece().value().attributes(), runtime.crafts.compare(owner, swordId).piece().value().attributes());
        var unpack = new Order(UUID.randomUUID(), PossessionReceipt.Action.UNPACK, swordId, bag, 0, "",
                owner.player().ownership().possessions().revision(), "", null, false);
        assertEquals(PossessionReceipt.Result.APPLIED, runtime.possessions.submit(owner, unpack, NOW.plusSeconds(7)).result());
        var buyer = runtime.enter("Mira", 0);
        runtime.swap(owner, buyer, swordId, NOW.plusSeconds(8));
        assertEquals(comparison.piece().value().attributes(), runtime.crafts.compare(buyer, swordId).piece().value().attributes());
        runtime.swap(buyer, owner, swordId, NOW.plusSeconds(9));
        var store = de.jadventure.business.world.item.PossessionReceipt.Action.STORE;
        runtime.possessions.submit(owner, new Order(UUID.randomUUID(), store, swordId), NOW.plusSeconds(10));

        var restarted = new Runtime(new JsonAttributeStore(directory));
        var loaded = restarted.visits.restore(restarted.persistence.load("player/robin"));
        assertEquals(swordId, loaded.player().ownership().possessions().stored().getFirst().pieceId());
        assertEquals(comparison.piece().value().attributes(), restarted.crafts.compare(loaded, swordId).piece().value().attributes());
        assertEquals(result, restarted.crafts.status(loaded).receipt(forge.order()).orElseThrow());
    }

    /**
     * Cancellation and a later loss of station contact leave inputs and training untouched.
     * @throws IOException if a confirmed work snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-237/A")
    void releasesOnlyTheCheckedReservationAfterMovementOrAbort() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        var owner = runtime.enter("Robin", 3);
        var hammer = owner.player().ownership().possessions().carried().getFirst().pieceId();
        runtime.crafts.learn(owner, RECIPE);
        var original = owner.player().ownership();
        var first = intent(owner, Action.FORGE, hammer, null);
        runtime.crafts.begin(owner, first, NOW);
        assertThrows(IllegalArgumentException.class, () -> runtime.crafts.cancel(owner, UUID.randomUUID()));
        assertTrue(runtime.crafts.status(owner).pending().isPresent());
        runtime.crafts.cancel(owner, first.order());
        assertTrue(runtime.crafts.status(owner).pending().isEmpty());
        var interrupted = intent(owner, Action.FORGE, hammer, null);
        runtime.crafts.begin(owner, interrupted, NOW);
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, runtime.visits.requestMove(owner, new Cell(0, 1), Gait.WALK, 0));
        runtime.visits.advance(owner, 1_000_000_000L);
        assertThrows(IllegalArgumentException.class, () -> runtime.crafts.finish(owner, interrupted.order(), NOW.plusSeconds(2)));
        assertEquals(original, owner.player().ownership());
        assertTrue(runtime.crafts.status(owner).experience().isEmpty());

        var empty = runtime.enter("Mira", 0);
        runtime.crafts.learn(empty, RECIPE);
        var noMaterials = intent(empty, Action.FORGE, empty.player().ownership().possessions().carried().getFirst().pieceId(), null);
        assertThrows(IllegalArgumentException.class, () -> runtime.crafts.begin(empty, noMaterials, NOW));
        assertTrue(runtime.crafts.status(empty).pending().isEmpty());
    }

    /**
     * An already paid salvage receipt survives a lost acknowledgment without duplicating any material.
     * @throws IOException if a confirmed result cannot be read or written
     */
    @Test
    @Tag("JADV-237/C")
    void salvagesOnceAndReplaysAcrossLostConfirmationAndRestart() throws IOException {
        var store = new FaultStore(directory);
        var runtime = new Runtime(store);
        var owner = runtime.enter("Robin", 3);
        var hammer = owner.player().ownership().possessions().carried().getFirst().pieceId();
        runtime.crafts.learn(owner, RECIPE);
        var forge = intent(owner, Action.FORGE, hammer, null);
        runtime.crafts.begin(owner, forge, NOW);
        UUID sword = runtime.crafts.finish(owner, forge.order(), NOW.plusSeconds(2)).pieces().getFirst();
        var salvage = intent(owner, Action.SALVAGE, hammer, sword);
        runtime.crafts.begin(owner, salvage, NOW.plusSeconds(3));
        var view = new PersonalViews(runtime.visits, runtime.persistence, new CombatService(runtime.visits));
        var observing = view.open(owner);
        var before = view.frame(observing, 0, true, NOW);
        store.loseWorkConfirmation = true;
        assertThrows(IOException.class, () -> runtime.crafts.finish(owner, salvage.order(), NOW.plusSeconds(5)));
        assertTrue(owner.player().ownership().possessions().carried().stream().anyMatch(piece -> piece.pieceId().equals(sword)));
        var original = runtime.crafts.receipt(owner, salvage.order());
        var after = view.frame(observing, 0, true, NOW.plusSeconds(5));
        assertTrue(after.getInventoryRevision() > before.getInventoryRevision());
        assertFalse(after.getInventoryList().contains(sword.toString()));
        assertTrue(after.getInventoryList().contains(original.pieces().getFirst().toString()));
        assertEquals(original, runtime.crafts.begin(owner, salvage, NOW.plusSeconds(6)).receipt().orElseThrow());
        assertEquals(original, runtime.crafts.finish(owner, salvage.order(), NOW.plusSeconds(6)));
        assertEquals(10, original.remaining());
        assertEquals(1, original.pieces().size());
        assertFalse(owner.player().ownership().possessions().carried().stream().anyMatch(piece -> piece.pieceId().equals(sword)));
        var recovered = owner.player().ownership().possessions().carriedPiece(original.pieces().getFirst());
        assertEquals(BigInteger.ONE, recovered.quantity());
        assertEquals("item:roheisen", recovered.templateId());
        var restarted = new Runtime(new JsonAttributeStore(directory));
        var loaded = restarted.visits.restore(restarted.persistence.load("player/robin"));
        assertEquals(original, restarted.crafts.finish(loaded, salvage.order(), NOW.plusSeconds(10)));
        assertEquals(2, restarted.crafts.status(loaded).experience().get("schmieden"));
    }

    /**
     * Charge the final shared unit to one owner even if the successful commit acknowledgement is lost.
     * @throws Exception if a temporary source or concurrent booking cannot be checked
     */
    @Test
    @Tag("JADV-237/E")
    @Tag("JADV-231")
    void booksTheLastSharedUnitOnlyOnceAndRestoresTheOriginalResult() throws Exception {
        var store = new FaultStore(directory);
        var runtime = new Runtime(store);
        var site = store.load("gathering-site/erzader");
        override(store, "gathering-site/erzader", site, java.util.Map.of("initialStock", 1));
        var robin = runtime.enter("Robin", 1);
        var mira = runtime.enter("Mira", 1);
        var first = gather(robin);
        var second = gather(mira);
        runtime.crafts.begin(robin, first, NOW);
        runtime.crafts.begin(mira, second, NOW);
        assertEquals(1, runtime.crafts.source(robin, "erzader").remaining());
        store.loseWorkConfirmation = true;
        var start = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = workers.submit(() -> tryFinalGather(runtime, robin, first, start));
            var b = workers.submit(() -> tryFinalGather(runtime, mira, second, start));
            start.countDown();
            var results = List.of(a.get(), b.get());
            assertTrue(results.contains("reply-lost"), results.toString());
            assertTrue(results.contains("WORK_SOURCE_EMPTY"), results.toString());
        }

        var restarted = new Runtime(new JsonAttributeStore(directory));
        var loadedA = restarted.visits.restore(restarted.persistence.load("player/robin"));
        var loadedB = restarted.visits.restore(restarted.persistence.load("player/mira"));
        assertEquals(0, restarted.crafts.source(loadedA, "erzader").remaining());
        var firstPaid = restarted.crafts.status(loadedA).receipt(first.order()).isPresent();
        var winner = firstPaid ? loadedA : loadedB;
        var loser = firstPaid ? loadedB : loadedA;
        var paid = firstPaid ? first : second;
        var unpaid = firstPaid ? second : first;
        var receipt = restarted.crafts.receipt(winner, paid.order());
        assertEquals(0, receipt.sourceRemaining().orElseThrow());
        assertEquals(11, receipt.remaining());
        assertEquals(receipt, restarted.crafts.begin(winner, paid, NOW.plusSeconds(5)).receipt().orElseThrow());
        assertEquals(receipt, restarted.crafts.finish(winner, paid.order(), NOW.plusSeconds(6)));
        assertEquals(1, restarted.crafts.status(winner).experience().get("bergbau"));
        assertEquals(BigInteger.TWO, winner.player().ownership().possessions().carriedPiece(receipt.pieces().getFirst()).quantity());
        assertThrows(IllegalArgumentException.class, () -> restarted.crafts.receipt(loser, unpaid.order()));
        assertThrows(IllegalArgumentException.class, () -> restarted.crafts.receipt(loser, paid.order()));
        assertTrue(restarted.crafts.status(loser).experience().isEmpty());
        assertEquals(12, loser.player().ownership().possessions().carriedPiece(unpaid.tool()).wear().remaining());
    }

    /**
     * Recheck the chosen tool, travel state and current carry capacity before spending any shared unit.
     * @throws IOException if a test source or booking cannot be restored
     */
    @Test
    @Tag("JADV-244/J")
    void gatheringRechecksLiveContactToolAndCapacityWithoutPayingForFailures() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        var robin = runtime.enter("Robin", 0);
        var mira = runtime.enter("Mira", 0);
        var chosen = gather(robin);
        runtime.crafts.begin(robin, chosen, NOW);
        runtime.visits.setTradeHold(robin, new PlayerVisits.TradeHold(UUID.randomUUID(), mira, Set.of(chosen.tool()),
                0, NOW.plusSeconds(10)));
        assertEquals("WORK_TOOL_UNAVAILABLE", assertThrows(IllegalArgumentException.class,
                () -> runtime.crafts.finish(robin, chosen.order(), NOW.plusSeconds(2))).getMessage());
        runtime.visits.setTradeHold(robin, null);
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, runtime.visits.requestMove(robin, new Cell(0, 1), Gait.WALK, 0));
        runtime.visits.advance(robin, 1_000_000_000L);
        assertEquals("WORK_BASIS_CHANGED", assertThrows(IllegalArgumentException.class,
                () -> runtime.crafts.finish(robin, chosen.order(), NOW.plusSeconds(3))).getMessage());

        var tools = new java.util.ArrayList<ItemPiece>();
        tools.add(new ItemPiece(runtime.persistence.<ItemTemplate>load("item/schmiedehammer")));
        var filler = new ItemTemplate("limited-flint", "Flint", ItemTemplate.Kind.MATERIAL, "");
        for (int i = 1; i < 40; i++) {
            tools.add(new ItemPiece(filler));
        }
        var packer = new Player("Packed", new Inventory(List.copyOf(tools)));
        var packed = runtime.visits.enter(packer, FORGE, "start");
        runtime.persistence.save(packer);
        assertEquals("WORK_CAPACITY", assertThrows(IllegalArgumentException.class,
                () -> runtime.crafts.begin(packed, gather(packed), NOW)).getMessage());
        assertTrue(runtime.crafts.status(packed).pending().isEmpty());

        var hammer = new ItemPiece(runtime.persistence.<ItemTemplate>load("item/schmiedehammer"));
        var ballast = new ItemPiece(new ItemTemplate("test-weight", "Test weight", ItemTemplate.Kind.MATERIAL, "", 28_850));
        var weighted = new Player("Weighted", new Inventory(List.of(hammer, ballast)));
        var laden = runtime.visits.enter(weighted, FORGE, "start");
        runtime.persistence.save(weighted);
        var reservation = gather(laden);
        runtime.crafts.begin(laden, reservation, NOW);
        var career = new Career(Profession.MAGE);
        weighted.publishCareer(career, career.fullVitals());
        runtime.persistence.save(weighted);
        assertEquals("WORK_CAPACITY", assertThrows(IllegalArgumentException.class,
                () -> runtime.crafts.finish(laden, reservation.order(), NOW.plusSeconds(2))).getMessage());
        assertTrue(runtime.crafts.status(laden).pending().isPresent());
        assertEquals(12, weighted.ownership().possessions().carriedPiece(reservation.tool()).wear().remaining());
        assertEquals(6, runtime.crafts.source(mira, "erzader").remaining());
        assertEquals(12, robin.player().ownership().possessions().carriedPiece(chosen.tool()).wear().remaining());
        assertTrue(runtime.crafts.status(robin).experience().isEmpty());
    }

    /**
     * Verify the next unit, exact cancellation and bounded training after a lost reply and a restart.
     * @throws IOException if a temporary recipe or original result cannot be restored
     */
    @Test
    @Tag("JADV-237/F")
    @Tag("JADV-237/G")
    void seriesHasExactPaidUnitsAndRetainsConfirmedLimitsAcrossRestart() throws IOException {
        var store = new FaultStore(directory);
        var runtime = new Runtime(store);
        var recipe = store.load("recipe/" + RECIPE);
        override(store, "recipe/" + RECIPE, recipe, java.util.Map.of("trainingLimit", 2));
        override(store, "recipe/advanced", recipe, java.util.Map.of("name", "advanced", "minimumExperience", 3));
        var owner = runtime.enter("Robin", 9);
        runtime.crafts.learn(owner, RECIPE);
        var id = UUID.randomUUID();
        var first = serial(owner, new Unit(id, 1, 3));
        var early = serial(owner, new Unit(id, 2, 3));
        assertThrows(IllegalArgumentException.class, () -> new Unit(id, 1, 101));
        assertThrows(IllegalArgumentException.class, () -> runtime.crafts.begin(owner, early, NOW));
        assertTrue(runtime.crafts.status(owner).series().isEmpty());
        assertEquals(NOW.plusSeconds(2), runtime.crafts.begin(owner, first, NOW).work().ready());
        assertThrows(IllegalArgumentException.class, () -> runtime.crafts.begin(owner, early, NOW.plusSeconds(1)));
        assertEquals("WORK_TOO_EARLY", assertThrows(IllegalArgumentException.class,
                () -> runtime.crafts.finish(owner, first.order(), first.unit(), NOW.plusSeconds(1))).getMessage());
        assertThrows(IllegalArgumentException.class, () -> runtime.crafts.cancel(owner, first.order(), early.unit()));
        assertTrue(runtime.crafts.status(owner).experience().isEmpty());

        store.loseWorkConfirmation = true;
        assertThrows(IOException.class, () -> runtime.crafts.finish(owner, first.order(), first.unit(), NOW.plusSeconds(2)));
        var original = runtime.crafts.receipt(owner, first.order());
        assertEquals(1, runtime.crafts.status(owner).series().orElseThrow().completed());
        var canceled = serial(owner, new Unit(id, 2, 3));
        runtime.crafts.begin(owner, canceled, NOW.plusSeconds(3));
        assertEquals(original, runtime.crafts.receipt(owner, first.order()));
        assertThrows(IllegalArgumentException.class, () -> runtime.crafts.cancel(owner, first.order(), first.unit()));
        assertEquals(canceled.order(), runtime.crafts.status(owner).pending().orElseThrow().order());
        runtime.crafts.cancel(owner, canceled.order(), canceled.unit());
        assertEquals("WORK_ORDER_CONFLICT", assertThrows(IllegalArgumentException.class,
                () -> runtime.crafts.begin(owner, canceled, NOW.plusSeconds(4))).getMessage());
        assertEquals(1, runtime.crafts.status(owner).series().orElseThrow().completed());
        assertEquals(1, runtime.crafts.status(owner).experience().get("schmieden"));
        var second = serial(owner, new Unit(id, 2, 3));
        runtime.crafts.begin(owner, second, NOW.plusSeconds(4));
        var secondResult = runtime.crafts.finish(owner, second.order(), second.unit(), NOW.plusSeconds(6));
        assertEquals(10, secondResult.remaining());
        assertFalse(original.pieces().equals(secondResult.pieces()));
        assertEquals(2, runtime.crafts.status(owner).experience().get("schmieden"));

        var restarted = new Runtime(new JsonAttributeStore(directory));
        var loaded = restarted.visits.restore(restarted.persistence.load("player/robin"));
        var third = serial(loaded, new Unit(id, 3, 3));
        var wrongRecipe = new Intent(third.order(), third.action(), third.recipe(), 2, third.inventoryRevision(),
                third.tool(), third.item(), third.unit());
        assertThrows(IllegalArgumentException.class, () -> restarted.crafts.begin(loaded, wrongRecipe, NOW.plusSeconds(8)));
        assertEquals("WORK_TRAINING_REQUIRED", assertThrows(IllegalArgumentException.class,
                () -> restarted.crafts.learn(loaded, "advanced")).getMessage());
        restarted.crafts.begin(loaded, third, NOW.plusSeconds(8));
        assertEquals(9, restarted.crafts.finish(loaded, third.order(), third.unit(), NOW.plusSeconds(10)).remaining());
        assertEquals(original, restarted.crafts.finish(loaded, first.order(), first.unit(), NOW.plusSeconds(11)));
        var progress = restarted.crafts.status(loaded);
        assertEquals(3, progress.series().orElseThrow().completed());
        assertEquals(2, progress.experience().get("schmieden"));
        assertTrue(loaded.player().ownership().possessions().carried().stream().noneMatch(piece -> piece.templateId().equals("item:roheisen")));
    }

    /**
     * Attempt the final gathering payment under a shared starting signal.
     * @param runtime normal file-backed workshop services
     * @param visitor independently admitted character
     * @param order exact original preparation
     * @param start releases both workers to race over the same site
     * @return checked reason or payment status
     * @throws Exception if the competing action cannot be staged
     */
    private static String tryFinalGather(Runtime runtime, Visit visitor, Intent order, CountDownLatch start) throws Exception {
        start.await();
        try {
            runtime.crafts.finish(visitor, order.order(), NOW.plusSeconds(2));
            return "paid";
        } catch (IllegalArgumentException rejected) {
            return rejected.getMessage();
        } catch (IOException lost) {
            if (!"Controlled lost work confirmation".equals(lost.getMessage())) {
                throw lost;
            }
            return "reply-lost";
        }
    }

    /**
     * Save authored fields under a temporary source or recipe key without editing a bundled file.
     * @param store normal test adapter
     * @param id address of the synthetic definition
     * @param original bundled definition used for unchanged fields
     * @param changes exact fields of the exercise
     * @throws IOException if the local fixture cannot be saved
     */
    private static void override(Store store, String id, AttributeMap original, java.util.Map<String, Object> changes) throws IOException {
        var fields = new java.util.LinkedHashMap<>(original.values());
        fields.putAll(changes);
        store.save(id, new AttributeMap(fields));
    }

    /**
     * Select the visitor's exact hammer and current inventory revision for one authored source.
     * @param visit current workshop visitor
     * @return new gathering preparation
     */
    private static Intent gather(Visit visit) {
        return new Intent(UUID.randomUUID(), Action.GATHER, "erzader", 1, visit.player().ownership().possessions().revision(),
                visit.player().ownership().possessions().carried().getFirst().pieceId(), Optional.empty());
    }

    /**
     * Select the currently confirmed inventory for a new attempt at the exact series unit.
     * @param visit current workshop visitor
     * @param unit immutable series and ordinal
     * @return new exact forge preparation
     */
    private static Intent serial(Visit visit, Unit unit) {
        return new Intent(UUID.randomUUID(), Action.FORGE, RECIPE, 1, visit.player().ownership().possessions().revision(),
                visit.player().ownership().possessions().carried().getFirst().pieceId(), Optional.empty(), Optional.of(unit));
    }

    /**
     * Build an exact actor intent from the currently confirmed inventory.
     * @param visit current workshop customer
     * @param action approved operation
     * @param tool exact workshop tool
     * @param item optional selected original piece
     * @return new workshop intent
     */
    private static Intent intent(Visit visit, Action action, UUID tool, UUID item) {
        return new Intent(UUID.randomUUID(), action, RECIPE, 1, visit.player().ownership().possessions().revision(),
                tool, Optional.ofNullable(item));
    }

    /** Independent services over the normal store used by each phase of the tests. */
    private static final class Runtime {
        /** File-backed versioned attributes. */
        private final Persistence persistence;
        /** Exact active visits. */
        private final PlayerVisits visits;
        /** Normal equipment and storage operations. */
        private final PossessionService possessions;
        /** Authorized workshop operations. */
        private final CraftService crafts;
        /** Existing direct commerce authority used to move originals between owners. */
        private final TradeService trades;

        /** @param store normal or fault-injected local store */
        private Runtime(Store store) {
            persistence = new Persistence(store);
            var objects = new ObjectManagement(persistence);
            var maps = new WorldMaps(objects);
            visits = new PlayerVisits(objects, maps);
            var combat = new CombatService(visits);
            possessions = new PossessionService(visits, persistence);
            crafts = new CraftService(visits, combat, possessions, persistence);
            trades = new TradeService(visits, combat, persistence);
        }

        /**
         * Transfer the exact carried piece using both owners' confirmed consents.
         * @param source original owner
         * @param target next owner
         * @param piece issued rated piece
         * @param at authoritative booking time
         * @throws IOException if the complete trade cannot be booked
         */
        private void swap(Visit source, Visit target, UUID piece, Instant at) throws IOException {
            var proposal = trades.openSwap(source, target, at);
            trades.offer(source, proposal.id(), new TradeService.Terms(List.of(piece), 0), at);
            long revision = trades.offer(target, proposal.id(), new TradeService.Terms(List.of(), 0), at).revision();
            trades.consent(source, proposal.id(), revision, at);
            trades.consent(target, proposal.id(), revision, at);
            trades.confirmSwap(source, proposal.id(), revision, UUID.randomUUID(), at);
        }

        /**
         * Admit a character with controlled material amounts from bundled definitions.
         * @param name test character display name
         * @param ore present ore units
         * @return current confirmed workshop visit
         * @throws IOException if the fixture cannot be read or saved
         */
        private Visit enter(String name, int ore) throws IOException {
            var materials = new java.util.ArrayList<ItemPiece>();
            materials.add(new ItemPiece(persistence.<ItemTemplate>load("item/schmiedehammer")));
            materials.add(new ItemPiece(new ItemTemplate("test-work-bag", "Workshop bag", ItemTemplate.Kind.BAG, "")));
            if (ore > 0) {
                var iron = new ItemPiece(persistence.<ItemTemplate>load("item/roheisen"));
                var coal = new ItemPiece(persistence.<ItemTemplate>load("item/schmiedekohle"));
                materials.add(iron.withQuantity(iron.pieceId(), BigInteger.valueOf(ore)));
                materials.add(coal.withQuantity(coal.pieceId(), BigInteger.valueOf(ore)));
            }
            var player = new Player(name, new Inventory(List.copyOf(materials)));
            var visit = visits.enter(player, FORGE, "start");
            persistence.save(player);
            return visit;
        }
    }

    /** Fail only the return acknowledgment of an atomic paid workshop update. */
    private static final class FaultStore implements Store {
        /** Normal atomic disk store. */
        private final JsonAttributeStore disk;
        /** Whether the next combined workshop acknowledgment is lost. */
        private volatile boolean loseWorkConfirmation;

        /** @param folder real isolated snapshot directory */
        private FaultStore(Path folder) {
            disk = new JsonAttributeStore(folder);
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            disk.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            return disk.load(id);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            disk.saveAll(snapshots);
            if (loseWorkConfirmation && snapshots.keySet().stream().anyMatch(id -> id.startsWith("craft/"))
                    && snapshots.keySet().stream().anyMatch(id -> id.startsWith("player/"))) {
                loseWorkConfirmation = false;
                throw new IOException("Controlled lost work confirmation");
            }
        }
    }
}
