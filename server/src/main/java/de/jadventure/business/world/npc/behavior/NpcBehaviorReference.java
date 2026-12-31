package de.jadventure.business.world.npc.behavior;

import de.jadventure.model.world.AttributeMap;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Stable reference and checked parameters for an NPC behavior.
 *
 * <p>The reference can be saved on a template or copied into a placed actor. Construction checks
 * parameters against the behavior registered under the supplied ID. Use {@link NpcBehaviorProgress}
 * when the mutable progress alongside this reference also needs to survive restoration.</p>
 *
 * @param id typed key of the registered implementation
 * @param parameters immutable settings used by the implementation
 */
public record NpcBehaviorReference(NpcBehaviorId id, AttributeMap parameters) {
    /**
     * Validate the reference against the server's registrations.
     * @throws IllegalArgumentException if the ID is unknown or the parameters are invalid
     */
    public NpcBehaviorReference {
        Objects.requireNonNull(id, "NPC behavior ID");
        Objects.requireNonNull(parameters, "NPC behavior parameters");
        NpcBehaviorRegistry.builtIns().require(id).validateParameters(parameters);
    }

    /**
     * Read a behavior reference from template or NPC attributes.
     * @param attributes saved ID and parameters
     * @return checked reference
     * @throws IllegalArgumentException if the reference fields or parameters are invalid
     */
    public static NpcBehaviorReference read(AttributeMap attributes) {
        if (!attributes.values().keySet().equals(Set.of("id", "parameters"))) {
            throw new IllegalArgumentException("Expected NPC behavior ID and parameters");
        }
        return new NpcBehaviorReference(new NpcBehaviorId(attributes.require("id", String.class)),
                attributes.require("parameters", AttributeMap.class));
    }

    /**
     * Encode the typed address and its parameters as data.
     * @return embedded reference attributes
     */
    public AttributeMap attributes() {
        return new AttributeMap(Map.of("id", id.value(), "parameters", parameters));
    }
}
