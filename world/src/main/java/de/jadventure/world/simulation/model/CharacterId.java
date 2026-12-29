package de.jadventure.world.simulation.model;

import java.util.Objects;
import java.util.UUID;

/**
 * Durable hero identity or a single NPC incarnation.
 * @param value actor identifier, never a network alias
 */
public record CharacterId(UUID value) {
    /**
     * Rejects missing actor identities.
     * @throws NullPointerException without an identifier
     */
    public CharacterId { Objects.requireNonNull(value); }
}
