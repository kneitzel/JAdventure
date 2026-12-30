package de.jadventure.business.world.npc.behavior;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Stable address of a registered NPC behavior.
 *
 * <p>The canonical key identifies a registered implementation across snapshots. Use it with
 * {@link NpcBehaviorRegistry#require(NpcBehaviorId)} when validating or evaluating a
 * {@link NpcBehaviorReference}.</p>
 *
 * @param value canonical key including the NPC behavior prefix
 */
public record NpcBehaviorId(String value) {
    /** Namespace and key syntax of an NPC behavior reference. */
    private static final Pattern ID = Pattern.compile("npc-behavior:[a-z0-9][a-z0-9_-]*");

    /**
     * Validate the behavior address and its namespace.
     * @throws IllegalArgumentException if it is not an NPC behavior address
     */
    public NpcBehaviorId {
        if (!ID.matcher(Objects.requireNonNull(value, "NPC behavior ID")).matches()) {
            throw new IllegalArgumentException("Invalid NPC behavior ID: " + value);
        }
    }
}
