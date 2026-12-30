package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.FindSite;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.ItemPlacement;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Check authored ground placement, ownership and refill against real area saves.
 *
 * <p>Compare the shared zone with separate instance loads. Drive deadline-based replenishment and competing removals,
 * then verify the exact piece identities and refusal to act through an unloaded handle.</p>
 */
final class GroundItemsTest {
    /** Definition shared by the zone and separate runs in the fixtures. */
    private static final String MAP = "map:fundwiese";
    /** Bundled shield template in object address form. */
    private static final String SHIELD = "item:uebungsschild";
    /** Fixed time used by the server-side removal and refill calls. */
    private static final Instant START = Instant.parse("2026-01-01T10:00:00Z");
    /** Private directory for map and area snapshots. */
    @TempDir
    Path directory;

    /**
     * The shared zone and two separate instances all get their own shield and material pieces.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-221")
    void opensSharedZoneAndCreatesIndependentPieces() throws IOException {
        var persistence = persistence();
        var world = new WorldMaps(new ObjectManagement(persistence));
        var first = world.createInstance(MAP);
        var second = world.createInstance(MAP);
        var zone = world.openZone(MAP);
        assertSame(zone, world.openZone(MAP));
        assertEquals(3, zone.findSites().size());

        assertEquals(SHIELD, piece(first, 0).templateId());
        assertEquals(SHIELD, piece(first, 1).templateId());
        assertEquals(ItemTemplate.Kind.SHIELD, piece(first, 0).kind());
        assertEquals("", piece(first, 0).stackSize());
        assertEquals("3/20", piece(first, 2).stackSize());
        assertEquals(ItemTemplate.Kind.MATERIAL, piece(first, 2).kind());
        assertEquals(first.findSites().getFirst().placement(), second.findSites().getFirst().placement());
        assertEquals(4, Set.of(piece(first, 0).pieceId(), piece(first, 1).pieceId(),
                piece(second, 0).pieceId(), piece(zone, 0).pieceId()).size());
        assertSame(piece(first, 0), first.takeGroundPiece(piece(first, 0).pieceId(), START).orElseThrow());
        assertTrue(first.findSites().getFirst().piece().isEmpty());
        assertTrue(second.findSites().getFirst().piece().isPresent());
        assertTrue(zone.findSites().getFirst().piece().isPresent());

        ItemTemplate template = persistence.load("item/uebungsschild");
        persistence.save(template);
        assertEquals(template.attributes(), persistence.load("item/uebungsschild").attributes());
        persistence.save(zone);
        var restoredZone = new WorldMaps(new ObjectManagement(persistence())).openZone(MAP);
        assertEquals(piece(zone, 0).attributes(), piece(restoredZone, 0).attributes());
    }

    /**
     * Preserve the deadline and use a single replacement identity across retries and restarts.
     * @throws Exception if a snapshot cannot be read or a concurrent call cannot finish
     */
    @Test
    @Tag("JADV-221")
    void restoresPendingDeadlineAndRefillsOnceWithStableIdentity() throws Exception {
        var persistence = persistence();
        var originalWorld = new WorldMaps(new ObjectManagement(persistence));
        var instance = originalWorld.createInstance(MAP);
        var address = id(instance);
        var original = piece(instance, 0);
        assertSame(original, instance.takeGroundPiece(original.pieceId(), START).orElseThrow());
        assertTrue(instance.takeGroundPiece(original.pieceId(), START.plusSeconds(5)).isEmpty());
        persistence.save(instance);

        var objects = new ObjectManagement(persistence());
        var world = new WorldMaps(objects);
        var restored = objects.id(address.value(), Instance.class).get();
        var due = START.plusSeconds(30);
        assertEquals(due, restored.findSites().getFirst().refillAt().orElseThrow());
        assertTrue(world.refillGroundItems(address, due.minusNanos(1)).isEmpty());
        assertTrue(restored.findSites().getFirst().piece().isEmpty());
        assertEquals(piece(instance, 1).attributes(), piece(restored, 1).attributes());

        var sizes = simultaneously(() -> world.refillGroundItems(address, due).size());
        assertEquals(List.of(0, 1), sizes.stream().sorted().toList());
        ItemPiece replacement = piece(restored, 0);
        assertNotEquals(original.pieceId(), replacement.pieceId());
        assertTrue(restored.takeGroundPiece(original.pieceId(), due).isEmpty());
        assertTrue(world.refillGroundItems(address, due.plusSeconds(100)).isEmpty());

        var replay = new WorldMaps(new ObjectManagement(persistence())).refillGroundItems(address, due);
        assertEquals(List.of(replacement.attributes()), replay.stream().map(ItemPiece::attributes).toList());
        persistence.save(restored);
        var restarted = new ObjectManagement(persistence());
        var savedReplacement = restarted.id(address.value(), Instance.class).get();
        assertEquals(replacement.attributes(), piece(savedReplacement, 0).attributes());
        assertTrue(new WorldMaps(restarted).refillGroundItems(address, due).isEmpty());
    }

    /**
     * A competing removal can return the exact ground piece only once.
     * @throws Exception if the map or concurrent calls fail
     */
    @Test
    @Tag("JADV-221")
    void exactlyOneCompetingRemovalGetsThePiece() throws Exception {
        var instance = new WorldMaps(new ObjectManagement(persistence())).createInstance(MAP);
        UUID pieceId = piece(instance, 0).pieceId();
        var claims = simultaneously(() -> instance.takeGroundPiece(pieceId, START));
        assertEquals(List.of(pieceId), claims.stream().flatMap(java.util.Optional::stream).map(ItemPiece::pieceId).toList());
        assertEquals(START.plusSeconds(30), instance.findSites().getFirst().refillAt().orElseThrow());
        assertTrue(instance.findSites().getFirst().piece().isEmpty());
    }

    /**
     * Restore saved state against the current map and reject a site whose stable key disappears.
     * @throws IOException if the test data cannot be saved
     */
    @Test
    @Tag("JADV-221")
    void restoresLegacySnapshotsAndUsesTheCurrentMapPlacement() throws IOException {
        var persistence = persistence();
        var world = new WorldMaps(new ObjectManagement(persistence));
        var instance = world.createInstance(MAP);
        var legacy = new Instance(instance.map(), UUID.randomUUID());
        persistence.save(legacy);
        assertTrue(persistence.<Instance>load("instance/" + legacy.instanceId()).findSites().isEmpty());
        assertTrue(instance.takeGroundPiece(piece(instance, 0).pieceId(), START).isPresent());
        persistence.save(instance);

        var saved = new JsonAttributeStore(directory).load("instance/" + instance.instanceId());
        var sites = saved.requireList("findSites", AttributeMap.class);
        assertEquals(Set.of("class", "name", "refillAt", "replacementId"), sites.getFirst().values().keySet());
        assertEquals(Set.of("class", "name", "piece"), sites.get(1).values().keySet());
        ItemPiece oldSecond = piece(instance, 1);
        var placements = new ArrayList<>(instance.map().itemPlacements());
        ItemPlacement original = placements.getFirst();
        var changed = new ItemPlacement(original.id(), new Map.Cell(0, 0), "item:flusskiesel", 45);
        placements.set(0, changed);
        ItemPlacement originalSecond = placements.get(1);
        placements.set(1, new ItemPlacement(originalSecond.id(), originalSecond.position(), "item:flusskiesel", 30));
        persistence.save(map("fundwiese", placements));
        var objects = new ObjectManagement(persistence());
        var restored = objects.id(id(instance).value(), Instance.class).get();
        assertEquals(changed, restored.findSites().getFirst().placement());
        assertEquals(START.plusSeconds(30), restored.findSites().getFirst().refillAt().orElseThrow());
        assertEquals(oldSecond.attributes(), piece(restored, 1).attributes());
        assertEquals("item:flusskiesel", piece(new WorldMaps(objects).createInstance(MAP), 1).templateId());
        var replacement = new WorldMaps(objects).refillGroundItems(id(instance), START.plusSeconds(30)).getFirst();
        assertEquals("item:flusskiesel", replacement.templateId());
        restored.takeGroundPiece(replacement.pieceId(), START.plusSeconds(30));
        assertEquals(START.plusSeconds(75), restored.findSites().getFirst().refillAt().orElseThrow());

        persistence.save(map("fundwiese", placements.subList(1, placements.size())));
        var error = assertThrows(IOException.class, () -> persistence().load("instance/" + instance.instanceId()));
        assertTrue(error.getMessage().contains(original.id()));
    }

    /**
     * Reject inconsistent placements, template types, duplicate pieces and stacked shields.
     * @throws IOException if the test fixtures cannot be written
     */
    @Test
    @Tag("JADV-221")
    void rejectsInvalidPlacementAndSavedPieceState() throws IOException {
        var cell = new Map.Cell(0, 0);
        var placement = new ItemPlacement("test", cell, SHIELD, 1);
        assertThrows(IllegalArgumentException.class, () -> map("test", List.of(placement, placement)));
        assertThrows(IllegalArgumentException.class, () -> map("test",
                List.of(new ItemPlacement("test", new Map.Cell(6, 0), SHIELD, 1))));
        assertThrows(IllegalArgumentException.class, () -> new ItemPlacement("test", cell, SHIELD, 0));
        assertThrows(IllegalArgumentException.class, () -> new ItemTemplate("test", "Shield", ItemTemplate.Kind.SHIELD, "2/5"));

        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        persistence.save(map("test", List.of(new ItemPlacement("test", cell, "item:unknown", 1))));
        assertThrows(IOException.class, () -> new WorldMaps(new ObjectManagement(persistence)).createInstance("map:test"));
        store.save("item/unknown", new GameObject("Wrong type").attributes());
        assertThrows(IOException.class, () -> new WorldMaps(new ObjectManagement(persistence)).openZone("map:test"));

        var instance = new WorldMaps(new ObjectManagement(persistence)).createInstance(MAP);
        var first = piece(instance, 0);
        var shield = new LinkedHashMap<>(first.attributes().values());
        shield.put("stackSize", "2/5");
        var saved = new LinkedHashMap<>(instance.attributes().values());
        var sites = new ArrayList<>(instance.attributes().requireList("findSites", AttributeMap.class));
        String instancePath = "instance/" + instance.instanceId();
        sites.set(0, AttributeMap.of(FindSite.class,
                java.util.Map.of("name", instance.findSites().getFirst().placement().id(), "piece", new AttributeMap(shield))));
        saved.put("findSites", sites);
        store.save(instancePath, new AttributeMap(saved));
        assertThrows(IOException.class, () -> persistence.load(instancePath));

        sites.set(0, AttributeMap.of(FindSite.class, java.util.Map.of("name",
                instance.findSites().getFirst().placement().id(), "piece", piece(instance, 1).attributes())));
        saved.put("findSites", sites);
        store.save(instancePath, new AttributeMap(saved));
        assertThrows(IOException.class, () -> persistence.load(instancePath));
    }

    /**
     * A stale area handle cannot remove a piece restored under the same address.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-221")
    void rejectsRemovalThroughAnUnloadedHandle() throws IOException {
        var persistence = persistence();
        var objects = new ObjectManagement(persistence);
        var world = new WorldMaps(objects);
        var zone = world.openZone(MAP);
        var old = objects.load("zone:fundwiese", Area.class).reference().orElseThrow();
        UUID pieceId = piece(zone, 0).pieceId();
        persistence.save(zone);
        objects.unload("zone:fundwiese");

        var current = objects.load("zone:fundwiese", Area.class).reference().orElseThrow();
        assertThrows(IOException.class, () -> world.takeGroundPiece(old, pieceId, START));
        assertEquals(pieceId, world.takeGroundPiece(current, pieceId, START).orElseThrow().pieceId());
        assertTrue(world.takeGroundPiece(current, pieceId, START).isEmpty());
    }

    /**
     * Ground sites on explicit terrain require an available, walkable cell.
     * @throws IOException if the test map cannot be saved or loaded
     */
    @Test
    @Tag("JADV-221")
    void placesGroundPiecesOnlyOnWalkableTerrain() throws IOException {
        var cell = new Map.Cell(1, 0);
        var start = new Map.Cell(0, 0);
        var position = new ChunkPosition(0, 0);
        var placements = List.of(new ItemPlacement("shield", cell, SHIELD, 30));
        var blocked = new Terrain(2, 1, List.of(new Chunk(position, List.of(".#"))));
        assertThrows(IllegalArgumentException.class, () -> new Map("probe", blocked, start, java.util.Map.of(),
                List.of(), java.util.Map.of(), List.of(), placements));

        var open = new Terrain(2, 1, List.of(new Chunk(position, List.of(".."))));
        var persistence = persistence();
        persistence.save(new Map("probe", open, start, java.util.Map.of(), List.of(), java.util.Map.of(),
                List.of(), placements));
        var zone = new WorldMaps(new ObjectManagement(persistence)).openZone("map:probe");
        assertEquals(cell, zone.findSites().getFirst().placement().position());
        assertEquals(SHIELD, piece(zone, 0).templateId());
    }

    /**
     * Start two identical calls together, collecting both observations in submission order.
     * @param action invocation to run twice
     * @param <T> result type of one invocation
     * @return both results
     * @throws Exception if either call fails or times out
     */
    private static <T> List<T> simultaneously(Callable<T> action) throws Exception {
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        Callable<T> gated = () -> {
            ready.countDown();
            if (!go.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Competing call did not start");
            }
            return action.call();
        };
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(gated);
            var second = executor.submit(gated);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            return List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
        }
    }

    /**
     * Open a fresh persistence service for the test directory.
     * @return service backed by the isolated store
     */
    private Persistence persistence() {
        return new Persistence(new JsonAttributeStore(directory));
    }

    /**
     * Read the active piece in the given test site.
     * @param area area containing the site
     * @param index placement index
     * @return piece at the site
     */
    private static ItemPiece piece(Area area, int index) {
        return area.findSites().get(index).piece().orElseThrow();
    }

    /**
     * Obtain the stable area address for an instance.
     * @param instance existing run
     * @return typed address of the run
     */
    private static AreaId id(Instance instance) {
        return new AreaId("instance:" + instance.instanceId());
    }

    /**
     * Define a local map with the selected ground sites.
     * @param name map key
     * @param placements test placements
     * @return map with no NPCs or gates
     */
    private static Map map(String name, List<ItemPlacement> placements) {
        return new Map(name, 6, 4, new Map.Cell(1, 1), java.util.Map.of(), List.of(), placements);
    }
}
