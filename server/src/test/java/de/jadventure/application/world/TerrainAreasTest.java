package de.jadventure.application.world;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.ProtectionZone;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static de.jadventure.application.world.PlayerVisits.MoveResult.ACCEPTED;
import static de.jadventure.application.world.PlayerVisits.MoveResult.UNREACHABLE;
import static de.jadventure.business.world.player.GridMovement.Gait.WALK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Validate authored terrain and area isolation through normal movement and persistence.
 *
 * <p>Cross chunk boundaries, check terrain and gate admission, and race movement with unload. Independent areas can
 * move while a blocked request waits on its own area.</p>
 */
class TerrainAreasTest {
    /** Test definition address. */
    private static final String MAP_ID = "map:ufer";
    /** Shared zone address. */
    private static final AreaId ZONE_ID = new AreaId("zone:ufer");
    /** Simulated cadence for confirmed walk steps. */
    private static final long WALK_INTERVAL = Duration.ofMillis(500).toNanos();
    /** Time limit for coordinating deliberately blocked worker threads. */
    private static final long WAIT_SECONDS = 3;
    /** Store isolated from both player data and other test cases. */
    @TempDir
    Path directory;
    /** File adapter for asserting the persisted map and area shapes. */
    private JsonAttributeStore store;
    /** Reads and writes snapshots. */
    private Persistence persistence;
    /** Directory of currently managed objects. */
    private ObjectManagement objects;
    /** Opens the zone and separate instances. */
    private WorldMaps worldMaps;
    /** Owns admission and movement. */
    private PlayerVisits visits;

    /** Create fresh runtime services using the isolated snapshot directory. */
    @BeforeEach
    void startServer() {
        store = new JsonAttributeStore(directory);
        persistence = new Persistence(store);
        objects = new ObjectManagement(persistence);
        worldMaps = new WorldMaps(objects);
        visits = new PlayerVisits(objects, worldMaps);
    }

    /**
     * Load a rectangle with partial edge chunks and walk across both axes within one visit.
     * @throws IOException if a test definition cannot be saved or loaded
     */
    @Test
    @Tag("JADV-220")
    @Tag("JADV-220/A")
    void loadsNamedEntriesAndWalksAcrossBothChunkEdges() throws IOException {
        Map definition = map(true);
        persistence.save(definition);
        Map loaded = persistence.load("map/ufer");
        assertEquals(definition.attributes(), loaded.attributes());
        assertEquals(32, loaded.terrain().chunk(new ChunkPosition(0, 0)).orElseThrow().width());
        assertEquals(32, loaded.terrain().chunk(new ChunkPosition(0, 0)).orElseThrow().height());
        assertEquals(3, loaded.terrain().chunk(new ChunkPosition(1, 0)).orElseThrow().width());
        assertEquals(2, loaded.terrain().chunk(new ChunkPosition(0, 1)).orElseThrow().height());
        assertEquals(3, loaded.terrain().chunk(new ChunkPosition(1, 1)).orElseThrow().width());
        assertEquals(2, loaded.terrain().chunk(new ChunkPosition(1, 1)).orElseThrow().height());
        assertTrue(loaded.terrain().chunk(new ChunkPosition(2, 0)).isEmpty());

        var visit = visits.enter(player("Erin"), ZONE_ID, "start");
        var east = visits.enter(player("Oren"), ZONE_ID, "east");
        var south = visits.enter(player("Nia"), ZONE_ID, "south");
        assertEquals(new Cell(31, 31), visit.location().cell());
        assertEquals(new Cell(34, 30), east.location().cell());
        assertEquals(new Cell(30, 33), south.location().cell());
        assertEquals(ACCEPTED, visits.requestMove(visit, new Cell(33, 33), WALK, 0));
        var path = List.of(new Cell(32, 31), new Cell(33, 31), new Cell(33, 32), new Cell(33, 33));
        for (int step = 0; step < path.size(); step++) {
            assertEquals(new PlayerLocation(ZONE_ID, path.get(step)), visits.advance(visit, WALK_INTERVAL * (step + 1)));
        }
        assertEquals(visit.location(), visits.requireCurrent(visit));
        assertTrue(loaded.terrain().isWalkable(new Cell(34, 33)));
        assertFalse(loaded.terrain().isWalkable(new Cell(35, 33)));
    }

    /**
     * Reject entry, restoration and movement when the required terrain cannot be used.
     * @throws IOException if a fixture cannot be saved or loaded
     */
    @Test
    @Tag("JADV-220")
    @Tag("JADV-220/B")
    void deniesMissingBlockedAndOutOfBoundsCells() throws IOException {
        persistence.save(map(false));
        Map loaded = persistence.load("map/ufer");
        assertTrue(loaded.terrain().chunk(new ChunkPosition(1, 1)).isEmpty());
        var activePlayer = player("Erin");
        var visit = visits.enter(activePlayer, ZONE_ID, "start");
        assertThrows(IllegalArgumentException.class, () -> visits.enter(activePlayer, ZONE_ID, "unavailable"));
        assertThrows(IllegalArgumentException.class, () -> visits.enter(activePlayer, ZONE_ID, "blocked"));
        assertThrows(IllegalArgumentException.class, () -> visits.enter(activePlayer, ZONE_ID, "unknown"));
        assertEquals(visit.location(), visits.requireCurrent(visit));

        var savedPlayer = player("Oren");
        savedPlayer.recordLocation(new PlayerLocation(ZONE_ID, new Cell(32, 32)));
        persistence.save(savedPlayer);
        Player restored = persistence.load("player/oren");
        assertThrows(IllegalArgumentException.class, () -> visits.restore(restored));
        assertEquals(ACCEPTED, visits.requestMove(visit, new Cell(33, 31), WALK, 0));
        assertEquals(UNREACHABLE, visits.requestMove(visit, new Cell(32, 32), WALK, 0));
        assertEquals(UNREACHABLE, visits.requestMove(visit, new Cell(30, 31), WALK, 0));
        assertEquals(UNREACHABLE, visits.requestMove(visit, new Cell(35, 31), WALK, 0));
        assertEquals(new Cell(31, 31), visits.advance(visit, WALK_INTERVAL).cell());
    }

    /**
     * Validate explicit page dimensions and immutability while preserving the original map form.
     * @throws IOException if the old map cannot be saved or loaded
     */
    @Test
    @Tag("JADV-220")
    @Tag("JADV-220/C")
    void validatesChunkRowsAndKeepsLegacyTerrainImplicit() throws IOException {
        var initialRows = new ArrayList<>(List.of("...", "..."));
        var corner = new Chunk(new ChunkPosition(1, 1), initialRows);
        initialRows.set(0, "###");
        assertEquals("...", corner.rows().getFirst());
        assertThrows(UnsupportedOperationException.class, () -> corner.rows().set(0, "###"));
        assertThrows(IllegalArgumentException.class, () -> new Terrain(35, 34, List.of(corner, corner)));
        assertThrows(IllegalArgumentException.class, () -> new Terrain(35, 33, List.of(corner)));
        assertThrows(IllegalArgumentException.class, () -> new Terrain(32, 32, List.of(corner)));
        assertThrows(IllegalArgumentException.class, () -> new Chunk(new ChunkPosition(0, 0), List.of(".?")));
        assertThrows(IllegalArgumentException.class, () -> new Terrain(32_769, 1, List.of()));
        assertFalse(new Terrain(35, 34, List.of()).isWalkable(new Cell(0, 0)));

        var legacy = new Map("alt", 35, 34, new Cell(0, 0), java.util.Map.of());
        persistence.save(legacy);
        assertFalse(store.load("map/alt").values().containsKey("terrain"));
        Map restored = persistence.load("map/alt");
        assertTrue(restored.terrain().isWalkable(new Cell(34, 33)));
        assertEquals(List.of("...", "..."), restored.terrain().chunk(new ChunkPosition(1, 1)).orElseThrow().rows());
    }

    /** Verify that protection is half-open and blocks both incoming and outgoing harmful actions. */
    @Test
    @Tag("JADV-220")
    @Tag("JADV-220/D")
    void exposesTheProtectedBoundaryToGameplay() {
        Map map = map(true);
        var boundary = new Cell(31, 31);
        var lastProtected = new Cell(32, 32);
        var west = new Cell(30, 32);
        var east = new Cell(33, 32);
        var south = new Cell(32, 33);
        assertTrue(map.isProtected(boundary));
        assertTrue(map.isProtected(lastProtected));
        assertFalse(map.isProtected(east));
        assertFalse(map.isProtected(south));
        assertFalse(map.allowsHarm(east, boundary));
        assertFalse(map.allowsHarm(boundary, east));
        assertFalse(map.allowsHarm(boundary, lastProtected));
        assertFalse(map.allowsHarm(west, east));
        assertFalse(map.allowsHarm(east, west));
        assertFalse(map.allowsHarm(east, south));
        assertTrue(map.allowsHarm(east, new Cell(34, 32)));
        assertFalse(map.allowsHarm(east, new Cell(35, 33)));
        assertFalse(map(false).allowsHarm(new Cell(33, 31), new Cell(33, 33)));
    }

    /**
     * Reopen a saved instance with the same managed map and chunks as a new independent instance.
     * @throws IOException if a fixture cannot be saved or loaded
     */
    @Test
    @Tag("JADV-220")
    @Tag("JADV-220/E")
    void sharesChunksWhileKeepingRestoredAreaStateSeparate() throws IOException {
        persistence.save(map(true));
        Instance first = worldMaps.createInstance(MAP_ID);
        first.setGateOpen("gate", true);
        persistence.save(first);
        var snapshot = store.load("instance/" + first.instanceId());
        assertEquals(MAP_ID, snapshot.require("map", String.class));
        assertFalse(snapshot.values().containsKey("terrain"));

        startServer();
        Instance second = worldMaps.createInstance(MAP_ID);
        Instance restored = objects.id(id(first).value(), Instance.class).get();
        assertNotSame(first, restored);
        assertSame(second.map().terrain(), restored.map().terrain());
        var corner = new ChunkPosition(1, 1);
        assertSame(second.map().terrain().chunk(corner).orElseThrow(), restored.map().terrain().chunk(corner).orElseThrow());
        Id<Map> mapLink = objects.load(MAP_ID, Map.class);
        var oldHandle = mapLink.reference().orElseThrow();
        objects.unload(MAP_ID);
        assertTrue(oldHandle.reference().isEmpty());
        Instance third = worldMaps.createInstance(MAP_ID);
        assertSame(restored.map().terrain(), third.map().terrain());
        assertSame(restored.map().terrain().chunk(corner).orElseThrow(), third.map().terrain().chunk(corner).orElseThrow());
        assertTrue(oldHandle.reference().isEmpty());
        assertTrue(restored.isGateOpen("gate"));
        assertFalse(second.isGateOpen("gate"));
        var visit = visits.enter(player("Erin"), id(restored), "start");
        assertTrue(visits.participants(id(second)).isEmpty());
        assertEquals(id(restored), visit.location().areaId());
    }

    /**
     * Hold one area monitor and block a real movement request before moving a player in another area.
     * @throws Exception if a snapshot, asynchronous step or synchronization check fails
     */
    @Test
    @Tag("JADV-220")
    @Tag("JADV-220/F")
    void independentAreaMovesWhileAnotherRequestWaitsForItsMonitor() throws Exception {
        persistence.save(map(true));
        Instance first = worldMaps.createInstance(MAP_ID);
        Instance second = worldMaps.createInstance(MAP_ID);
        var a = visits.enter(player("Erin"), id(first), "start");
        var b = visits.enter(player("Oren"), id(second), "start");
        var target = new Cell(32, 31);
        var requestA = new FutureTask<>(() -> visits.requestMove(a, target, WALK, 0));
        var movementB = new FutureTask<>(() -> {
            assertEquals(ACCEPTED, visits.requestMove(b, target, WALK, 0));
            return visits.advance(b, WALK_INTERVAL);
        });
        synchronized (first) {
            awaitBlocked(Thread.ofPlatform().daemon().start(requestA));
            Thread.ofPlatform().daemon().start(movementB);
            assertEquals(target, movementB.get(WAIT_SECONDS, TimeUnit.SECONDS).cell());
            assertFalse(requestA.isDone());
        }
        assertEquals(ACCEPTED, requestA.get(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    /**
     * A pending old step and unload cannot affect a replacement visit or a newly loaded area.
     * @throws Exception if an asynchronous operation or fixture fails
     */
    @Test
    @Tag("JADV-220")
    @Tag("JADV-220/G")
    void revalidatesAWaitingStepAndUnloadAfterReplacement() throws Exception {
        persistence.save(map(true));
        Instance first = worldMaps.createInstance(MAP_ID);
        Instance second = worldMaps.createInstance(MAP_ID);
        persistence.save(first);
        var player = player("Erin");
        var old = visits.enter(player, id(first), "start");
        assertEquals(ACCEPTED, visits.requestMove(old, new Cell(32, 31), WALK, 0));
        var oldStep = new FutureTask<>(() -> visits.advance(old, WALK_INTERVAL));
        var oldUnload = new FutureTask<>(() -> {
            objects.unload(id(first).value());
            return null;
        });
        var replacement = new FutureTask<>(() -> visits.enter(player, id(second), "east"));
        Instance reloaded;
        synchronized (first) {
            awaitBlocked(Thread.ofPlatform().daemon().start(oldStep));
            awaitBlocked(Thread.ofPlatform().daemon().start(oldUnload));
            Thread.ofPlatform().daemon().start(replacement);
            assertEquals(new Cell(34, 30), replacement.get(WAIT_SECONDS, TimeUnit.SECONDS).location().cell());
            objects.unload(id(first).value());
            reloaded = objects.id(id(first).value(), Instance.class).get();
            assertNotSame(first, reloaded);
        }
        oldUnload.get(WAIT_SECONDS, TimeUnit.SECONDS);
        var failed = assertThrows(ExecutionException.class, () -> oldStep.get(WAIT_SECONDS, TimeUnit.SECONDS));
        assertInstanceOf(IllegalStateException.class, failed.getCause());
        assertSame(reloaded, objects.id(id(first).value(), Instance.class).get());
        assertEquals(replacement.get().location(), player.location().orElseThrow());
    }

    /**
     * Wait for a real monitor acquisition attempt before allowing the independent operation.
     * @param thread worker expected to block on the held monitor
     * @throws InterruptedException if the test thread was interrupted
     */
    private static void awaitBlocked(Thread thread) throws InterruptedException {
        long start = System.nanoTime();
        while (thread.getState() != Thread.State.BLOCKED && thread.isAlive()
                && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(WAIT_SECONDS)) {
            Thread.sleep(1);
        }
        assertEquals(Thread.State.BLOCKED, thread.getState());
    }

    /**
     * Build the rectangular fixture, optionally withholding its southeastern chunk.
     * @param complete whether the corner chunk is available
     * @return test map with a protected settlement across the chunk boundary
     */
    private static Map map(boolean complete) {
        var southwest = new ArrayList<>(Collections.nCopies(32, ".".repeat(32)));
        southwest.set(31, ".".repeat(30) + "#.");
        var chunks = new ArrayList<>(List.of(new Chunk(new ChunkPosition(0, 0), southwest),
                new Chunk(new ChunkPosition(1, 0), Collections.nCopies(32, "...")),
                new Chunk(new ChunkPosition(0, 1), Collections.nCopies(2, ".".repeat(32)))));
        if (complete) {
            chunks.add(new Chunk(new ChunkPosition(1, 1), List.of("...", "...")));
        }
        return new Map("ufer", new Terrain(35, 34, chunks), new Cell(31, 31),
                java.util.Map.of("gate", new Cell(34, 31)), List.of(),
                java.util.Map.of("east", new Cell(34, 30), "south", new Cell(30, 33),
                        "unavailable", new Cell(32, 32), "blocked", new Cell(30, 31)),
                List.of(new ProtectionZone(31, 31, 2, 2)));
    }

    /**
     * Obtain the typed address of a run.
     * @param instance managed area
     * @return instance address
     */
    private static AreaId id(Instance instance) {
        return new AreaId("instance:" + instance.instanceId());
    }

    /**
     * Create an individual player with an empty inventory.
     * @param name display name
     * @return player before entry
     */
    private static Player player(String name) {
        return Player.builder().name(name).inventory(new Inventory(List.of())).build();
    }
}
