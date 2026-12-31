package de.jadventure.business.world.area;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.model.world.Attributes;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Independently addressable run of a map.
 *
 * <p>Each load uses its own UUID, inherited area state and personal gate openings. Separate instances
 * can share the same immutable {@link Map} and develop independently. A snapshot stores the map
 * address and mutable state specific to this run.</p>
 *
 * <p>Callers stage gate or boss changes on a detached instance and publish the confirmed result with
 * {@link #publishPrivate(Instance, String)}. The durable run and its admission and terminal rules
 * belong to {@link de.jadventure.business.world.dungeon.InstanceRun}.</p>
 */
public final class Instance extends Area {
    /** Identity preserved across unload and restore. */
    @ManualAttributes("instanceId")
    private final UUID instanceId;
    /** Openings granted only to the exact canonical owner, guarded by the instance monitor. */
    @ManualAttributes("personalGates")
    private final java.util.Map<String, Set<String>> personalGates = new LinkedHashMap<>();

    /**
     * Start an independent run on the chosen map.
     * @param map immutable map definition
     * @param instanceId identity assigned at creation
     */
    public Instance(Map map, UUID instanceId) {
        super(map);
        this.instanceId = Objects.requireNonNull(instanceId, "instanceId");
    }

    /**
     * Restore an existing run, retaining its original identity.
     * @param attributes saved run state
     */
    @RestoreConstructor
    Instance(Attributes attributes) {
        super(attributes);
        String saved = attributes.require("instanceId", String.class);
        instanceId = UUID.fromString(saved);
        if (!instanceId.toString().equals(saved)) {
            throw new IllegalArgumentException("Non-canonical instance ID: " + saved);
        }
        if (attributes.map().values().containsKey("personalGates")) {
            var gates = attributes.require("personalGates", AttributeMap.class);
            gates.values().keySet().forEach(character -> gates.requireList(character, String.class)
                    .forEach(gate -> rememberGate(gate, character)));
        }
    }

    /**
     * Access the stable identity of this run.
     * @return instance UUID
     */
    public UUID instanceId() {
        return instanceId;
    }

    /** {@inheritDoc} */
    @Override
    protected boolean isPersonalGateOpen(String gate, String character) {
        return personalGates.getOrDefault(character, Set.of()).contains(gate);
    }

    /**
     * Stage a validated shared or personal opening on a detached instance.
     * @param gate authored gate ID
     * @param character canonical owner, or null to open for the entire instance
     */
    public synchronized void stageDoor(String gate, String character) {
        if (character == null) {
            setGateOpen(gate, true);
        } else {
            rememberGate(gate, character);
        }
        stagePrivateChange();
    }

    /**
     * Preserve one verified private gate opening.
     * @param gate authored gate ID
     * @param character canonical owner
     * @throws IllegalArgumentException if the owner or gate is noncanonical
     */
    private void rememberGate(String gate, String character) {
        if (!character.matches("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?") || !map().gates().containsKey(gate)) {
            throw new IllegalArgumentException("Invalid personal gate binding");
        }
        personalGates.computeIfAbsent(character, ignored -> new LinkedHashSet<>()).add(gate);
    }

    /**
     * Stage a boss reset on this detached instance while leaving separate helpers in place.
     * @param placement exact authored position for the boss
     * @param template current registered boss template
     * @return new exact boss exemplar
     */
    public synchronized Npc stageReset(String placement, NpcTemplate template) {
        var replacement = resetPrivateOccupant(placement, template);
        stagePrivateChange();
        return replacement;
    }

    /**
     * Stage the exact set of attacker-owned body changes before the server commits the whole attempt.
     * @param additions new confirmed bodies in authored order
     * @param removed placement IDs of the original attempt's bodies being withdrawn
     */
    public synchronized void stageSummons(java.util.List<Npc> additions, Set<String> removed) {
        removed.forEach(this::removeEncounterOccupant);
        additions.forEach(this::addEncounterSummon);
    }

    /** Mark one checked detached encounter transaction as a single area version. */
    public synchronized void stageEncounter() {
        stagePrivateChange();
    }

    /**
     * Stage a full recreation with the ordinary original placement and captured level.
     * @param placement original authored boss placement
     * @param template reusable authorized definition
     * @return new exact identity with original placement and level
     */
    public synchronized Npc recreateEncounterBoss(String placement, NpcTemplate template) {
        return resetPrivateOccupant(placement, template, true);
    }

    /**
     * Publish the exact set of confirmed stage occupants and the current gate state.
     * @param committed already stored detached instance
     * @param changed only the modified stage and summon placement keys
     */
    public synchronized void publishEncounter(Instance committed, Set<String> changed) {
        publishEncounterChange(committed, changed);
        personalGates.clear();
        committed.personalGates.forEach((character, gates) -> personalGates.put(character, new LinkedHashSet<>(gates)));
    }

    /**
     * Publish already confirmed gate changes or one exact boss replacement.
     * @param committed detached confirmed instance
     * @param reset boss placement replaced in this booking, or null for a door change
     */
    public synchronized void publishPrivate(Instance committed, String reset) {
        publishPrivateChange(committed, reset);
        personalGates.clear();
        committed.personalGates.forEach((character, gates) -> personalGates.put(character, new LinkedHashSet<>(gates)));
    }

    /** {@inheritDoc} */
    @Override
    protected synchronized void writeAttributes(java.util.Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("instanceId", instanceId.toString());
        if (!personalGates.isEmpty()) {
            var state = new LinkedHashMap<String, Object>();
            personalGates.forEach((character, gates) -> state.put(character, gates.stream().sorted().toList()));
            attributes.put("personalGates", new AttributeMap(state));
        }
    }
}
