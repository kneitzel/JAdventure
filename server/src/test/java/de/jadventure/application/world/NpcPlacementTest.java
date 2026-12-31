package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.data.world.JsonAttributeStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify that fixed map placements create independent guards and restore saved guards in place.
 *
 * <p>Exercise legacy snapshots without placements and check rejection of duplicate identities, invalid locations and
 * unknown references.</p>
 */
class NpcPlacementTest {
    /** Built-in map with a guard placement. */
    private static final String MAP = "map:uebungsplatz";
    /** Orc soldier template referenced by the guard. */
    private static final String TEMPLATE = "npc:ork-soldat";
    /** Directory for isolated map and instance snapshots. */
    @TempDir
    Path directory;

    /**
     * Restore the placed NPC from a compatible offline map update, keeping independent runs.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-215")
    void createsIndependentGuardsAndRestoresWithoutSpawningAgain() throws IOException {
        var persistence = new Persistence(new JsonAttributeStore(directory));
        var world = new WorldMaps(new ObjectManagement(persistence));
        var first = world.createInstance(MAP);
        var second = world.createInstance(MAP);
        assertEquals(1, first.npcs().size());
        assertEquals(1, second.npcs().size());
        Npc firstGuard = first.npcs().getFirst();
        Npc secondGuard = second.npcs().getFirst();
        var placement = new Npc.Placement("wache-am-nordtor", new Map.Cell(4, 2));
        assertEquals(placement, firstGuard.placement().orElseThrow());
        assertEquals(placement, secondGuard.placement().orElseThrow());
        assertEquals(TEMPLATE, firstGuard.templateId());
        assertNotEquals(firstGuard.npcId(), secondGuard.npcId());
        firstGuard.setHealth(12);
        assertEquals(30, secondGuard.health());
        persistence.save(first);

        Map original = first.map();
        var moved = new Map.NpcPlacement(placement.id(), new Map.Cell(3, 2), TEMPLATE);
        persistence.save(new Map(original.name(), original.width(), original.height(),
                original.start(), original.gates(), List.of(moved)));
        var restarted = new ObjectManagement(new Persistence(new JsonAttributeStore(directory)));
        Instance restored = restarted.id("instance:" + first.instanceId(), Instance.class).get();
        assertEquals(1, restored.npcs().size());
        assertEquals(firstGuard.attributes(), restored.npcs().getFirst().attributes());
        var newRun = new WorldMaps(restarted).createInstance(MAP);
        assertEquals(moved.position(), newRun.npcs().getFirst().placement().orElseThrow().position());

        persistence.save(new Map(original.name(), original.width(), original.height(),
                original.start(), original.gates()));
        var incompatible = new ObjectManagement(new Persistence(new JsonAttributeStore(directory)));
        var error = assertThrows(IOException.class, () -> incompatible.id(
                "instance:" + first.instanceId(), Instance.class).get());
        assertTrue(error.getMessage().contains("Unknown saved NPC placement: " + placement.id()));
    }

    /**
     * Restore a snapshot without placement data without adding the map's guard.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-215")
    void leavesAnOldInstanceWithoutPlacementEntriesUnchanged() throws IOException {
        var persistence = new Persistence(new JsonAttributeStore(directory));
        Map map = persistence.load("map/uebungsplatz");
        var old = new Instance(map, UUID.randomUUID());
        persistence.save(old);

        var restarted = new ObjectManagement(new Persistence(new JsonAttributeStore(directory)));
        Instance restored = restarted.id("instance:" + old.instanceId(), Instance.class).get();
        assertTrue(restored.npcs().isEmpty());
    }

    /**
     * Reject inconsistent placement definitions and invalid template references before starting a run.
     * @throws IOException if the test map cannot be stored
     */
    @Test
    @Tag("JADV-215")
    void rejectsDuplicateIdsOutsidePositionsAndInvalidReferences() throws IOException {
        var cell = new Map.Cell(0, 0);
        var placement = new Map.NpcPlacement("guard", cell, TEMPLATE);
        assertThrows(IllegalArgumentException.class, () -> map(List.of(placement, placement)));
        assertThrows(IllegalArgumentException.class, () -> map(List.of(
                new Map.NpcPlacement("guard", new Map.Cell(2, 0), TEMPLATE))));

        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        persistence.save(map(List.of(new Map.NpcPlacement("guard", cell, "npc:unavailable"))));
        var missingWorld = new WorldMaps(new ObjectManagement(persistence));
        assertThrows(IOException.class, () -> missingWorld.createInstance("map:placement-test"));

        store.save("npc/unavailable", new GameObject("Not an NPC template").attributes());
        var wrongTypeWorld = new WorldMaps(new ObjectManagement(new Persistence(store)));
        assertThrows(IOException.class, () -> wrongTypeWorld.createInstance("map:placement-test"));
    }

    /**
     * Build a small map for invalid placement cases.
     * @param placements candidate NPC placements
     * @return test map
     */
    private static Map map(List<Map.NpcPlacement> placements) {
        return new Map("placement-test", 2, 2, new Map.Cell(0, 0), java.util.Map.of(), placements);
    }
}
