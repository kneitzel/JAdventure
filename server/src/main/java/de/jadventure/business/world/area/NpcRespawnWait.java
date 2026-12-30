package de.jadventure.business.world.area;

import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Saved fixed respawn deadline and reserved successor identity belonging to one area placement.
 *
 * <p>The area records a wait when an occupant with a fixed-clock policy dies. The absolute deadline
 * and UUID reserved for the replacement survive saving. This lets a later refill act on the same
 * placement and successor after restoration.</p>
 */
@Getter
@Accessors(fluent = true)
public final class NpcRespawnWait extends GameObject {
    /** Absolute earliest return time using the server wall clock. */
    @StoredAttribute("dueAt")
    private final Instant dueAt;
    /** The replacement uses the same identity when this waiting snapshot is restored again. */
    @StoredAttribute(value = "successor", canonicalUuid = true)
    private final UUID successor;

    /**
     * Reserve a new identity while storing the fixed deadline.
     * @param placement ID of the dead NPC's placement
     * @param dueAt absolute deadline
     */
    public NpcRespawnWait(String placement, Instant dueAt) {
        this(placement, "", dueAt, UUID.randomUUID());
    }

    /**
     * Restore the reserved successor without allocating a new identity.
     * @param name map placement
     * @param stackSize inherited optional stack representation
     * @param dueAt fixed earliest return time
     * @param successor previously reserved NPC identity
     */
    @RestoreConstructor
    NpcRespawnWait(String name, String stackSize, Instant dueAt, UUID successor) {
        super(name, stackSize);
        this.dueAt = Objects.requireNonNull(dueAt, "respawn deadline");
        this.successor = Objects.requireNonNull(successor, "successor");
    }

}
