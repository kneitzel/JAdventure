package de.jadventure.application.world;

import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Zone;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify shared zones and independent instances using offline-edited map definitions.
 *
 * <p>Persist area-specific state, replace the authored map and restore by address. The cases check incompatible map
 * descriptions and opening areas even without a writable storage directory.</p>
 */
class WorldMapsTest {
    /** Address of the exercise map. */
    private static final String MAP_ID = "map:uebungsplatz";
    /** Stable address of the gate within the exercise map. */
    private static final String GATE = "nordtor";
    /** Address of the shared zone derived from the exercise map. */
    private static final String ZONE_ID = "zone:uebungsplatz";
    /** Original exercise map. */
    private static final Map ORIGINAL = new Map("uebungsplatz", 6, 4,
            new Map.Cell(1, 1), java.util.Map.of(GATE, new Map.Cell(4, 3)));
    /** Updated definition with the same IDs and a moved gate. */
    private static final Map UPDATED = new Map("uebungsplatz", 6, 4,
            new Map.Cell(1, 1), java.util.Map.of(GATE, new Map.Cell(5, 3)));

    /** Isolated directory for stored areas. */
    @TempDir
    Path directory;

    /**
     * Verify gate isolation and restore the saved run against the updated definition.
     * @throws IOException if a store operation fails
     */
    @Test
    @Tag("JADV-213")
    void sharesTheZoneAndRestoresTheSavedInstanceOnTheUpdatedMap() throws IOException {
        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        persistence.save(ORIGINAL);
        assertEquals(ORIGINAL.attributes(), store.load("map/uebungsplatz"));
        var objects = new ObjectManagement(persistence);
        var world = new WorldMaps(objects);

        Zone zone = world.openZone(MAP_ID);
        assertSame(zone, world.openZone(MAP_ID));
        assertSame(zone, objects.id(ZONE_ID, Zone.class).get());
        Instance first = world.createInstance(MAP_ID);
        Instance second = world.createInstance(MAP_ID);
        assertNotEquals(first.instanceId(), second.instanceId());
        assertSame(zone.map(), first.map());
        assertSame(first.map(), second.map());
        assertFalse(first.isGateOpen(GATE));
        assertFalse(second.isGateOpen(GATE));
        assertFalse(zone.isGateOpen(GATE));

        String address = "instance:" + first.instanceId();
        Id<Instance> link = objects.id(address, Instance.class);
        assertSame(first, link.get());
        first.setGateOpen(GATE, true);
        assertFalse(second.isGateOpen(GATE));
        assertFalse(zone.isGateOpen(GATE));
        persistence.save(first);
        String instanceFile = "instance/" + first.instanceId();
        AttributeMap snapshot = store.load(instanceFile);
        assertEquals(MAP_ID, snapshot.require("map", String.class));
        assertEquals(List.of(GATE), snapshot.requireList("openGates", String.class));
        assertEquals(Set.of("class", "name", "instanceId", "map", "openGates"),
                snapshot.values().keySet());
        objects.unload(address);
        assertTrue(link.reference().orElseThrow().reference().isEmpty());

        var offline = new Persistence(new JsonAttributeStore(directory));
        offline.save(UPDATED);
        var legacy = new LinkedHashMap<>(snapshot.values());
        legacy.put("mapRevision", 1);
        store.save(instanceFile, new AttributeMap(legacy));
        var restartedPersistence = new Persistence(new JsonAttributeStore(directory));
        var restartedObjects = new ObjectManagement(restartedPersistence);
        var restarted = new WorldMaps(restartedObjects);
        Instance restored = restartedObjects.id(address, Instance.class).get();
        assertNotSame(first, restored);
        assertEquals(first.instanceId(), restored.instanceId());
        assertEquals(UPDATED.attributes(), restored.map().attributes());
        assertTrue(restored.isGateOpen(GATE));
        restartedPersistence.save(restored);
        assertEquals(snapshot, store.load(instanceFile));
        Instance fresh = restarted.createInstance(MAP_ID);
        assertEquals(UPDATED.attributes(), fresh.map().attributes());
        assertFalse(fresh.isGateOpen(GATE));
        assertFalse(second.isGateOpen(GATE));
        assertFalse(zone.isGateOpen(GATE));
    }

    /**
     * Restore a saved zone rather than replacing it with a new one.
     * @throws IOException if a store operation fails
     */
    @Test
    @Tag("JADV-213")
    void reopensASavedZoneWithItsOwnState() throws IOException {
        var persistence = new Persistence(new JsonAttributeStore(directory));
        var objects = new ObjectManagement(persistence);
        var world = new WorldMaps(objects);
        Zone zone = world.openZone(MAP_ID);
        zone.setGateOpen(GATE, true);
        persistence.save(zone);
        objects.unload(ZONE_ID);

        Zone restored = world.openZone(MAP_ID);
        assertNotSame(zone, restored);
        assertTrue(restored.isGateOpen(GATE));
        assertSame(restored, world.openZone(MAP_ID));
        assertFalse(world.createInstance(MAP_ID).isGateOpen(GATE));
    }

    /**
     * Fail before publishing an invalid snapshot and allow retry after correction.
     * @throws IOException if a store operation fails
     */
    @Test
    @Tag("JADV-213")
    void rejectsMissingMapsUnknownGatesAndMismatchedAddresses() throws IOException {
        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        var objects = new ObjectManagement(persistence);
        var world = new WorldMaps(objects);
        Zone zone = world.openZone(MAP_ID);
        var snapshot = new LinkedHashMap<>(zone.attributes().values());
        objects.unload(ZONE_ID);

        snapshot.put("map", "map:missing");
        store.save("zone/uebungsplatz", new AttributeMap(snapshot));
        var mapFailure = assertThrows(IOException.class, () -> world.openZone(MAP_ID));
        assertTrue(mapFailure.getMessage().contains("Cannot resolve object reference map:missing"));

        snapshot.put("map", MAP_ID);
        snapshot.put("openGates", List.of("unknown"));
        store.save("zone/uebungsplatz", new AttributeMap(snapshot));
        var gateFailure = assertThrows(IOException.class, () -> world.openZone(MAP_ID));
        assertTrue(gateFailure.getMessage().contains("Unknown gate"));

        snapshot.put("openGates", List.of(GATE));
        store.save("zone/wrong", new AttributeMap(snapshot));
        assertThrows(IOException.class, () -> objects.load("zone:wrong", Zone.class));

        store.save("zone/uebungsplatz", new AttributeMap(snapshot));
        assertTrue(world.openZone(MAP_ID).isGateOpen(GATE));
    }

    /**
     * Start a shared zone and an independent instance without configuring file storage.
     * @throws IOException if zone startup tries to require a snapshot
     */
    @Test
    @Tag("JADV-213")
    void opensAreasWithoutAStorageDirectory() throws IOException {
        var persistence = new Persistence(new JsonAttributeStore(Optional.empty()));
        var world = new WorldMaps(new ObjectManagement(persistence));
        Zone zone = world.openZone(MAP_ID);
        assertEquals(ORIGINAL.start(), zone.map().start());
        assertEquals(ORIGINAL.gates(), zone.map().gates());
        assertSame(zone, world.openZone(MAP_ID));
        assertFalse(world.createInstance(MAP_ID).isGateOpen(GATE));
    }
}
