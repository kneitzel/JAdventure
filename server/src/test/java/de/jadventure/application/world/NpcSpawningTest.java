package de.jadventure.application.world;

import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify template-based spawning with real map and area persistence.
 *
 * <p>Create several NPCs using one reusable template. Existing saved NPCs preserve their recorded values even when
 * later spawns use changed template data.</p>
 */
class NpcSpawningTest {
    /** Address of the bundled orc soldier template. */
    private static final String TEMPLATE = "npc:ork-soldat";
    /** Map used by both instances. */
    private static final String MAP = "map:npc-probe";

    /** Isolated directory for the template and instance snapshots. */
    @TempDir
    Path directory;

    /**
     * Isolate manual creation from the placements of the built-in exercise map.
     * @throws IOException if the test map cannot be stored
     */
    @BeforeEach
    void saveMapWithoutPlacements() throws IOException {
        new Persistence(new JsonAttributeStore(directory)).save(
                new Map("npc-probe", 4, 4, new Map.Cell(0, 0), java.util.Map.of()));
    }

    /**
     * Save the bundled template, load it back and spawn independent orcs in two instances.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-214")
    void createsIndependentOrcsFromTheSameSavedTemplate() throws IOException {
        var persistence = new Persistence(new JsonAttributeStore(directory));
        NpcTemplate bundled = persistence.load("npc/ork-soldat");
        persistence.save(bundled);
        assertTrue(Files.isRegularFile(directory.resolve("npc~ork-soldat.json")));

        var objects = new ObjectManagement(persistence);
        NpcTemplate template = objects.id(TEMPLATE, NpcTemplate.class).get();
        assertNotSame(bundled, template);
        assertEquals(bundled.attributes(), template.attributes());
        assertEquals("Ork-Soldat", template.name());
        assertEquals(30, template.maxHealth());

        var world = new WorldMaps(objects);
        Instance first = world.createInstance(MAP);
        Instance second = world.createInstance(MAP);
        Npc firstOrc = first.spawnNpc(template);
        Npc secondOrc = second.spawnNpc(template);

        assertNotEquals(first.instanceId(), second.instanceId());
        assertNotSame(firstOrc, secondOrc);
        assertNotEquals(firstOrc.npcId(), secondOrc.npcId());
        assertEquals(TEMPLATE, firstOrc.templateId());
        assertEquals(TEMPLATE, secondOrc.templateId());
        assertEquals(template.name(), firstOrc.name());
        assertEquals(template.name(), secondOrc.name());
        assertEquals(30, firstOrc.health());
        assertEquals(30, secondOrc.health());
        firstOrc.setHealth(12);
        assertEquals(12, firstOrc.health());
        assertEquals(30, secondOrc.health());
        assertEquals(30, template.maxHealth());
        assertEquals(List.of(firstOrc), first.npcs());
        assertEquals(List.of(secondOrc), second.npcs());
    }

    /**
     * Restore an embedded NPC after an offline update of its template.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-214")
    void restoresTheExistingOrcAndUsesNewTemplateValuesForNewOrcs() throws IOException {
        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        var objects = new ObjectManagement(persistence);
        var template = objects.id(TEMPLATE, NpcTemplate.class).get();
        var instance = new WorldMaps(objects).createInstance(MAP);
        var npc = instance.spawnNpc(template);
        npc.setHealth(12);
        persistence.save(instance);
        AttributeMap snapshot = store.load("instance/" + instance.instanceId());
        assertEquals(List.of(npc.attributes()), snapshot.requireList("npcs", AttributeMap.class));

        persistence.save(new NpcTemplate("ork-soldat", "Ork-Soldat", 40));
        var restarted = new ObjectManagement(new Persistence(new JsonAttributeStore(directory)));
        var restored = restarted.id("instance:" + instance.instanceId(), Instance.class).get();
        assertEquals(1, restored.npcs().size());
        Npc restoredOrc = restored.npcs().getFirst();
        assertNotSame(npc, restoredOrc);
        assertEquals(npc.attributes(), restoredOrc.attributes());
        assertEquals(12, restoredOrc.health());
        assertEquals(30, restoredOrc.maxHealth());

        var updatedTemplate = restarted.id(TEMPLATE, NpcTemplate.class).get();
        Npc freshOrc = restored.spawnNpc(updatedTemplate);
        assertEquals(40, freshOrc.health());
        assertNotEquals(restoredOrc.npcId(), freshOrc.npcId());
    }

    /**
     * Reject invalid health and corrupted instance snapshots while retaining older empty instances.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-214")
    void validatesNpcStateAndReadsInstancesWithoutNpcAttributes() throws IOException {
        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        var objects = new ObjectManagement(persistence);
        Instance instance = new WorldMaps(objects).createInstance(MAP);
        persistence.save(instance);
        String address = "instance/" + instance.instanceId();
        assertTrue(persistence.<Instance>load(address).npcs().isEmpty());

        assertThrows(IllegalArgumentException.class, () -> new NpcTemplate("ork-soldat", "Ork-Soldat", 0));
        Npc orc = instance.spawnNpc(objects.id(TEMPLATE, NpcTemplate.class).get());
        assertThrows(IllegalArgumentException.class, () -> orc.setHealth(31));
        assertEquals(30, orc.health());

        var attributes = new LinkedHashMap<>(instance.attributes().values());
        attributes.put("npcs", List.of(orc.attributes(), orc.attributes()));
        store.save(address, new AttributeMap(attributes));
        var failure = assertThrows(IOException.class, () -> persistence.load(address));
        assertTrue(failure.getMessage().contains("Duplicate NPC ID"));
    }
}
