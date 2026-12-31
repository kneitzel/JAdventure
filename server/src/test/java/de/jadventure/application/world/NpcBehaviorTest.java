package de.jadventure.application.world;

import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.npc.behavior.NpcBehavior;
import de.jadventure.business.world.npc.behavior.NpcBehaviorId;
import de.jadventure.business.world.npc.behavior.NpcBehaviorRegistry;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise typed behavior bindings through restored NPCs and map guard placements.
 *
 * <p>Use independent guards to verify that behavior implementations can be shared while mutable guard state remains
 * local. Invalid parameters, unknown references and malformed snapshots fail before activation.</p>
 */
class NpcBehaviorTest {
    /** Exercise map with a fixed guard at its north gate. */
    private static final String MAP_ID = "map:uebungsplatz";
    /** Snapshot address of the guard template. */
    private static final String TEMPLATE = "npc/ork-soldat";
    /** Address of the behavior configured on the guard template. */
    private static final String BEHAVIOR = "npc-behavior:gate-watch";
    /** Stable gate ID on the exercise map. */
    private static final String GATE = "nordtor";
    /** Registry normally used by server code to dispatch observations. */
    private static final NpcBehaviorRegistry BUILT_INS = NpcBehaviorRegistry.builtIns();
    /** Isolated store for each test. */
    @TempDir
    Path directory;

    /**
     * Observe the gate for one of two guards sharing a registered implementation.
     * @throws IOException if a map or template cannot be loaded
     */
    @Test
    @Tag("JADV-217")
    void sharesImplementationAndKeepsGuardStateSeparate() throws IOException {
        var persistence = new Persistence(new JsonAttributeStore(directory));
        var maps = new WorldMaps(new ObjectManagement(persistence));
        Instance first = maps.createInstance(MAP_ID);
        Instance second = maps.createInstance(MAP_ID);
        Npc firstGuard = first.npcs().getFirst();
        Npc secondGuard = second.npcs().getFirst();
        var firstRef = firstGuard.behavior().orElseThrow().reference();
        var secondRef = secondGuard.behavior().orElseThrow().reference();
        assertEquals(new NpcBehaviorId(BEHAVIOR), firstRef.id());
        assertEquals(firstRef, secondRef);
        assertSame(BUILT_INS.require(firstRef.id()), BUILT_INS.require(secondRef.id()));

        first.setGateOpen(GATE, true);
        firstGuard.observeGate(BUILT_INS, first.isGateOpen(GATE));
        assertEquals(1, openChecks(firstGuard));
        assertEquals(0, openChecks(secondGuard));
        firstGuard.observeGate(BUILT_INS, first.isGateOpen(GATE));
        firstGuard.observeGate(BUILT_INS, first.isGateOpen(GATE));
        assertEquals(2, openChecks(firstGuard));
        first.setGateOpen(GATE, false);
        firstGuard.observeGate(BUILT_INS, first.isGateOpen(GATE));
        assertEquals(0, openChecks(firstGuard));
        assertEquals(0, openChecks(secondGuard));
    }

    /**
     * Check that template edits apply only to new NPCs and older snapshots still load.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-217")
    void restoresSavedBehaviorAndAcceptsOlderSnapshots() throws IOException {
        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        NpcTemplate template = persistence.load(TEMPLATE);
        persistence.save(template);
        assertEquals(template.attributes(), persistence.<NpcTemplate>load(TEMPLATE).attributes());
        var instance = new WorldMaps(new ObjectManagement(persistence)).createInstance(MAP_ID);
        Npc guard = instance.npcs().getFirst();
        guard.observeGate(BUILT_INS, true);
        persistence.save(instance);
        store.save(TEMPLATE, change(template.attributes(), "behavior", reference(BEHAVIOR, 3)));

        String instanceId = "instance/" + instance.instanceId();
        var restarted = new Persistence(new JsonAttributeStore(directory));
        Npc restored = restarted.<Instance>load(instanceId).npcs().getFirst();
        assertEquals(guard.attributes(), restored.attributes());
        assertEquals(1, openChecks(restored));
        restored.observeGate(BUILT_INS, true);
        restored.observeGate(BUILT_INS, true);
        assertEquals(2, openChecks(restored));

        Npc newGuard = new WorldMaps(new ObjectManagement(restarted)).createInstance(MAP_ID).npcs().getFirst();
        newGuard.observeGate(BUILT_INS, true);
        newGuard.observeGate(BUILT_INS, true);
        newGuard.observeGate(BUILT_INS, true);
        assertEquals(3, openChecks(newGuard));

        store.save(TEMPLATE, change(template.attributes(), "behavior", null));
        var legacyTemplate = restarted.<NpcTemplate>load(TEMPLATE);
        assertTrue(legacyTemplate.behavior().isEmpty());
        var legacyGuard = new WorldMaps(new ObjectManagement(restarted)).createInstance(MAP_ID).npcs().getFirst();
        legacyGuard.observeGate(BUILT_INS, true);
        assertTrue(legacyGuard.behavior().isEmpty());
        assertFalse(legacyGuard.attributes().values().containsKey("behavior"));

        AttributeMap snapshot = store.load(instanceId);
        store.save(instanceId, change(snapshot, "npcs", List.of(change(guard.attributes(), "behavior", null))));
        assertTrue(restarted.<Instance>load(instanceId).npcs().getFirst().behavior().isEmpty());
    }

    /**
     * Reject unknown or wrong-type references and invalid parameters through the normal instance entry point.
     * @throws IOException if the template test fixture cannot be read or written
     */
    @Test
    @Tag("JADV-217")
    void rejectsInvalidReferencesAndDoesNotActivateAnInstance() throws IOException {
        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        AttributeMap template = persistence.<NpcTemplate>load(TEMPLATE).attributes();
        List<AttributeMap> invalid = List.of(reference("npc-behavior:missing", 2),
                reference("other-behavior:gate-watch", 2), reference(3, 2), reference(BEHAVIOR, 0),
                reference(BEHAVIOR, "2"), reference(BEHAVIOR, BigInteger.valueOf(Integer.MAX_VALUE).add(BigInteger.ONE)),
                reference("java.lang.Runtime", 2));
        var maps = new WorldMaps(new ObjectManagement(persistence));
        for (AttributeMap candidate : invalid) {
            store.save(TEMPLATE, change(template, "behavior", candidate));
            IOException failure = assertThrows(IOException.class, () -> maps.createInstance(MAP_ID));
            assertTrue(failure.getMessage().contains("Cannot resolve template npc:ork-soldat"));
        }
        store.save(TEMPLATE, template);
        assertEquals(0, openChecks(maps.createInstance(MAP_ID).npcs().getFirst()));
    }

    /**
     * Reject a corrupt NPC state when restoring an instance's embedded NPCs.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-217")
    void rejectsMalformedSavedNpcBehavior() throws IOException {
        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        var instance = new WorldMaps(new ObjectManagement(persistence)).createInstance(MAP_ID);
        persistence.save(instance);
        String instanceId = "instance/" + instance.instanceId();
        AttributeMap snapshot = store.load(instanceId);
        AttributeMap guard = instance.npcs().getFirst().attributes();
        AttributeMap behavior = guard.require("behavior", AttributeMap.class);
        for (Object invalid : List.of(-1, 3, "0")) {
            AttributeMap invalidState = change(behavior, "state", new AttributeMap(Map.of("openChecks", invalid)));
            store.save(instanceId, change(snapshot, "npcs", List.of(change(guard, "behavior", invalidState))));
            assertThrows(IOException.class, () -> persistence.load(instanceId));
        }
        store.save(instanceId, snapshot);
        assertEquals(0, openChecks(persistence.<Instance>load(instanceId).npcs().getFirst()));
    }

    /**
     * Bind a second compiled implementation to the same ID and reuse existing attributes unchanged.
     * @throws IOException if a map or template cannot be loaded
     */
    @Test
    @Tag("JADV-217")
    void exchangesRegisteredImplementationBehindTheSameSnapshotContract() throws IOException {
        var persistence = new Persistence(new JsonAttributeStore(directory));
        var instance = new WorldMaps(new ObjectManagement(persistence)).createInstance(MAP_ID);
        Npc guard = instance.npcs().getFirst();
        var reference = guard.behavior().orElseThrow().reference();
        var id = reference.id();
        NpcBehavior replacement = new ImmediateGateWatch(BUILT_INS.require(id));
        var replacementRegistry = new NpcBehaviorRegistry(Map.of(id, replacement));

        assertSame(replacement, replacementRegistry.require(id));
        guard.observeGate(BUILT_INS, true);
        assertEquals(1, openChecks(guard));
        guard.observeGate(BUILT_INS, false);
        guard.observeGate(replacementRegistry, true);
        assertEquals(2, openChecks(guard));
        assertEquals(reference, guard.behavior().orElseThrow().reference());
        persistence.save(instance);
        Instance restored = persistence.load("instance/" + instance.instanceId());
        assertEquals(guard.attributes(), restored.npcs().getFirst().attributes());
    }

    /**
     * Make a behavior reference in its storage format.
     * @param id stored behavior ID or malformed value
     * @param threshold stored threshold or malformed value
     * @return embedded reference attributes
     */
    private static AttributeMap reference(Object id, Object threshold) {
        return new AttributeMap(Map.of("id", id,
                "parameters", new AttributeMap(Map.of("checksBeforeAlert", threshold))));
    }

    /**
     * Copy attributes while replacing or omitting one named field.
     * @param original attributes to copy
     * @param key field to change
     * @param value replacement, or null to omit the field
     * @return detached attributes with the requested change
     */
    private static AttributeMap change(AttributeMap original, String key, Object value) {
        var changed = new LinkedHashMap<>(original.values());
        if (value == null) {
            changed.remove(key);
        } else {
            changed.put(key, value);
        }
        return new AttributeMap(changed);
    }

    /**
     * Read the observed open-gate count from an NPC.
     * @param npc guard to inspect
     * @return consecutive open observations
     */
    private static int openChecks(Npc npc) {
        return npc.behavior().orElseThrow().state().require("openChecks", BigInteger.class).intValueExact();
    }

    /**
     * Alternative implementation reaching the same threshold immediately.
     * @param contract original schema and initialization
     */
    private record ImmediateGateWatch(NpcBehavior contract) implements NpcBehavior {
        /** {@inheritDoc} */
        @Override
        public void validateParameters(AttributeMap parameters) {
            contract.validateParameters(parameters);
        }

        /** {@inheritDoc} */
        @Override
        public void validateState(AttributeMap parameters, AttributeMap state) {
            contract.validateState(parameters, state);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap initialState(AttributeMap parameters) {
            return contract.initialState(parameters);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap observeGate(AttributeMap parameters, AttributeMap state, boolean open) {
            return open ? new AttributeMap(Map.of("openChecks", parameters.require("checksBeforeAlert", BigInteger.class)))
                    : contract.observeGate(parameters, state, false);
        }
    }
}
