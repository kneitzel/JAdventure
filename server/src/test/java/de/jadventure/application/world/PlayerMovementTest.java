package de.jadventure.application.world;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.data.world.JsonAttributeStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static de.jadventure.application.world.PlayerVisits.MoveResult.ACCEPTED;
import static de.jadventure.application.world.PlayerVisits.MoveResult.SEARCH_LIMIT;
import static de.jadventure.application.world.PlayerVisits.MoveResult.UNREACHABLE;
import static de.jadventure.business.world.player.GridMovement.Gait.RUN;
import static de.jadventure.business.world.player.GridMovement.Gait.WALK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify the server's movement API against managed areas and admitted players.
 *
 * <p>Test deterministic routes, replacements and stops. A due movement step rechecks the confirmed area, gate and
 * occupancy before it can change the stored cell.</p>
 */
class PlayerMovementTest {
    /** Map ID used for independent test definitions. */
    private static final String MAP_ID = "map:uebungsplatz";
    /** Area ID of the test map's shared zone. */
    private static final AreaId ZONE_ID = new AreaId("zone:uebungsplatz");
    /** Nanoseconds used to drive a walk step without a wall clock. */
    private static final long WALK_INTERVAL = Duration.ofMillis(500).toNanos();
    /** Nanoseconds used to drive a run step without a wall clock. */
    private static final long RUN_INTERVAL = Duration.ofMillis(250).toNanos();
    /** Local snapshot directory created separately for each test. */
    @TempDir
    Path directory;
    /** Loads and saves map definitions, areas and players. */
    private Persistence persistence;
    /** Resolves managed area instances and allows unloading them. */
    private ObjectManagement objects;
    /** Starts a shared zone and independent instances. */
    private WorldMaps worldMaps;
    /** Admission and movement service for this server. */
    private PlayerVisits visits;

    /** Create fresh runtime services using the test's snapshot directory. */
    @BeforeEach
    void startServer() {
        persistence = new Persistence(new JsonAttributeStore(directory));
        objects = new ObjectManagement(persistence);
        worldMaps = new WorldMaps(objects);
        visits = new PlayerVisits(objects, worldMaps);
    }

    /**
     * Verify the same shortest detour in two runs, with no diagonal or closed gate step.
     * @throws IOException if a test definition cannot be saved or loaded
     */
    @Test
    @Tag("JADV-219")
    void findsTheSameDetourInBothInstances() throws IOException {
        var start = new Cell(0, 1);
        var target = new Cell(2, 1);
        persistence.save(new Map("uebungsplatz", 3, 3, start, java.util.Map.of("gate", new Cell(1, 1))));
        var expected = List.of(new Cell(0, 2), new Cell(1, 2), new Cell(2, 2), target);

        for (String playerName : List.of("Erin", "Oren")) {
            var instance = worldMaps.createInstance(MAP_ID);
            var visit = visits.enter(player(playerName), new AreaId("instance:" + instance.instanceId()), "start");
            assertEquals(UNREACHABLE, visits.requestMove(visit, new Cell(1, 1), WALK, 0));
            assertEquals(ACCEPTED, visits.requestMove(visit, target, WALK, 0));
            assertEquals(start, visits.advance(visit, WALK_INTERVAL - 1).cell());
            for (int step = 0; step < expected.size(); step++) {
                assertEquals(expected.get(step), visits.advance(visit, WALK_INTERVAL * (step + 1)).cell());
            }
            assertEquals(target, visits.advance(visit, WALK_INTERVAL * 9).cell());
        }
    }

    /**
     * Check both gaits, re-aiming, stopping, and the authority of an unreachable replacement.
     * @throws IOException if the test area cannot be opened
     */
    @Test
    @Tag("JADV-219")
    void replacesAndStopsRoutesAtTheConfirmedCell() throws IOException {
        var visit = visits.enter(player("Erin"), ZONE_ID, "start");
        assertEquals(ACCEPTED, visits.requestMove(visit, new Cell(5, 1), WALK, 0));
        assertEquals(new Cell(1, 1), visits.advance(visit, RUN_INTERVAL).cell());
        assertEquals(new Cell(2, 1), visits.advance(visit, WALK_INTERVAL).cell());

        assertEquals(ACCEPTED, visits.requestMove(visit, new Cell(2, 3), RUN, WALK_INTERVAL));
        assertEquals(new Cell(2, 1), visits.advance(visit, WALK_INTERVAL + RUN_INTERVAL - 1).cell());
        assertEquals(new Cell(2, 2), visits.advance(visit, WALK_INTERVAL + RUN_INTERVAL).cell());
        visits.stop(visit);
        assertEquals(new Cell(2, 2), visits.advance(visit, 3 * WALK_INTERVAL).cell());

        assertEquals(ACCEPTED, visits.requestMove(visit, new Cell(0, 2), RUN, 3 * WALK_INTERVAL));
        assertEquals(UNREACHABLE, visits.requestMove(visit, new Cell(Integer.MAX_VALUE, 2), RUN, 3 * WALK_INTERVAL));
        assertEquals(new Cell(2, 2), visits.advance(visit, 4 * WALK_INTERVAL).cell());
        assertEquals(ACCEPTED, visits.requestMove(visit, new Cell(0, 2), RUN, 4 * WALK_INTERVAL));
        assertEquals(new Cell(1, 2), visits.advance(visit, 10 * WALK_INTERVAL).cell());
        assertEquals(new Cell(1, 2), visits.advance(visit, 10 * WALK_INTERVAL).cell());
        assertEquals(ACCEPTED, visits.requestMove(visit, new Cell(1, 2), RUN, 10 * WALK_INTERVAL));
        assertEquals(new Cell(1, 2), visits.advance(visit, 11 * WALK_INTERVAL).cell());
    }

    /**
     * Close a gate after the route has been planned and check the player after snapshot restoration.
     * @throws IOException if a map or snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-219")
    void checksTheGateAgainAndPersistsOnlyTheConfirmedCell() throws IOException {
        var start = new Cell(0, 0);
        var confirmed = new Cell(1, 0);
        var gateCell = new Cell(2, 0);
        var target = new Cell(3, 0);
        persistence.save(new Map("uebungsplatz", 4, 1, start, java.util.Map.of("gate", gateCell)));
        var zone = worldMaps.openZone(MAP_ID);
        Player player = player("Erin");
        var visit = visits.enter(player, ZONE_ID, "start");
        assertEquals(UNREACHABLE, visits.requestMove(visit, target, WALK, 0));
        zone.setGateOpen("gate", true);
        assertEquals(ACCEPTED, visits.requestMove(visit, target, WALK, 0));
        assertEquals(confirmed, visits.advance(visit, WALK_INTERVAL).cell());

        zone.setGateOpen("gate", false);
        assertEquals(confirmed, visits.advance(visit, 2 * WALK_INTERVAL).cell());
        zone.setGateOpen("gate", true);
        assertEquals(confirmed, visits.advance(visit, 3 * WALK_INTERVAL).cell());

        assertEquals(ACCEPTED, visits.requestMove(visit, target, WALK, 3 * WALK_INTERVAL));
        persistence.save(player);
        startServer();
        Player restored = persistence.load("player/erin");
        var current = visits.restore(restored);
        var expected = new PlayerLocation(ZONE_ID, confirmed);
        assertEquals(expected, restored.location().orElseThrow());
        assertEquals(expected, visits.advance(current, 4 * WALK_INTERVAL));
    }

    /**
     * Race two players for one same-area cell while a player in a separate instance is free to move there.
     * @throws Exception if a snapshot, concurrent step or thread join fails
     */
    @Test
    @Tag("JADV-219")
    void confirmsAtMostOneConcurrentStepIntoAnOccupiedAreaCell() throws Exception {
        var destination = new Cell(1, 1);
        var left = new Cell(0, 1);
        var right = new Cell(2, 1);
        persistence.save(new Map("uebungsplatz", 3, 2, left, java.util.Map.of()));
        var first = visits.enter(player("Erin"), ZONE_ID, "start");
        var second = visits.enter(player("Oren"), ZONE_ID, "start");
        assertEquals(ACCEPTED, visits.requestMove(second, right, RUN, 0));
        assertEquals(destination, visits.advance(second, RUN_INTERVAL).cell());
        assertEquals(UNREACHABLE, visits.requestMove(first, destination, RUN, RUN_INTERVAL));
        assertEquals(right, visits.advance(second, 2 * RUN_INTERVAL).cell());

        var instance = worldMaps.createInstance(MAP_ID);
        var separate = visits.enter(player("Nia"), new AreaId("instance:" + instance.instanceId()), "start");
        assertEquals(ACCEPTED, visits.requestMove(first, destination, RUN, 2 * RUN_INTERVAL));
        assertEquals(ACCEPTED, visits.requestMove(second, destination, RUN, 2 * RUN_INTERVAL));
        assertEquals(ACCEPTED, visits.requestMove(separate, destination, RUN, 2 * RUN_INTERVAL));

        try (var workers = Executors.newFixedThreadPool(2)) {
            var release = new CountDownLatch(1);
            var firstStep = workers.submit(() -> {
                release.await();
                return visits.advance(first, 3 * RUN_INTERVAL).cell();
            });
            var secondStep = workers.submit(() -> {
                release.await();
                return visits.advance(second, 3 * RUN_INTERVAL).cell();
            });
            release.countDown();
            Cell firstCell = firstStep.get();
            Cell secondCell = secondStep.get();
            assertTrue((firstCell.equals(destination) && secondCell.equals(right))
                    || (firstCell.equals(left) && secondCell.equals(destination)));
        }
        assertEquals(destination, visits.advance(separate, 3 * RUN_INTERVAL).cell());
        PlayerVisits.Visit winner = first.location().cell().equals(destination) ? first : second;
        PlayerVisits.Visit loser = winner == first ? second : first;
        Cell losingCell = loser.location().cell();
        assertTrue(visits.leave(winner));
        assertEquals(losingCell, visits.advance(loser, 4 * RUN_INTERVAL).cell());
        assertEquals(ACCEPTED, visits.requestMove(loser, destination, RUN, 4 * RUN_INTERVAL));
        assertEquals(destination, visits.advance(loser, 5 * RUN_INTERVAL).cell());
    }

    /**
     * Block the cell of the north gate guard only where an NPC is actually placed.
     * @throws IOException if a test area or template cannot be opened
     */
    @Test
    @Tag("JADV-219")
    void checksTheCurrentPlacedNpcInEachInstance() throws IOException {
        Instance staffed = worldMaps.createInstance(MAP_ID);
        var watch = staffed.npcs().getFirst().placement().orElseThrow().position();
        var guardVisit = visits.enter(player("Erin"), new AreaId("instance:" + staffed.instanceId()), "start");
        assertEquals(new Cell(4, 2), watch);
        assertEquals(UNREACHABLE, visits.requestMove(guardVisit, watch, WALK, 0));

        // An older run can have no saved guard despite the placement declared on its map.
        var empty = new Instance(staffed.map(), UUID.randomUUID());
        persistence.save(empty);
        var emptyId = new AreaId("instance:" + empty.instanceId());
        var visit = visits.enter(player("Oren"), emptyId, "start");
        assertEquals(ACCEPTED, visits.requestMove(visit, watch, WALK, 0));
        for (int step = 1; step <= 3; step++) {
            assertEquals(new Cell(1 + step, 1), visits.advance(visit, step * WALK_INTERVAL).cell());
        }

        Instance restored = objects.id(emptyId.value(), Instance.class).get();
        Map.NpcPlacement placement = restored.map().npcPlacements().getFirst();
        restored.spawnNpc(objects.id(placement.templateId(), NpcTemplate.class).get(), placement);
        assertEquals(new Cell(4, 1), visits.advance(visit, 4 * WALK_INTERVAL).cell());
    }

    /**
     * Reject stale commands after re-entry, departure and an unload/reload of the same area ID.
     * @throws IOException if a managed area cannot be saved or loaded
     */
    @Test
    @Tag("JADV-219")
    void onlyTheCurrentVisitCanRequestStopOrConfirmMovement() throws IOException {
        var target = new Cell(2, 1);
        var player = player("Erin");
        var old = visits.enter(player, ZONE_ID, "start");
        assertEquals(ACCEPTED, visits.requestMove(old, target, RUN, 0));
        var current = visits.enter(player, ZONE_ID, "start");
        assertEquals(ACCEPTED, visits.requestMove(current, target, RUN, 0));
        assertThrows(IllegalStateException.class, () -> visits.requestMove(old, target, RUN, 0));
        assertThrows(IllegalStateException.class, () -> visits.stop(old));
        assertThrows(IllegalStateException.class, () -> visits.advance(old, RUN_INTERVAL));
        assertEquals(target, visits.advance(current, RUN_INTERVAL).cell());

        assertTrue(visits.leave(current));
        assertThrows(IllegalStateException.class, () -> visits.advance(current, 2 * RUN_INTERVAL));
        var beforeUnload = visits.restore(player);
        assertEquals(ACCEPTED, visits.requestMove(beforeUnload, new Cell(3, 1), RUN, 2 * RUN_INTERVAL));
        persistence.save(worldMaps.openZone(MAP_ID));
        objects.unload(ZONE_ID.value());
        visits.enter(player("Nia"), ZONE_ID, "start");
        assertFalse(visits.leave(beforeUnload));
        var afterReload = visits.restore(player);
        assertThrows(IllegalStateException.class, () -> visits.advance(beforeUnload, 3 * RUN_INTERVAL));
        assertEquals(target, visits.advance(afterReload, 3 * RUN_INTERVAL).cell());
        assertEquals(target, player.location().orElseThrow().cell());
    }

    /**
     * Bound a distant search and keep nearby destinations usable after it exhausts the budget.
     * @throws IOException if the test map cannot be saved or loaded
     */
    @Test
    @Tag("JADV-219")
    void reportsTheSearchLimitAndStillAllowsShortRoutes() throws IOException {
        var start = new Cell(0, 0);
        var nearby = new Cell(1, 0);
        persistence.save(new Map("uebungsplatz", 400, 400, start, java.util.Map.of()));
        var visit = visits.enter(player("Erin"), ZONE_ID, "start");
        assertEquals(ACCEPTED, visits.requestMove(visit, nearby, WALK, 0));
        assertEquals(SEARCH_LIMIT, visits.requestMove(visit, new Cell(399, 399), WALK, 0));
        assertEquals(start, visits.advance(visit, WALK_INTERVAL).cell());

        assertEquals(ACCEPTED, visits.requestMove(visit, nearby, WALK, WALK_INTERVAL));
        assertEquals(nearby, visits.advance(visit, 2 * WALK_INTERVAL).cell());
    }

    /**
     * Build a player with an independently owned empty inventory.
     * @param name display name
     * @return player before admission
     */
    private static Player player(String name) {
        return Player.builder().name(name).inventory(new Inventory(List.of())).build();
    }
}
