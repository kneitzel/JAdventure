package de.jadventure.business.world.npc.behavior;

import de.jadventure.model.world.AttributeMap;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable snapshot of the behavior attached to one NPC.
 *
 * <p>{@link #start(NpcBehaviorReference)} captures the initial state for a new actor.
 * {@link #read(AttributeMap)} restores the reference and the existing state together, with
 * validation by the registered behavior. Each actor keeps its own progress when several actors
 * use the same implementation.</p>
 *
 * @param reference behavior ID and configuration captured when the NPC was created
 * @param state current state owned by the NPC
 */
public record NpcBehaviorProgress(NpcBehaviorReference reference, AttributeMap state) {
    /**
     * Validate the state as data against the registered behavior contract.
     * @throws IllegalArgumentException if the state does not match the behavior or its parameters
     */
    public NpcBehaviorProgress {
        Objects.requireNonNull(reference, "NPC behavior reference");
        Objects.requireNonNull(state, "NPC behavior state");
        NpcBehaviorRegistry.builtIns().require(reference.id()).validateState(reference.parameters(), state);
    }

    /**
     * Initialize a new NPC's behavior state from its template reference.
     * @param reference configuration of the registered behavior
     * @return new NPC's initial behavior progress
     */
    public static NpcBehaviorProgress start(NpcBehaviorReference reference) {
        NpcBehavior implementation = NpcBehaviorRegistry.builtIns().require(reference.id());
        return new NpcBehaviorProgress(reference, implementation.initialState(reference.parameters()));
    }

    /**
     * Restore saved behavior state without invoking an observation or initialization.
     * @param attributes saved reference and state
     * @return restored behavior progress
     * @throws IllegalArgumentException if the reference or state is invalid
     */
    public static NpcBehaviorProgress read(AttributeMap attributes) {
        if (!attributes.values().keySet().equals(Set.of("reference", "state"))) {
            throw new IllegalArgumentException("Expected NPC behavior reference and state");
        }
        return new NpcBehaviorProgress(NpcBehaviorReference.read(attributes.require("reference", AttributeMap.class)),
                attributes.require("state", AttributeMap.class));
    }

    /**
     * Encode the NPC's reference and current state as embedded snapshot attributes.
     * @return saved behavior data
     */
    public AttributeMap attributes() {
        return new AttributeMap(Map.of("reference", reference.attributes(), "state", state));
    }
}
