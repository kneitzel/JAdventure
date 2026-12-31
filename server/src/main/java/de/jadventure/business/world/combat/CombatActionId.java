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
    /** A mage's magical attack that heals from its own actual inflicted health loss. */
    LIFE_DRAIN("combat-action:life-drain"),
    /** A mage's fixed-center channel against currently reachable, vulnerable opponents. */
    FROST_FIELD("combat-action:frost-field"),
    /** A priest's six-pulse restoration. */
    RENEWAL("combat-action:renewal"),
    /** A priest's persistent restoration aura with an independently registered due schedule. */
    RESTORING_AURA("combat-action:restoring-aura"),
    /** A priest's fixed-center channel that heals living recipients at each pulse. */
    HEALING_FIELD("combat-action:healing-field"),
    /** A priest's personal restoration attached to the exact equipped staff. */
    STAFF_RESTORATION("combat-action:staff-restoration"),
    /** A rogue's quick attack with a confirmed main-hand piece. */
    QUICK_STRIKE("combat-action:quick-strike"),
    /** A paladin's close-range healing technique. */
    LAY_HANDS("combat-action:lay-hands"),
    /** A defender's exact shield and stance action. */
    SHIELD_STANCE("combat-action:shield-stance"),
    /** Protect a current nearby group member for one bounded window. */
    INTERCEPT("combat-action:intercept"),
    /** A berserker's close-range sanctioned risk. */
    BERSERKER_SURGE("combat-action:berserker-surge"),
    /** Strike with both distinct originally approved blades. */
    DOUBLE_STRIKE("combat-action:double-strike"),
    /** Apply a ranged registered fire technique from the trained school. */
    FIRE_SCHOOL("combat-action:fire-school"),
    /** Channel frost around one original checked point. */
    FROST_SCHOOL("combat-action:frost-school"),
    /** Apply the distinct trained arcane attack. */
    ARCANE_SCHOOL("combat-action:arcane-school"),
    /** Send one temporary owner-bound elemental spirit against the original target. */
    ELEMENTAL_SPIRIT("combat-action:elemental-spirit"),
    /** Heal current group members inside the fixed circle. */
    GROUP_CIRCLE("combat-action:group-circle"),
    /** Protect one living recipient with a finite ward. */
    GUARDING_WARD("combat-action:guarding-ward"),
    /** Offer one exact active group ally a return from death. */
    COMBAT_RECALL("combat-action:combat-recall"),
    /** Conceal the rogue from observers who lack a current recognition. */
    STEALTH("combat-action:stealth"),
    /** Consume the rogue's currently confirmed combo against this exact target. */
    COMBO_FINISH("combat-action:combo-finish"),
    /** Mark a visible opponent while the ranged direction remains active. */
    RANGER_MARK("combat-action:ranger-mark"),
    /** Share a protective aura with current nearby allies. */
    PALADIN_GUARD("combat-action:paladin-guard"),
    /** Share beneficial light from the carrier across a live line of effect. */
    PALADIN_LIGHT("combat-action:paladin-light"),
    /** Pay an additional nonlethal share of the caster's maximum life. */
    SACRIFICE("combat-action:sacrifice");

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
