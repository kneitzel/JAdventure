package de.jadventure.business.world.npc.behavior;

import de.jadventure.model.world.AttributeMap;

/**
 * Shared implementation whose parameters and state belong to the NPC using it.
 *
 * <p>Implementations validate parameters and state restored from attributes. A new actor obtains
 * initial state from its selected behavior. Subsequent observations return replacement state
 * for that actor. The registry may reuse the implementation across NPCs, so position, settings
 * and progress are supplied through the caller's inputs.</p>
 */
public interface NpcBehavior {
    /**
     * Verify the shape and values of saved parameters.
     * @param parameters saved behavior settings
     * @throws IllegalArgumentException if the settings are invalid
     */
    void validateParameters(AttributeMap parameters);

    /**
     * Verify a saved state against the behavior and its settings.
     * @param parameters validated behavior settings
     * @param state instance state from the snapshot
     * @throws IllegalArgumentException if the state is invalid for the settings
     */
    void validateState(AttributeMap parameters, AttributeMap state);

    /**
     * Supply the initial state for an NPC at creation.
     * @param parameters validated behavior settings
     * @return initial state for one NPC
     */
    AttributeMap initialState(AttributeMap parameters);

    /**
     * Calculate an NPC's next state after the server observes a gate.
     * @param parameters validated behavior settings
     * @param state validated state before the observation
     * @param open whether the observed gate is open
     * @return state after the observation
     */
    AttributeMap observeGate(AttributeMap parameters, AttributeMap state, boolean open);
}
