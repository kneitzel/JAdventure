package de.jadventure.application.world;

import de.jadventure.business.world.quest.VisitorCondition;
import de.jadventure.business.world.quest.VisitorCondition.Membership;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.business.world.travel.Passage;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Map.Transition;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.npc.Npc.Motion;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.travel.TravelJournal.Order;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise public travel across exact visits through ordinary snapshots and ordered combat.
 *
 * <p>Check arrival admission, committed departure and pending battle outcomes before publishing the destination. Lost
 * acknowledgements must resolve to the original journey and an unreadable outcome stays fenced.</p>
 */
@Tag("JADV-230")
class TravelServiceTest {
    /** First test zone. */
    private static final AreaId WEST = new AreaId("zone:west");
    /** Second test zone. */
    private static final AreaId EAST = new AreaId("zone:east");
    /** Source and arrival point, shared only as geometry in two different zones. */
    private static final Cell EXIT = new Cell(1, 1);
    /** Fixed decision time used for restart equality. */
    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");
    /** Isolated real JSON snapshots for each test. */
    @TempDir
    Path directory;

    /**
     * Commit across a chunk boundary, restart and replay without undoing a later journey.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-230/A")
    void restoresTheDestinationAndKeepsHistoricalReceiptsReadOnly() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        runtime.maps(false, false);
        var player = player("Robin");
        var origin = runtime.visits.enter(player, WEST, "start");
        Order outbound = order(WEST);
        var moved = runtime.travel.submit(origin, outbound, 10, NOW);
        assertNotSame(origin, moved.visit());
        var arrival = new PlayerLocation(EAST, new Cell(33, 1));
        assertEquals(arrival, moved.visit().location());
        assertEquals(arrival, moved.receipt().orElseThrow().arrival());
        assertThrows(IllegalStateException.class, () -> runtime.travel.receipt(origin, outbound.id()));
        assertThrows(IOException.class, () -> runtime.persistence.save(player("Robin")));

        var restart = new Runtime(new JsonAttributeStore(directory));
        Player restored = restart.persistence.load("player/robin");
        assertTrue(restart.travel.ownsArrival(restored, EAST));
        var blocker = restart.visits.enter(player("Mira"), EAST, "gate");
        assertThrows(IllegalArgumentException.class, () -> restart.visits.restoreArrival(restored));
        restart.visits.leave(blocker);
        var afterRestart = restart.visits.restoreArrival(restored);
        assertEquals(arrival, afterRestart.location());
        assertEquals(moved.receipt(), restart.travel.receipt(afterRestart, outbound.id()));
        assertSame(afterRestart, restart.travel.submit(afterRestart, outbound, 10, NOW).visit());

        var returned = restart.travel.submit(afterRestart, order(EAST), 11, NOW.plusSeconds(1)).visit();
        assertEquals(WEST, returned.location().areaId());
        var replay = restart.travel.submit(returned, outbound, 12, NOW.plusSeconds(2));
        assertSame(returned, replay.visit());
        assertEquals(moved.receipt(), replay.receipt());
        assertThrows(IllegalArgumentException.class, () ->
                restart.travel.submit(returned, new Order(outbound.id(), EAST, "cross"), 12, NOW));
        assertEquals(returned.location(), restart.persistence.<Player>load("player/robin").location().orElseThrow());
    }

    /**
     * Keep an explicitly quoted alternate arrival, then recover the exact debit and result when the reply is lost.
     * @throws IOException if a real travel or wallet snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-230/E")
    void booksTheQuotedAlternateAndOneFareForTheSameAuthorizedCharacter() throws IOException {
        var store = new ControlledStore(directory);
        var runtime = new Runtime(store);
        var access = new VisitorCondition("ferrymen", 0, 1, Membership.MEMBER, false);
        runtime.paidMaps(new Passage(4, Optional.of(access), true, 2, List.of("spare")));
        var robin = player("Robin");
        var origin = runtime.visits.enter(robin, WEST, "start");
        var party = java.util.Map.of(origin.playerId(), "ferry-party");
        var request = order(WEST);
        runtime.persistence.save(new Wallet("robin", 2));
        assertEquals("TRAVEL_ACCESS_REQUIRED", assertThrows(IllegalArgumentException.class,
                () -> runtime.travel.preview(origin, request, NOW, party)).getMessage());
        var book = runtime.persistence.questBook(origin.playerId());
        runtime.persistence.commitQuest(book.withMembership("ferrymen", 1), null);
        assertEquals("TRAVEL_ACCESS_REQUIRED", assertThrows(IllegalArgumentException.class,
                () -> runtime.travel.preview(origin, request, NOW, java.util.Map.of())).getMessage());
        assertEquals("TRAVEL_FUNDS_REQUIRED", assertThrows(IllegalArgumentException.class,
                () -> runtime.travel.preview(origin, request, NOW, party)).getMessage());
        runtime.persistence.save(new Wallet("robin", 10));
        var firstBlocker = runtime.visits.enter(player("Mira"), EAST, "gate");
        var quote = runtime.travel.preview(origin, request, NOW, party);
        assertEquals("spare", quote.passage().entry());
        assertTrue(quote.passage().alternative());
        assertEquals(4, quote.passage().fare());
        assertEquals(origin.token(), quote.passage().sourceVisit());
        runtime.visits.leave(firstBlocker);
        var superseding = runtime.travel.preview(origin, request, NOW, party);
        assertEquals("gate", superseding.passage().entry());
        assertEquals("TRAVEL_QUOTE_REQUIRED", assertThrows(IllegalArgumentException.class,
                () -> runtime.travel.submit(origin, request, quote.id(), 0, NOW, party)).getMessage());
        firstBlocker = runtime.visits.enter(player("Mira"), EAST, "gate");
        var blockedQuote = runtime.travel.preview(origin, request, NOW, party);
        var secondBlocker = runtime.visits.enter(player("Tarin"), EAST, "spare");
        assertTrue(runtime.travel.submit(origin, request, blockedQuote.id(), 0, NOW, party).receipt().isEmpty());
        assertEquals(WEST, runtime.visits.requireCurrent(origin).areaId());
        assertEquals(10, runtime.persistence.<Wallet>load("wallet/robin").balance());
        runtime.visits.leave(secondBlocker);
        var expiredOrder = order(WEST);
        var expired = runtime.travel.preview(origin, expiredOrder, NOW, party);
        assertEquals("TRAVEL_QUOTE_REQUIRED", assertThrows(IllegalArgumentException.class,
                () -> runtime.travel.submit(origin, expiredOrder, expired.id(), 0, expired.until(), party)).getMessage());
        var rejected = runtime.travel.preview(origin, request, NOW, party);
        assertEquals("TRAVEL_ACCESS_REQUIRED", assertThrows(IllegalArgumentException.class,
                () -> runtime.travel.submit(origin, request, rejected.id(), 0, NOW, java.util.Map.of())).getMessage());
        var replacement = runtime.travel.preview(origin, request, NOW, party);
        store.loseAcknowledgment = true;
        var booked = runtime.travel.submit(origin, request, replacement.id(), 0, NOW, party);
        var receipt = booked.receipt().orElseThrow();
        assertEquals(replacement.arrival(), booked.visit().location());
        assertEquals(replacement.passage(), receipt.passage().orElseThrow());
        assertEquals(6, runtime.persistence.<Wallet>load("wallet/robin").balance());
        assertThrows(IllegalStateException.class, () -> runtime.visits.requireCurrent(origin));
        assertEquals(EAST, runtime.visits.requireCurrent(firstBlocker).areaId());
        var replay = runtime.travel.submit(booked.visit(), request, 0, NOW, java.util.Map.of());
        assertEquals(booked.receipt(), replay.receipt());
        assertSame(booked.visit(), replay.visit());
        var restarted = new Runtime(store);
        var saved = restarted.persistence.<Player>load("player/robin");
        var restored = restarted.visits.restoreArrival(saved);
        assertEquals(replacement.arrival(), restored.location());
        assertEquals(receipt, restarted.travel.receipt(restored, request.id()).orElseThrow());
        assertEquals(6, restarted.persistence.<Wallet>load("wallet/robin").balance());
    }

    /**
     * Ignore occupants from an unloaded destination when enforcing the new load's capacity.
     * @throws IOException if a real map cannot be opened and withdrawn
     */
    @Test
    @Tag("JADV-230/E")
    void doesNotCountVisitsFromAnEarlierZoneLoad() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        runtime.paidMaps(new Passage(1, Optional.empty(), false, 1, List.of("spare")));
        runtime.persistence.save(new Wallet("robin", 10));
        var origin = runtime.visits.enter(player("Robin"), WEST, "start");
        var oldDestination = runtime.worlds.openZone("map:east");
        runtime.visits.enter(player("Mira"), EAST, "gate");
        var request = order(WEST);
        assertThrows(IllegalArgumentException.class, () -> runtime.travel.preview(origin, request, NOW, java.util.Map.of()));
        runtime.worlds.withdrawWizardLoad(oldDestination);
        var newDestination = runtime.worlds.openZone("map:east");
        assertNotSame(oldDestination, newDestination);
        var permitted = runtime.travel.preview(origin, request, NOW, java.util.Map.of());
        assertEquals("gate", permitted.passage().entry());
        assertEquals(EAST, runtime.travel.submit(origin, request, permitted.id(), 0, NOW, java.util.Map.of()).visit().location().areaId());
    }

    /**
     * Recover inside the proven destination when a live gate returns to its closed state after restart.
     * @throws IOException if snapshots cannot be read or written
     */
    @Test
    @Tag("JADV-230/A")
    void restoresWithinDestinationWithoutAnExtraAreaSave() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        runtime.maps(true, false);
        var origin = runtime.visits.enter(player("Robin"), WEST, "start");
        runtime.worlds.openZone("map:east").setGateOpen("arrival", true);
        Order order = order(WEST);
        var confirmed = runtime.travel.submit(origin, order, 0, NOW);
        var recorded = confirmed.receipt().orElseThrow();

        var restarted = new Runtime(new JsonAttributeStore(directory));
        assertFalse(restarted.worlds.openZone("map:east").isGateOpen("arrival"));
        Player saved = restarted.persistence.load("player/robin");
        assertEquals(recorded.arrival(), saved.location().orElseThrow());
        var recovered = restarted.visits.restoreArrival(saved);
        assertEquals(new PlayerLocation(EAST, new Cell(33, 0)), recovered.location());
        assertEquals(recorded, restarted.travel.receipt(recovered, order.id()).orElseThrow());
    }

    /**
     * Confirm a due 500 ms walking step before evaluating the first travel in an unstarted arena.
     * @throws IOException if snapshots cannot be read or written
     */
    @Test
    @Tag("JADV-230/C")
    void confirmsDueMovementBeforeTravelWithoutAnArena() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        runtime.maps(false, false);
        var origin = runtime.visits.enter(player("Robin"), WEST, "approach");
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, runtime.visits.requestMove(origin, EXIT, Gait.WALK, 0));
        Order order = order(WEST);
        assertTrue(runtime.travel.submit(origin, order, 9, NOW).receipt().isEmpty());
        assertEquals(new Cell(0, 1), runtime.visits.requireCurrent(origin).cell());
        assertEquals(EAST, runtime.travel.submit(origin, order, 10, NOW).visit().location().areaId());
    }

    /**
     * Reject closed or occupied arrivals, and retain continuity across an atomic store failure.
     * @throws IOException if the fixture or retry cannot be written
     */
    @Test
    @Tag("JADV-230/B")
    void deniesClosedOccupiedAndFailedArrivalsWithoutPublishingThem() throws IOException {
        var store = new ControlledStore(directory);
        var runtime = new Runtime(store);
        runtime.maps(true, false);
        var origin = runtime.visits.enter(player("Robin"), WEST, "start");
        runtime.persistence.save(origin.player());
        Order order = order(WEST);
        var target = runtime.worlds.openZone("map:east");
        assertTrue(runtime.travel.submit(origin, order, 1, NOW).receipt().isEmpty());
        target.setGateOpen("arrival", true);
        var occupied = runtime.visits.enter(player("Mira"), EAST, "gate");
        assertTrue(runtime.travel.submit(origin, order, 2, NOW).receipt().isEmpty());
        runtime.visits.leave(occupied);

        store.fail = true;
        assertThrows(IOException.class, () -> runtime.travel.submit(origin, order, 3, NOW));
        assertEquals(WEST, runtime.visits.requireCurrent(origin).areaId());
        assertTrue(runtime.travel.receipt(origin, order.id()).isEmpty());
        assertEquals(origin.location(), runtime.persistence.<Player>load("player/robin").location().orElseThrow());
        store.fail = false;
        assertEquals(EAST, runtime.travel.submit(origin, order, 4, NOW).visit().location().areaId());
    }

    /**
     * Confirm a durable batch after an acknowledgment failure, or fence its source until recovery.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-230/B")
    void reconcilesLostStoreAcknowledgmentsAndFencesAnUnreadableOutcome() throws IOException {
        var store = new ControlledStore(directory);
        var runtime = new Runtime(store);
        runtime.maps(false, false);
        var first = runtime.visits.enter(player("Robin"), WEST, "start");
        Order confirmed = order(WEST);
        store.loseAcknowledgment = true;
        var booked = runtime.travel.submit(first, confirmed, 1, NOW);
        assertEquals(EAST, booked.visit().location().areaId());
        assertEquals(booked.receipt(), runtime.travel.receipt(booked.visit(), confirmed.id()));
        assertThrows(IllegalStateException.class, () -> runtime.visits.requireCurrent(first));
        runtime.visits.leave(booked.visit());

        var second = runtime.visits.enter(player("Mira"), WEST, "start");
        Order uncertain = order(WEST);
        store.loseAcknowledgment = true;
        store.failReadAfterCommit = true;
        assertThrows(TravelService.UncertainCommit.class, () -> runtime.travel.submit(second, uncertain, 2, NOW));
        assertFalse(runtime.visits.leave(second));
        assertThrows(IllegalStateException.class, () -> runtime.visits.requireCurrent(second));
        assertTrue(runtime.visits.participants(EAST).isEmpty());

        store.blockReads = false;
        Player restored = runtime.persistence.load("player/mira");
        assertThrows(IOException.class, () -> runtime.persistence.save(second.player()));
        var recovered = runtime.visits.restoreArrival(restored);
        assertEquals(EAST, recovered.location().areaId());
        assertEquals(uncertain, runtime.travel.receipt(recovered, uncertain.id()).orElseThrow().order());
        assertSame(recovered, runtime.travel.submit(recovered, uncertain, 3, NOW).visit());
    }

    /**
     * Resolve due attacks and counters before permitting flight, then check exact-token arrival rest.
     * @throws IOException if the fixture or confirmed flight cannot be written
     */
    @Test
    @Tag("JADV-230/C")
    void resolvesCombatBeforeFlightAndBoundsArrivalGrace() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        runtime.maps(false, true);
        var fallen = runtime.visits.enter(player("Robin"), WEST, "start");
        var npc = runtime.worlds.openZone("map:west").npcs().getFirst();
        runtime.combat.advance(fallen, 0);
        fallen.player().publishCombatVitals(new CombatVitals(10, CombatVitals.MAX_ENERGY));
        var attack = new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, new CombatService.NpcTarget(npc.npcId()));
        assertEquals(CombatService.Decision.ACCEPTED, runtime.combat.submit(fallen, attack).decision());
        assertTrue(runtime.travel.submit(fallen, order(WEST), 3, NOW).receipt().isEmpty());
        assertFalse(fallen.player().combatVitals().alive());
        assertEquals(WEST, runtime.visits.requireCurrent(fallen).areaId());

        var alive = runtime.visits.enter(player("Mira"), WEST, "start");
        assertEquals(CombatService.Decision.ACCEPTED, runtime.combat.submit(alive, attack).decision());
        var protectedVisit = runtime.travel.submit(alive, order(WEST), 6, NOW).visit();
        assertEquals(CombatVitals.MAX_HEALTH - 10, protectedVisit.player().combatVitals().health());
        assertEquals(CombatVitals.MAX_ENERGY - 1, protectedVisit.player().combatVitals().energy());
        assertTrue(protectedVisit.hasArrivalRest(85));
        assertFalse(protectedVisit.hasArrivalRest(86));
        runtime.travel.confirmView(protectedVisit, 10);
        assertTrue(protectedVisit.hasArrivalRest(69));
        assertFalse(protectedVisit.hasArrivalRest(70));
        assertThrows(IllegalStateException.class, () -> runtime.travel.confirmView(alive, 11));

        var returnVisit = runtime.travel.submit(protectedVisit, order(EAST), 11, NOW).visit();
        assertEquals(WEST, returnVisit.location().areaId());
        assertFalse(returnVisit.hasArrivalRest(11));
    }

    /**
     * A blow due before departure confirms its reward under the original area before the visit changes.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-230/C")
    void booksDueVictoryBeforePublishingTheDestination() throws IOException {
        var runtime = new Runtime(new JsonAttributeStore(directory));
        runtime.maps(false, true, 1);
        var source = runtime.visits.enter(player("Robin"), WEST, "start");
        var npc = runtime.worlds.openZone("map:west").npcs().getFirst();
        runtime.combat.advance(source, 0);
        var attack = new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, new CombatService.NpcTarget(npc.npcId()));
        assertEquals(CombatService.Decision.ACCEPTED, runtime.combat.submit(source, attack).decision());

        var destination = runtime.travel.submit(source, order(WEST), 3, NOW).visit();

        assertEquals(EAST, destination.location().areaId());
        assertEquals(0, npc.health());
        assertTrue(runtime.worlds.openZone("map:west").pendingVictory(npc.npcId()).isEmpty());
        assertTrue(runtime.rewards.inbox(destination, NOW).experience() > 0);
    }

    /**
     * A nearby normal guard ignores the arrival until the first-view grace ends.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-230/C")
    void ordinaryGuardRespectsConfirmedArrivalGrace() throws IOException {
        var store = new JsonAttributeStore(directory);
        var runtime = new Runtime(store);
        runtime.maps(false, false);
        var behavior = new AttributeMap(java.util.Map.of("id", "npc-behavior:patrol-guard",
                "parameters", new AttributeMap(java.util.Map.of("interval", 1, "sight", 6))));
        store.save("npc/arrival-guard", AttributeMap.of(NpcTemplate.class, java.util.Map.of("name", "Guard",
                "key", "arrival-guard", "maxHealth", 30, "behavior", behavior)));
        Map east = runtime.persistence.load("map/east");
        runtime.persistence.save(new Map(east.name(), east.terrain(), east.start(), east.gates(),
                List.of(new NpcPlacement("near", new Cell(34, 1), "npc:arrival-guard")), east.entries(),
                List.of(), List.of(), List.copyOf(east.transitions().values())));
        var from = runtime.visits.enter(player("Robin"), WEST, "start");
        var arrival = runtime.travel.submit(from, order(WEST), 0, NOW).visit();
        var resident = runtime.worlds.openZone("map:east").npcs().getFirst();
        var guard = new CombatService.NpcTarget(resident.npcId());
        runtime.travel.confirmView(arrival, 0);
        for (long step = 0; step < 60; step++) {
            runtime.combat.advance(EAST, step, NOW, java.util.Map.of());
        }
        assertTrue(runtime.combat.opponent(arrival, guard).isEmpty());
        runtime.combat.advance(EAST, 60, NOW, java.util.Map.of());
        assertEquals(arrival.playerId(), runtime.combat.opponent(arrival, guard).orElseThrow());
    }

    /**
     * Retain an old valid target after departure or finish the attempt before proximity alone starts another.
     * @param existingThreat whether the other actor has contributed before the departure
     * @throws IOException if the fixture or travel cannot be stored
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Tag("JADV-230/C")
    void departingOpponentDoesNotTurnANearbyBystanderIntoOldThreat(boolean existingThreat) throws IOException {
        var store = new JsonAttributeStore(directory);
        var runtime = new Runtime(store);
        runtime.maps(false, false);
        var behavior = new AttributeMap(java.util.Map.of("id", "npc-behavior:patrol-guard",
                "parameters", new AttributeMap(java.util.Map.of("interval", 1, "sight", 6))));
        store.save("npc/exit-guard", AttributeMap.of(NpcTemplate.class, java.util.Map.of("name", "Guard",
                "key", "exit-guard", "maxHealth", 100, "behavior", behavior)));
        Map west = runtime.persistence.load("map/west");
        runtime.persistence.save(new Map(west.name(), west.terrain(), west.start(), west.gates(),
                List.of(new NpcPlacement("near", new Cell(2, 1), "npc:exit-guard")),
                java.util.Map.of("nearby", new Cell(2, 0)), List.of(), List.of(), List.copyOf(west.transitions().values())));
        var departing = runtime.visits.enter(player("Robin"), WEST, "start");
        var npc = runtime.worlds.openZone("map:west").npcs().getFirst();
        var guard = new CombatService.NpcTarget(npc.npcId());
        runtime.combat.advance(WEST, 0, NOW, java.util.Map.of());
        assertEquals(departing.playerId(), runtime.combat.opponent(departing, guard).orElseThrow());
        var other = runtime.visits.enter(player("Mira"), WEST, "nearby");
        if (existingThreat) {
            for (var member : List.of(departing, other)) {
                var attack = new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, guard);
                assertEquals(CombatService.Decision.ACCEPTED, runtime.combat.submit(member, attack).decision());
            }
            runtime.combat.advance(WEST, 1, NOW, java.util.Map.of());
            runtime.combat.advance(WEST, 2, NOW, java.util.Map.of());
            assertEquals(departing.playerId(), runtime.combat.opponent(departing, guard).orElseThrow());
        }
        long departure = existingThreat ? 2 : 0;
        assertEquals(EAST, runtime.travel.submit(departing, order(WEST), departure, NOW).visit().location().areaId());
        runtime.combat.advance(WEST, departure + 1, NOW, java.util.Map.of());
        if (existingThreat) {
            assertEquals(other.playerId(), runtime.combat.opponent(other, guard).orElseThrow());
        } else {
            assertTrue(runtime.combat.opponent(other, guard).isEmpty());
            assertEquals(Motion.RESTING, npc.motion());
            for (long step = 2; step <= 61; step++) {
                runtime.combat.advance(WEST, step, NOW, java.util.Map.of());
            }
            assertEquals(other.playerId(), runtime.combat.opponent(other, guard).orElseThrow());
        }
    }

    /**
     * Create an unarmed participant.
     * @param name concrete player name
     * @return player ready for world admission
     */
    private static Player player(String name) {
        return new Player(name, new Inventory(List.of()));
    }

    /**
     * Create a distinct client order at the named cross-zone exit.
     * @param source expected source zone
     * @return fresh intent
     */
    private static Order order(AreaId source) {
        return new Order(UUID.randomUUID(), source, "cross");
    }

    /** Test setup with a fully isolated store and ordinary service wiring. */
    private static final class Runtime {
        /** Store-facing application authority. */
        private final Persistence persistence;
        /** Builds managed map and zone objects. */
        private final WorldMaps worlds;
        /** Registry for real visits. */
        private final PlayerVisits visits;
        /** Controlled-step combat service. */
        private final CombatService combat;
        /** Books combat rewards through the original exact area. */
        private final RewardService rewards;
        /** Ordinary public travel application entry point. */
        private final TravelService travel;

        /**
         * Start a separate runtime with the supplied store.
         * @param store isolated persistent test store
         */
        private Runtime(Store store) {
            persistence = new Persistence(store);
            var objects = new ObjectManagement(persistence);
            worlds = new WorldMaps(objects);
            visits = new PlayerVisits(objects, worlds);
            var possessions = new PossessionService(visits, persistence);
            rewards = new RewardService(visits, persistence, possessions);
            combat = new CombatService(visits, rewards);
            travel = new TravelService(visits, combat, persistence);
        }

        /**
         * Write two bidirectionally linked authored definitions and optional combat or gate.
         * @param gate whether to guard East's arrival with an initially closed gate
         * @param npc whether to place the stationary hostile at the western exit
         * @throws IOException if definitions cannot be saved
         */
        private void maps(boolean gate, boolean npc) throws IOException {
            maps(gate, npc, 100);
        }

        /**
         * Write two bidirectionally linked authored definitions with a controlled guard.
         * @param gate whether to guard East's arrival with an initially closed gate
         * @param npc whether to place the stationary hostile at the western exit
         * @param health initial health of the guard if present
         * @throws IOException if definitions cannot be saved
         */
        private void maps(boolean gate, boolean npc, int health) throws IOException {
            Cell east = new Cell(33, 1);
            if (npc) {
                persistence.save(new NpcTemplate("travel-guard", "Guard", health));
            }
            var terrain = new Terrain(36, 4, List.of(
                    new Chunk(new ChunkPosition(0, 0), Collections.nCopies(4, ".".repeat(32))),
                    new Chunk(new ChunkPosition(1, 0), Collections.nCopies(4, "...."))));
            persistence.save(new Map("west", terrain, EXIT, java.util.Map.of(),
                    npc ? List.of(new NpcPlacement("guard", new Cell(2, 1), "npc:travel-guard")) : List.of(),
                    java.util.Map.of("gate", EXIT, "approach", new Cell(0, 1)), List.of(), List.of(),
                    List.of(new Transition("cross", EXIT, EAST, "gate"))));
            persistence.save(new Map("east", terrain, east,
                    gate ? java.util.Map.of("arrival", east) : java.util.Map.of(), List.of(),
                    java.util.Map.of("gate", east), List.of(), List.of(),
                    List.of(new Transition("cross", east, WEST, "gate"))));
        }

        /**
         * Author a paid exit with a separate primary and alternate arrival in the same destination.
         * @param passage chosen conditions and payment terms
         * @throws IOException if the two test maps cannot be saved
         */
        private void paidMaps(Passage passage) throws IOException {
            var terrain = new Terrain(4, 3, List.of(new Chunk(new ChunkPosition(0, 0), Collections.nCopies(3, "...."))));
            persistence.save(new Map("west", terrain, EXIT, java.util.Map.of(), List.of(), java.util.Map.of("gate", EXIT),
                    List.of(), List.of(), List.of(new Transition("cross", EXIT, EAST, "gate", Optional.of(passage)))));
            persistence.save(new Map("east", terrain, EXIT, java.util.Map.of(), List.of(),
                    java.util.Map.of("gate", EXIT, "spare", new Cell(2, 1)), List.of(), List.of(), List.of()));
        }
    }

    /** Store wrapper that fails the complete travel transaction before any change. */
    private static final class ControlledStore implements Store {
        /** Real isolated JSON files. */
        private final JsonAttributeStore disk;
        /** Whether the next batch should be rejected. */
        private boolean fail;
        /** Whether the next batch loses its response after writing. */
        private boolean loseAcknowledgment;
        /** Whether the lost response also disables subsequent reads. */
        private boolean failReadAfterCommit;
        /** Whether a temporary read outage is currently active. */
        private boolean blockReads;

        /**
         * Use the ordinary JSON store except for injected batch rejection.
         * @param directory isolated snapshots
         */
        private ControlledStore(Path directory) {
            disk = new JsonAttributeStore(directory);
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            disk.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            if (fail) {
                throw new IOException("Controlled travel write failure");
            }
            disk.saveAll(snapshots);
            if (loseAcknowledgment) {
                loseAcknowledgment = false;
                blockReads = failReadAfterCommit;
                throw new IOException("Controlled lost commit acknowledgment");
            }
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            if (blockReads) {
                throw new IOException("Controlled read outage");
            }
            return disk.load(id);
        }
    }
}
