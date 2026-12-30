package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.ItemPlacement;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.ItemTemplate.Kind;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Action;
import de.jadventure.business.world.item.PossessionReceipt.Order;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions;
import de.jadventure.business.world.player.Possessions.Hand;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static de.jadventure.business.world.item.PossessionReceipt.Result.APPLIED;
import static de.jadventure.business.world.item.PossessionReceipt.Result.OUT_OF_REACH;
import static de.jadventure.business.world.item.PossessionReceipt.Result.REJECTED;
import static de.jadventure.business.world.item.PossessionReceipt.Result.UNAVAILABLE;
import static de.jadventure.business.world.player.GridMovement.Gait.WALK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify world ownership changes with managed visits and real JSON snapshots.
 *
 * <p>Check atomic publishing of the player and ground, stale revision refusal and recovery of exact receipts. Cases for
 * stacks, equipment and legacy inventories track the original identities across booking and reload.</p>
 */
class PossessionServiceTest {
    /** Bundled map with an adjacent shield. */
    private static final String MEADOW = "map:fundwiese";
    /** Canonical shared area for the bundled map. */
    private static final AreaId MEADOW_ZONE = new AreaId("zone:fundwiese");
    /** Independent fixture area with the exercise equipment. */
    private static final AreaId ARMORY = new AreaId("zone:armory");
    /** Controlled authoritative time of the first command. */
    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");
    /** Controlled duration of one walk step. */
    private static final long WALK_INTERVAL = Duration.ofMillis(500).toNanos();
    /** Bounded wait for a deliberately blocked thread. */
    private static final long TIMEOUT = 4;
    /** Isolated store for each test. */
    @TempDir
    Path directory;
    /** Saves and restores the current test's snapshots. */
    private Persistence persistence;
    /** Manages zones and independent instances. */
    private WorldMaps worlds;
    /** Admits actual player visits. */
    private PlayerVisits visits;
    /** Books and restores possession state. */
    private PossessionService possessions;

    /** Start with a clean store and no service state. */
    @BeforeEach
    void start() {
        configure(new JsonAttributeStore(directory));
    }

    /**
     * Race two players for the same shield, equip it, restart and replay the successful command.
     * @throws Exception if a snapshot or concurrent call fails
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/A")
    void confirmsOneOwnerAndReplaysTheOriginalReceiptAfterRestart() throws Exception {
        Area zone = worlds.openZone(MEADOW);
        UUID shield = ground(zone, 0).pieceId();
        Player erin = player("Erin");
        Player oren = player("Oren");
        var a = visits.enter(erin, MEADOW_ZONE, "start");
        var b = visits.enter(oren, MEADOW_ZONE, "start");
        var aOrder = order(Action.PICKUP, shield);
        var bOrder = order(Action.PICKUP, shield);
        var release = new CountDownLatch(1);
        var claimA = new FutureTask<>(() -> {
            release.await();
            return possessions.submit(a, aOrder, NOW);
        });
        var claimB = new FutureTask<>(() -> {
            release.await();
            return possessions.submit(b, bOrder, NOW);
        });
        launch(claimA);
        launch(claimB);
        release.countDown();
        PossessionReceipt first = claimA.get(TIMEOUT, TimeUnit.SECONDS);
        PossessionReceipt second = claimB.get(TIMEOUT, TimeUnit.SECONDS);
        assertTrue(first.result() == APPLIED && second.result() == UNAVAILABLE
                || second.result() == APPLIED && first.result() == UNAVAILABLE);
        Player winner = first.result() == APPLIED ? erin : oren;
        Player loser = winner == erin ? oren : erin;
        var winnerVisit = winner == erin ? a : b;
        var winnerOrder = winner == erin ? aOrder : bOrder;
        var winnerReceipt = winner == erin ? first : second;
        assertEquals(shield, ((ItemPiece) winner.inventory().elements().getFirst()).pieceId());
        assertTrue(loser.inventory().elements().isEmpty());
        assertTrue(zone.groundCell(shield).isEmpty());
        assertEquals(NOW.plusSeconds(30), zone.findSites().getFirst().refillAt().orElseThrow());
        assertEquals(APPLIED, possessions.submit(winnerVisit, order(Action.EQUIP, shield), NOW).result());

        start();
        Player restoredWinner = persistence.load(PersistenceId.getId(winner));
        Player restoredLoser = persistence.load(PersistenceId.getId(loser));
        var current = visits.restore(restoredWinner);
        PossessionReceipt replay = possessions.submit(current, winnerOrder, NOW.plusSeconds(2));
        assertEquals(winnerReceipt.attributes(), replay.attributes());
        assertEquals(2, restoredWinner.ownership().possessions().revision());
        assertEquals(shield, restoredWinner.ownership().possessions().hands().get(Hand.OFF).pieceId());
        assertTrue(restoredWinner.inventory().elements().isEmpty());
        assertTrue(restoredLoser.ownership().possessions().equipped().isEmpty());
        assertTrue(worlds.openZone(MEADOW).groundCell(shield).isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> possessions.submit(current, new Order(winnerOrder.id(), Action.DROP, shield), NOW));
    }

    /**
     * A failed store write leaves the same item and player state, including after a restart.
     * @throws IOException if a fixture or the later retry cannot be written
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/B")
    void preservesBothSnapshotsAndThePieceIdWhenTheWriteFails() throws IOException {
        var store = new ControlledStore(directory);
        configure(store);
        Area zone = worlds.openZone(MEADOW);
        var player = player("Erin");
        var visit = visits.enter(player, MEADOW_ZONE, "start");
        persistence.save(zone);
        persistence.save(player);
        UUID shield = ground(zone, 0).pieceId();
        var pickup = order(Action.PICKUP, shield);
        store.failNext.set(true);
        assertThrows(IOException.class, () -> possessions.submit(visit, pickup, NOW));
        assertEquals(shield, ground(zone, 0).pieceId());
        assertTrue(zone.findSites().getFirst().refillAt().isEmpty());
        assertTrue(player.inventory().elements().isEmpty());
        assertTrue(player.ownership().possessions().receipt(pickup.id()).isEmpty());

        start();
        var restoredZone = worlds.openZone(MEADOW);
        assertEquals(shield, ground(restoredZone, 0).pieceId());
        var restored = persistence.<Player>load("player/erin");
        assertTrue(restored.inventory().elements().isEmpty());
        var current = visits.restore(restored);
        assertEquals(APPLIED, possessions.submit(current, pickup, NOW).result());
        assertEquals(shield, restored.ownership().possessions().carried().getFirst().pieceId());
        assertTrue(restoredZone.groundCell(shield).isEmpty());
    }

    /**
     * Check that pickup depends on confirmed position, visit lifetime and area.
     * @throws IOException if map or player state cannot be saved or loaded
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/C")
    void requiresAnActiveVisitAndReachableGround() throws IOException {
        Area zone = worlds.openZone(MEADOW);
        UUID shield = ground(zone, 1).pieceId();
        var player = player("Erin");
        var original = visits.enter(player, MEADOW_ZONE, "start");
        var distant = order(Action.PICKUP, shield);
        assertEquals(OUT_OF_REACH, possessions.submit(original, distant, NOW).result());
        assertTrue(zone.groundCell(shield).isPresent());
        var other = worlds.createInstance(MEADOW);
        var otherVisit = visits.enter(player, new AreaId("instance:" + other.instanceId()), "start");
        assertThrows(IllegalStateException.class, () -> possessions.submit(original, distant, NOW));
        assertEquals(UNAVAILABLE, submit(otherVisit, Action.PICKUP, shield).result());
        var visit = visits.enter(player, MEADOW_ZONE, "start");
        visits.requestMove(visit, new Cell(2, 2), WALK, 0);
        visits.advance(visit, WALK_INTERVAL);
        assertEquals(new Cell(2, 2), visits.advance(visit, 2 * WALK_INTERVAL).cell());
        assertEquals(OUT_OF_REACH, possessions.submit(visit, distant, NOW.plusSeconds(60)).result());
        assertEquals(APPLIED, submit(visit, Action.PICKUP, shield).result());
    }

    /**
     * Preserve named equipment identities when switching between one-handed and two-handed loadouts.
     * @throws IOException if an equipment booking or reload fails
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/D")
    void switchesBothHandsInOneBookingAndRestoresTheirPieceIds() throws IOException {
        Area area = armory();
        UUID shield = ground(area, 0).pieceId();
        UUID sword = ground(area, 1).pieceId();
        UUID twoHanded = ground(area, 2).pieceId();
        var player = player("Erin");
        var visit = visits.enter(player, ARMORY, "start");
        for (UUID id : List.of(shield, sword, twoHanded)) {
            assertEquals(APPLIED, submit(visit, Action.PICKUP, id).result());
        }
        assertEquals(APPLIED, submit(visit, Action.EQUIP, sword).result());
        assertEquals(APPLIED, submit(visit, Action.EQUIP, shield).result());
        assertEquals(sword, player.ownership().possessions().hands().get(Hand.MAIN).pieceId());
        assertEquals(shield, player.ownership().possessions().hands().get(Hand.OFF).pieceId());
        assertEquals(APPLIED, submit(visit, Action.EQUIP, twoHanded).result());
        assertEquals(List.of(sword, shield), player.ownership().possessions().carried().stream().map(ItemPiece::pieceId).toList());
        assertEquals(1, player.ownership().possessions().equipped().size());

        start();
        var reloaded = persistence.<Player>load("player/erin");
        assertEquals(twoHanded, reloaded.ownership().possessions().hands().get(Hand.MAIN).pieceId());
        assertEquals(twoHanded, reloaded.ownership().possessions().hands().get(Hand.OFF).pieceId());
        var current = visits.restore(reloaded);
        assertEquals(APPLIED, submit(current, Action.UNEQUIP, twoHanded).result());
        assertTrue(reloaded.ownership().possessions().hands().isEmpty());
        assertTrue(reloaded.ownership().possessions().carried().stream().anyMatch(piece -> piece.pieceId().equals(twoHanded)));
    }

    /**
     * Order stack splits and partial merges, enforce grams, and round-trip personal storage.
     * @throws IOException if a fixture, action or restart fails
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/E")
    void splitsAndMergesStacksWithinCapacityAndRestoresStorage() throws IOException {
        Area area = armory();
        UUID first = ground(area, 3).pieceId();
        UUID second = ground(area, 4).pieceId();
        UUID heavy = ground(area, 5).pieceId();
        var player = player("Erin");
        var visit = visits.enter(player, ARMORY, "start");
        assertEquals(APPLIED, submit(visit, Action.PICKUP, first).result());
        assertEquals(APPLIED, submit(visit, Action.PICKUP, second).result());
        var split = new Order(UUID.randomUUID(), Action.SPLIT, first, null, 2);
        UUID splitId = possessions.submit(visit, split, NOW).affectedPiece();
        assertEquals(splitId, possessions.submit(visit, split, NOW.plusSeconds(9)).affectedPiece());
        assertEquals("6/8", owned(player, first).stackSize());
        assertEquals("2/8", owned(player, splitId).stackSize());
        assertEquals(APPLIED, possessions.submit(visit, new Order(UUID.randomUUID(), Action.MERGE, first, second, 0), NOW).result());
        assertEquals("2/8", owned(player, first).stackSize());
        assertEquals("8/8", owned(player, second).stackSize());
        assertEquals(APPLIED, possessions.submit(visit, new Order(UUID.randomUUID(), Action.MERGE, splitId, first, 0), NOW).result());
        assertFalse(player.ownership().possessions().carried().stream().anyMatch(piece -> piece.pieceId().equals(splitId)));
        assertEquals("4/8", owned(player, first).stackSize());
        assertEquals(REJECTED, submit(visit, Action.PICKUP, heavy).result());
        assertTrue(area.groundCell(heavy).isPresent());
        assertEquals(APPLIED, submit(visit, Action.STORE, second).result());
        assertEquals(BigInteger.valueOf(400), player.ownership().possessions().carriedGrams());

        start();
        var reloaded = persistence.<Player>load("player/erin");
        assertEquals(second, reloaded.ownership().possessions().stored().getFirst().pieceId());
        assertEquals("8/8", reloaded.ownership().possessions().stored().getFirst().stackSize());
        var current = visits.restore(reloaded);
        assertEquals(APPLIED, submit(current, Action.RETRIEVE, second).result());
        assertEquals(BigInteger.valueOf(1_200), reloaded.ownership().possessions().carriedGrams());
    }

    /**
     * Save an owned piece on the ground, reject stale ordinary saves and let another player pick it up after restart.
     * @throws IOException if an area or player cannot be saved or restored
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/F")
    void preservesTheDroppedIdentityAndRejectsStaleOrdinarySaves() throws IOException {
        Area zone = worlds.openZone(MEADOW);
        var player = player("Erin");
        var visit = visits.enter(player, MEADOW_ZONE, "start");
        persistence.save(player);
        persistence.save(zone);
        var oldPlayer = persistence.<Player>load("player/erin");
        var oldArea = persistence.<Area>load("zone/fundwiese");
        UUID shield = ground(zone, 0).pieceId();
        assertEquals(APPLIED, submit(visit, Action.PICKUP, shield).result());
        assertThrows(IOException.class, () -> persistence.save(oldPlayer));
        assertThrows(IOException.class, () -> persistence.save(oldArea));
        var drop = new Order(UUID.randomUUID(), Action.DROP, shield, null, 0, "",
                player.ownership().possessions().revision(), "", null, true);
        assertEquals(APPLIED, possessions.submit(visit, drop, NOW).result());
        persistence.save(player);
        persistence.save(zone);

        start();
        Area reloaded = worlds.openZone(MEADOW);
        assertTrue(persistence.<Player>load("player/erin").ownership().possessions().carried().isEmpty());
        assertEquals(shield, reloaded.drops().getFirst().piece().pieceId());
        assertEquals(new Cell(1, 1), reloaded.drops().getFirst().cell());
        var next = visits.enter(player("Oren"), MEADOW_ZONE, "start");
        assertEquals(UNAVAILABLE, submit(next, Action.PICKUP, shield).result());
        assertEquals(APPLIED, possessions.submit(next, order(Action.PICKUP, shield), NOW.plusSeconds(30)).result());
        assertTrue(reloaded.drops().isEmpty());
        assertEquals(shield, persistence.<Player>load("player/oren").ownership().possessions().carried().getFirst().pieceId());
    }

    /**
     * Delay the actual batch while another area moves and an admission with the same player waits.
     * @throws Exception if a worker fails or does not respond before the deadline
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/G")
    void serializesReentryDuringACommitAndLeavesOtherAreaMovementFree() throws Exception {
        var controlled = new ControlledStore(directory);
        configure(controlled);
        Area first = worlds.openZone(MEADOW);
        var second = worlds.createInstance(MEADOW);
        var secondId = new AreaId("instance:" + second.instanceId());
        var oldVisit = visits.enter(player("Erin"), MEADOW_ZONE, "start");
        var otherVisit = visits.enter(player("Oren"), secondId, "start");
        UUID shield = ground(first, 0).pieceId();
        var pickup = order(Action.PICKUP, shield);
        var pending = new FutureTask<>(() -> possessions.submit(oldVisit, pickup, NOW));
        var newcomer = player("erin");
        var replacement = new FutureTask<>(() -> visits.enter(newcomer, secondId, "start"));
        var moving = new FutureTask<>(() -> {
            visits.requestMove(otherVisit, new Cell(2, 1), WALK, 0);
            return visits.advance(otherVisit, WALK_INTERVAL);
        });
        controlled.pauseNext.set(true);
        launch(pending);
        try {
            assertTrue(controlled.writing.await(TIMEOUT, TimeUnit.SECONDS));
            var waiting = launch(replacement);
            long start = System.nanoTime();
            while (waiting.isAlive() && waiting.getState() != Thread.State.BLOCKED
                    && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(TIMEOUT)) {
                Thread.sleep(1);
            }
            assertEquals(Thread.State.BLOCKED, waiting.getState());
            launch(moving);
            assertEquals(new Cell(2, 1), moving.get(TIMEOUT, TimeUnit.SECONDS).cell());
            assertFalse(replacement.isDone());
        } finally {
            controlled.continueWriting.countDown();
        }
        var confirmed = pending.get(TIMEOUT, TimeUnit.SECONDS);
        assertEquals(APPLIED, confirmed.result());
        var current = replacement.get(TIMEOUT, TimeUnit.SECONDS);
        assertEquals(secondId, visits.requireCurrent(current).areaId());
        assertEquals(shield, newcomer.ownership().possessions().carried().getFirst().pieceId());
        assertEquals(confirmed.attributes(), possessions.submit(current, pickup, NOW.plusSeconds(5)).attributes());
        assertEquals("Erin", persistence.<Player>load("player/erin").name());
        assertThrows(IllegalStateException.class, () -> submit(oldVisit, Action.DROP, shield));
    }

    /** Validate separate limits for carried and stored stack entries. */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/H")
    void appliesItemSlotLimitsToWholeStacks() {
        var item = new ItemTemplate("test", "Practice beads", Kind.MATERIAL, "2/8", 1);
        var state = new Possessions();
        for (int i = 0; i < Possessions.STORAGE_SLOTS; i++) {
            var piece = new ItemPiece(item);
            state = state.receive(piece).store(piece.pieceId());
        }
        for (int i = 0; i < Possessions.CARRY_SLOTS; i++) {
            state = state.receive(new ItemPiece(item));
        }
        var full = state;
        var carried = full.carried().getFirst().pieceId();
        var stored = full.stored().getFirst().pieceId();
        assertThrows(IllegalArgumentException.class, () -> full.receive(new ItemPiece(item)));
        assertThrows(IllegalArgumentException.class, () -> full.store(carried));
        assertThrows(IllegalArgumentException.class, () -> full.retrieve(stored));
        assertEquals(BigInteger.valueOf(80), full.carriedGrams());
    }

    /**
     * Load an old identified item into the booking model while preserving other generic entries.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/I")
    void migratesAnExistingIdentifiedPieceWithoutDuplicatingIt() throws IOException {
        var oldStore = new JsonAttributeStore(directory);
        var shield = new ItemPiece(new ItemTemplate("testshield", "Practice shield", Kind.SHIELD, ""));
        var generic = new GameObject("Old item");
        var legacy = new java.util.LinkedHashMap<>(player("Erin").attributes().values());
        legacy.put("inventory", new Inventory(List.of(shield, generic)).attributes());
        oldStore.save("player/erin", new AttributeMap(legacy));

        var current = persistence.<Player>load("player/erin");
        var oldOrder = List.of(shield.attributes(), generic.attributes());
        assertEquals(oldOrder, current.inventory().elements().stream().map(GameObject::attributes).toList());
        assertEquals(shield.pieceId(), current.ownership().possessions().carried().getFirst().pieceId());
        persistence.save(current);
        var snapshot = oldStore.load("player/erin");
        var remaining = snapshot.require("inventory", AttributeMap.class).requireList("elements", AttributeMap.class);
        assertEquals(List.of(generic.attributes()), remaining);
        current = persistence.load("player/erin");
        assertEquals(oldOrder, current.inventory().elements().stream().map(GameObject::attributes).toList());
        assertEquals(shield.pieceId(), current.ownership().possessions().carried().getFirst().pieceId());
        var visit = visits.enter(current, MEADOW_ZONE, "start");
        assertEquals(APPLIED, submit(visit, Action.EQUIP, shield.pieceId()).result());
        var restored = persistence.<Player>load("player/erin");
        assertEquals(shield.pieceId(), restored.ownership().possessions().hands().get(Hand.OFF).pieceId());
        assertEquals(1, restored.inventory().elements().size());
        assertEquals(generic.attributes(), restored.inventory().elements().getFirst().attributes());
    }

    /**
     * Reject a player whose concrete class cannot be restored before changing the ground or the inventory.
     * @throws IOException if the fixture cannot be opened
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/J")
    void checksThePublicAttributeConstructorBeforeBooking() throws IOException {
        Area zone = worlds.openZone(MEADOW);
        var player = new TemporaryPlayer();
        var visit = visits.enter(player, MEADOW_ZONE, "start");
        UUID shield = ground(zone, 0).pieceId();
        assertThrows(IllegalArgumentException.class, () -> submit(visit, Action.PICKUP, shield));
        assertEquals(shield, ground(zone, 0).pieceId());
        assertTrue(player.inventory().elements().isEmpty());
        assertThrows(NoSuchFileException.class, () -> persistence.load("player/temporary"));
    }

    /**
     * Include existing generic entries in real pickup and retrieval orders without discarding legacy excess.
     * @throws IOException if a fixture, action or snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/K")
    void includesGenericLegacyEntriesWhenBookingCarriedSlots() throws IOException {
        Area zone = worlds.openZone(MEADOW);
        persistence.save(zone);
        var savedGround = zone.attributes();
        UUID shield = ground(zone, 0).pieceId();
        var generic = new GameObject("Old item");
        var entries = Collections.nCopies(Possessions.CARRY_SLOTS, generic);
        var full = Player.builder().name("Erin").inventory(new Inventory(entries)).build();
        persistence.save(full);
        full = persistence.load("player/erin");
        var visit = visits.enter(full, MEADOW_ZONE, "start");
        assertEquals(REJECTED, submit(visit, Action.PICKUP, shield).result());
        assertEquals(Possessions.CARRY_SLOTS, full.inventory().elements().size());
        assertEquals(shield, ground(zone, 0).pieceId());
        assertEquals(savedGround, zone.attributes());
        assertEquals(savedGround, persistence.<Area>load("zone/fundwiese").attributes());

        var legacyShield = new ItemPiece(new ItemTemplate("testshield", "Old shield", Kind.SHIELD, ""));
        var excess = new ArrayList<>(entries);
        excess.add(legacyShield);
        var overfull = Player.builder().name("Oren").inventory(new Inventory(excess)).build();
        var overfullVisit = visits.enter(overfull, MEADOW_ZONE, "start");
        assertEquals(Possessions.CARRY_SLOTS + 1, overfull.inventory().elements().size());
        assertEquals(APPLIED, submit(overfullVisit, Action.STORE, legacyShield.pieceId()).result());
        assertEquals(Possessions.CARRY_SLOTS, overfull.inventory().elements().size());
        assertEquals(REJECTED, submit(overfullVisit, Action.RETRIEVE, legacyShield.pieceId()).result());
        assertEquals(legacyShield.pieceId(), overfull.ownership().possessions().stored().getFirst().pieceId());

        var roomy = Player.builder().name("Nia")
                .inventory(new Inventory(entries.subList(1, entries.size()))).build();
        var roomyVisit = visits.enter(roomy, MEADOW_ZONE, "start");
        assertEquals(APPLIED, submit(roomyVisit, Action.PICKUP, shield).result());
        assertEquals(Possessions.CARRY_SLOTS, roomy.inventory().elements().size());
    }

    /**
     * Keep the original generic attributes when ownership is already booked or read back after a restart.
     * @throws IOException if a fixture or restored booking cannot be read or written
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/L")
    void preventsOwnershipVersionAdoptionWithDifferentLegacyAttributes() throws IOException {
        Area zone = worlds.openZone(MEADOW);
        UUID shield = ground(zone, 0).pieceId();
        var generic = new GameObject("Old item");
        var owner = Player.builder().name("Erin").inventory(new Inventory(List.of(generic))).build();
        persistence.save(owner);
        var staleSameBase = persistence.<Player>load("player/erin");
        var originalVisit = visits.enter(owner, MEADOW_ZONE, "start");
        var pickup = order(Action.PICKUP, shield);
        assertEquals(APPLIED, possessions.submit(originalVisit, pickup, NOW).result());

        var foreignBase = player("erin");
        var second = worlds.createInstance(MEADOW);
        var secondId = new AreaId("instance:" + second.instanceId());
        assertThrows(IllegalArgumentException.class, () -> visits.enter(foreignBase, secondId, "start"));
        assertEquals(MEADOW_ZONE, visits.requireCurrent(originalVisit).areaId());
        assertEquals(0, foreignBase.ownership().snapshotVersion());
        assertThrows(IOException.class, () -> persistence.save(foreignBase));

        var current = visits.enter(staleSameBase, MEADOW_ZONE, "start");
        assertEquals(APPLIED, possessions.submit(current, pickup, NOW).result());
        persistence.save(staleSameBase);
        assertEquals(List.of(generic.attributes(), owned(staleSameBase, shield).attributes()),
                persistence.<Player>load("player/erin").inventory().elements().stream().map(GameObject::attributes).toList());

        start();
        var nextForeignBase = player("erin");
        var foreignVisit = visits.enter(nextForeignBase, MEADOW_ZONE, "start");
        assertThrows(IllegalArgumentException.class, () -> submit(foreignVisit, Action.DROP, shield));
        assertThrows(IllegalArgumentException.class, () -> possessions.submit(foreignVisit, pickup, NOW));
        assertEquals(0, nextForeignBase.ownership().snapshotVersion());
        assertThrows(IOException.class, () -> persistence.save(nextForeignBase));
        assertTrue(worlds.openZone(MEADOW).groundCell(shield).isEmpty());

        var matchingLowercase = Player.builder().name("erin").inventory(new Inventory(List.of(generic))).build();
        var lowercaseVisit = visits.enter(matchingLowercase, MEADOW_ZONE, "start");
        assertEquals(APPLIED, possessions.submit(lowercaseVisit, pickup, NOW).result());
        assertEquals("Erin", persistence.<Player>load("player/erin").name());
        assertEquals(APPLIED, submit(lowercaseVisit, Action.EQUIP, shield).result());
        assertEquals("Erin", persistence.<Player>load("player/erin").name());
        assertEquals(APPLIED, submit(lowercaseVisit, Action.UNEQUIP, shield).result());

        var restored = persistence.<Player>load("player/erin");
        var restoredVisit = visits.restore(restored);
        assertEquals(APPLIED, submit(restoredVisit, Action.EQUIP, shield).result());
        restored = persistence.load("player/erin");
        assertEquals(List.of(generic.attributes()), restored.inventory().elements().stream().map(GameObject::attributes).toList());
        assertEquals(shield, restored.ownership().possessions().hands().get(Hand.OFF).pieceId());
    }

    /** Player subtype with no public attribute constructor, used to exercise the save boundary. */
    private static final class TemporaryPlayer extends Player {
        /** Construct the temporary subtype through the runtime-only API. */
        private TemporaryPlayer() {
            super("Temporary", new Inventory(List.of()));
        }
    }

    /**
     * Install new services sharing one snapshot adapter.
     * @param store adapter for this server run
     */
    private void configure(Store store) {
        persistence = new Persistence(store);
        var objects = new ObjectManagement(persistence);
        worlds = new WorldMaps(objects);
        visits = new PlayerVisits(objects, worlds);
        possessions = new PossessionService(visits, persistence);
    }

    /**
     * Author a small test map with equipment, compatible stacks and one overweight piece.
     * @return test zone
     * @throws IOException if a fixture cannot be saved or reopened
     */
    private Area armory() throws IOException {
        var templates = List.of(new ItemTemplate("shield", "Practice shield", Kind.SHIELD, ""),
                new ItemTemplate("sword", "Practice sword", Kind.SWORD, ""),
                new ItemTemplate("greatsword", "Two-handed sword", Kind.TWO_HANDED, ""),
                new ItemTemplate("beads", "Practice beads", Kind.MATERIAL, "6/8"),
                new ItemTemplate("weight", "Practice weight", Kind.MATERIAL, "", 38_001));
        for (ItemTemplate template : templates) {
            persistence.save(template);
        }
        var placements = new ArrayList<ItemPlacement>();
        for (int i : List.of(0, 1, 2, 3, 3, 4)) {
            placements.add(new ItemPlacement("item-" + placements.size(), new Cell(2, 1), templates.get(i).id(), 30));
        }
        persistence.save(new Map("armory", new de.jadventure.business.world.area.Terrain(4, 3, List.of(
                        new de.jadventure.business.world.area.Terrain.Chunk(
                                new de.jadventure.business.world.area.Terrain.ChunkPosition(0, 0), List.of("....", "....", "....")))), new Cell(1, 1),
                java.util.Map.of(), List.of(), java.util.Map.of(), List.of(), placements, List.of(),
                java.util.Map.of("armory-locker", new Cell(1, 1))));
        return worlds.openZone("map:armory");
    }

    /**
     * Submit a simple new order with the controlled fixture time.
     * @param visit current visit
     * @param action requested change
     * @param id piece identity
     * @return committed decision
     * @throws IOException if the change cannot commit
     */
    private PossessionReceipt submit(PlayerVisits.Visit visit, Action action, UUID id) throws IOException {
        return possessions.submit(visit, order(action, id), NOW);
    }

    /**
     * Build a new request with just one piece parameter.
     * @param action desired change
     * @param id piece identity
     * @return new unique order
     */
    private static Order order(Action action, UUID id) {
        return new Order(UUID.randomUUID(), action, id);
    }

    /**
     * Read a piece from a known fixture site.
     * @param area containing area
     * @param index index in placement order
     * @return occupied piece
     */
    private static ItemPiece ground(Area area, int index) {
        return area.findSites().get(index).piece().orElseThrow();
    }

    /**
     * Get one exact carried piece from the live player.
     * @param player booked player
     * @param id expected piece ID
     * @return selected carried piece
     */
    private static ItemPiece owned(Player player, UUID id) {
        return player.ownership().possessions().carriedPiece(id);
    }

    /**
     * Make a new player without initial items.
     * @param name display name
     * @return player before admission
     */
    private static Player player(String name) {
        return Player.builder().name(name).inventory(new Inventory(List.of())).build();
    }

    /**
     * Start a daemon worker for a bounded test operation.
     * @param task operation to execute
     * @return its worker thread
     */
    private static Thread launch(FutureTask<?> task) {
        return Thread.ofPlatform().daemon().start(task);
    }

    /** Inject a failure or pause before using the real JSON batch implementation. */
    private static final class ControlledStore implements Store {
        /** Actual snapshot adapter. */
        private final JsonAttributeStore delegate;
        /** Whether the next batch should fail before storage. */
        private final AtomicBoolean failNext = new AtomicBoolean();
        /** Whether to pause the next batch. */
        private final AtomicBoolean pauseNext = new AtomicBoolean();
        /** Signals an in-progress batch. */
        private final CountDownLatch writing = new CountDownLatch(1);
        /** Releases the paused writer. */
        private final CountDownLatch continueWriting = new CountDownLatch(1);

        /**
         * Wrap the same isolated JSON adapter used by production.
         * @param directory snapshot directory
         */
        private ControlledStore(Path directory) {
            delegate = new JsonAttributeStore(directory);
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            delegate.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            return delegate.load(id);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            if (failNext.getAndSet(false)) {
                throw new IOException("Injected pre-commit write failure");
            }
            if (pauseNext.getAndSet(false)) {
                writing.countDown();
                try {
                    if (!continueWriting.await(TIMEOUT, TimeUnit.SECONDS)) {
                        throw new IOException("Timed out waiting to write test batch");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted before the test batch committed", interrupted);
                }
            }
            delegate.saveAll(snapshots);
        }
    }
}
