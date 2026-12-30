package de.jadventure.business.world.combat;

import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.Arrays;

/**
 * Stable server registration keys for the available exercise combat actions.
 *
 * <p>Use {@link #parse(String)} to resolve an incoming action key. The identifier selects a server rule
 * through {@link CombatActions}. Weapon, class and hand requirements are checked against the confirmed
 * state when resolving its concrete profile.</p>
 */
@Getter
@Accessors(fluent = true)
public enum CombatActionId {
    /** A normal attack with the confirmed main hand or an empty hand. */
    ATTACK("combat-action:attack"),
    /** Raise the shield confirmed in the off hand. */
    BLOCK("combat-action:block"),
    /** Heal a living ally or the caster. */
    HEAL("combat-action:heal"),
    /** Heal a living ally or the caster in several separately paid pulses. */
    CHANNEL_HEAL("combat-action:channel-heal"),
    /** Compel a lawful registered NPC to choose the provoking player briefly. */
    PROVOKE("combat-action:provoke"),
    /** A warrior's close-range attack with an additional secured health cost. */
    RECKLESS_STRIKE("combat-action:reckless-strike"),
    /** A warrior's controlled close-range weapon attack. */
    WARRIOR_STRIKE("combat-action:warrior-strike"),
    /** A mage's delayed hostile fire spell. */
    FIREBALL("combat-action:fireball"),
    /** A priest's six-pulse restoration. */
    RENEWAL("combat-action:renewal"),
    /** A priest's persistent restoration aura with an independently registered due schedule. */
    RESTORING_AURA("combat-action:restoring-aura"),
    /** A rogue's quick attack with a confirmed main-hand piece. */
    QUICK_STRIKE("combat-action:quick-strike"),
    /** A paladin's close-range healing technique. */
    LAY_HANDS("combat-action:lay-hands");

    /** Stable textual key for server-side references. */
    private final String value;

    /**
     * Register a typed key with its stable textual representation.
     * @param value canonical key
     */
    CombatActionId(String value) {
        this.value = value;
    }

    /**
     * Resolve a textual reference to one of the server's declared actions.
     * @param value supplied reference
     * @return registered key
     * @throws IllegalArgumentException if the key has no server implementation
     */
    public static CombatActionId parse(String value) {
        return Arrays.stream(values()).filter(id -> id.value.equals(value)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown combat action: " + value));
    }
}
