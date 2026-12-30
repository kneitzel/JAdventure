package de.jadventure.business.world.combat;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable snapshot of a player's health and combat energy, including the dead state.
 *
 * <p>A profile defines the resource type and maxima alongside the current amounts. Use
 * {@link #withValues(int, int)} to capture changed amounts or {@link #scaleTo(CombatVitals)} to
 * transfer them to a changed profile. Health zero represents death. Refill logic can request
 * {@link #fullForProfile()} for the current capacities.</p>
 */
@Getter
@Accessors(fluent = true)
public final class CombatVitals extends GameObject {
    /** Full health in the exercise combat rules. */
    public static final int MAX_HEALTH = 30;
    /** Full energy in the exercise combat rules. */
    public static final int MAX_ENERGY = 12;
    /** Current health from zero to the maximum inclusive. */
    @StoredAttribute("health")
    private final int health;
    /** Current energy from zero to the maximum inclusive. */
    @StoredAttribute("energy")
    private final int energy;
    /** Maximum health supplied by the confirmed character profile. */
    @ManualAttributes("healthLimit")
    private final int healthLimit;
    /** Maximum of the current technique pool. */
    @ManualAttributes("resourceLimit")
    private final int resourceLimit;
    /** Character's currently confirmed technique pool. */
    @ManualAttributes("resource")
    private final Resource resource;

    /**
     * Set the two resources to their confirmed values.
     * @param health current health, zero when dead
     * @param energy current energy
     * @throws IllegalArgumentException if either value is outside its resource range
     */
    public CombatVitals(int health, int energy) {
        this(health, energy, MAX_HEALTH, MAX_ENERGY, Resource.ENERGY);
    }

    /**
     * Restore or change a confirmed resource amount without changing its class limits.
     * @param health current health
     * @param energy current technique resource
     * @param healthLimit confirmed maximum health
     * @param resourceLimit confirmed maximum technique resource
     * @param resource type of technique resource
     */
    private CombatVitals(int health, int energy, int healthLimit, int resourceLimit, Resource resource) {
        super("Combat vitals");
        this.healthLimit = healthLimit;
        this.resourceLimit = resourceLimit;
        this.resource = Objects.requireNonNull(resource, "combat resource type");
        this.health = requireRange(health, healthLimit);
        this.energy = requireRange(energy, resourceLimit);
    }

    /**
     * Restore the confirmed resource values from a player snapshot.
     * @param attributes saved values
     * @throws IllegalArgumentException if a resource is outside its range
     */
    @RestoreConstructor
    CombatVitals(Attributes attributes) {
        super(attributes);
        healthLimit = attributes.valueOr("healthLimit", BigInteger.class, BigInteger.valueOf(MAX_HEALTH)).intValueExact();
        resourceLimit = attributes.valueOr("resourceLimit", BigInteger.class, BigInteger.valueOf(MAX_ENERGY)).intValueExact();
        resource = Resource.valueOf(attributes.valueOr("resource", String.class, Resource.ENERGY.name()));
        health = requireRange(attributes.require("health", BigInteger.class).intValueExact(), healthLimit);
        energy = requireRange(attributes.require("energy", BigInteger.class).intValueExact(), resourceLimit);
    }

    /** @return default resources for an existing player without combat attributes */
    public static CombatVitals full() {
        return new CombatVitals(MAX_HEALTH, MAX_ENERGY);
    }

    /**
     * Create full resources for a designated effective profile.
     * @param resource technique pool selected by the profession
     * @param health maximum health
     * @param amount maximum technique resource
     * @return full confirmed resources
     */
    public static CombatVitals full(Resource resource, int health, int amount) {
        return new CombatVitals(health, amount, health, amount, resource);
    }

    /**
     * Publish new current values with the same maxima and resource type.
     * @param health resulting health
     * @param amount resulting technique resource
     * @return confirmed resource update
     */
    public CombatVitals withValues(int health, int amount) {
        return new CombatVitals(health, amount, healthLimit, resourceLimit, resource);
    }

    /** @return full resources for this character's existing profile */
    public CombatVitals fullForProfile() {
        return full(resource, healthLimit, resourceLimit);
    }

    /**
     * Adapt to an approved profile outside combat while preserving the previous fractions.
     * @param profile full resources under the new attribute profile
     * @return new resources preserving the existing relative amounts
     */
    public CombatVitals scaleTo(CombatVitals profile) {
        int nextHealth = alive() ? Math.max(1, (int) ((long) health * profile.healthLimit / healthLimit)) : 0;
        int nextResource = (int) ((long) energy * profile.resourceLimit / resourceLimit);
        return profile.withValues(nextHealth, nextResource);
    }

    /** @return whether the legacy player's default resource attributes can be omitted from a snapshot */
    public boolean defaultFull() {
        return legacyProfile() && health == MAX_HEALTH && energy == MAX_ENERGY;
    }

    /** @return whether this is the original unclassified combat profile */
    private boolean legacyProfile() {
        return healthLimit == MAX_HEALTH && resourceLimit == MAX_ENERGY && resource == Resource.ENERGY;
    }

    /** @return whether the player may act and can receive ordinary healing */
    public boolean alive() {
        return health > 0;
    }

    /**
     * Validate one raw resource value before publication.
     * @param value supplied quantity
     * @param maximum resource maximum
     * @return the supplied quantity
     * @throws IllegalArgumentException if the value is outside the resource range
     */
    private static int requireRange(int value, int maximum) {
        if (maximum < 1 || value < 0 || value > maximum) {
            throw new IllegalArgumentException("Combat resource must be between zero and " + maximum);
        }
        return value;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        if (!legacyProfile()) {
            attributes.put("healthLimit", healthLimit);
            attributes.put("resourceLimit", resourceLimit);
            attributes.put("resource", resource.name());
        }
    }

    /** Stable technique resource identities. */
    public enum Resource {
        /** Ordinary endurance. */
        STAMINA,
        /** Spellcasting mana. */
        MANA,
        /** Rapid-action energy. */
        ENERGY
    }
}
