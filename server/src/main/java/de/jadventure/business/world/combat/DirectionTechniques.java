package de.jadventure.business.world.combat;

import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Grants registered action keys from the character's confirmed active training direction.
 *
 * <p>The direction selects only the declared typed keys. {@link CombatActions} owns their
 * equipment and expense rules. Trial participants can use the separate trainer apparatus
 * without getting access to a direction's live grant.</p>
 */
public final class DirectionTechniques {
    /** Immutable catalogue of the three selectable directions per class. */
    private static final Map<String, Grant> GRANTS = Map.ofEntries(
            Map.entry("defender", new Grant(Profession.WARRIOR, List.of(CombatActionId.SHIELD_STANCE, CombatActionId.INTERCEPT))),
            Map.entry("berserker", new Grant(Profession.WARRIOR, List.of(CombatActionId.BERSERKER_SURGE))),
            Map.entry("arms", new Grant(Profession.WARRIOR, List.of(CombatActionId.DOUBLE_STRIKE))),
            Map.entry("fire", new Grant(Profession.MAGE, List.of(CombatActionId.FIRE_SCHOOL))),
            Map.entry("frost", new Grant(Profession.MAGE, List.of(CombatActionId.FROST_SCHOOL))),
            Map.entry("arcane", new Grant(Profession.MAGE, List.of(CombatActionId.ARCANE_SCHOOL, CombatActionId.ELEMENTAL_SPIRIT))),
            Map.entry("renewal", new Grant(Profession.PRIEST, List.of(CombatActionId.GROUP_CIRCLE))),
            Map.entry("protection", new Grant(Profession.PRIEST, List.of(CombatActionId.GUARDING_WARD))),
            Map.entry("devotion", new Grant(Profession.PRIEST, List.of(CombatActionId.COMBAT_RECALL))),
            Map.entry("assassin", new Grant(Profession.ROGUE, List.of(CombatActionId.STEALTH))),
            Map.entry("duelist", new Grant(Profession.ROGUE, List.of(CombatActionId.COMBO_FINISH))),
            Map.entry("ranger", new Grant(Profession.ROGUE, List.of(CombatActionId.RANGER_MARK))),
            Map.entry("guardian", new Grant(Profession.PALADIN, List.of(CombatActionId.PALADIN_GUARD))),
            Map.entry("light", new Grant(Profession.PALADIN, List.of(CombatActionId.PALADIN_LIGHT))),
            Map.entry("vindicator", new Grant(Profession.PALADIN, List.of(CombatActionId.SACRIFICE))));

    /** Pure grant registry. */
    private DirectionTechniques() { }

    /**
     * Decide whether an action is controlled by one of the registered directions.
     * @param action typed action resolved from the public key
     * @return whether the character must have an active direction to use it
     */
    public static boolean restricted(CombatActionId action) {
        return GRANTS.values().stream().anyMatch(grant -> grant.actions().contains(action));
    }

    /**
     * Read the currently granted bound actions in stable display order.
     * @param career character's confirmed career, including learned and active directions
     * @return current correctly owned direction actions
     */
    public static List<CombatActionId> active(Career career) {
        var grant = GRANTS.get(career.active());
        return career.level() >= Career.TRAINING_LEVEL && career.learned().contains(career.active())
                && grant != null && grant.profession() == career.profession() ? grant.actions() : List.of();
    }

    /**
     * Compose the stable list of normal attacks, the permanent primary rule and current directional techniques.
     * @param career optional confirmed career
     * @return ordered action candidates, before equipment resolution
     */
    public static List<CombatActionId> available(Optional<Career> career) {
        var actions = new ArrayList<CombatActionId>();
        actions.add(CombatActionId.ATTACK);
        career.ifPresent(value -> {
            actions.add(value.profession().technique());
            actions.addAll(active(value));
        });
        return List.copyOf(actions);
    }

    /**
     * Determine the available rank of a trained technique from the current character progression.
     * @param career confirmed character that currently holds the grant
     * @param action exact registered action
     * @return stable rank in tenths, the base rank for a permanent technique
     */
    public static int rank(Career career, CombatActionId action) {
        return restricted(action) ? 10 * (1 + (career.level() - Career.TRAINING_LEVEL) / 5)
                : career.active().isEmpty() ? 10 : 20;
    }

    /**
     * Enumerate mage schools independently of the currently chosen direction.
     * @param action exact spell or other registered action
     * @return shared lock group for a spell, empty for an unrelated action
     */
    public static Optional<School> school(CombatActionId action) {
        return switch (action) {
            case FIREBALL, FIRE_SCHOOL -> Optional.of(School.FIRE);
            case FROST_FIELD, FROST_SCHOOL -> Optional.of(School.FROST);
            case LIFE_DRAIN, ARCANE_SCHOOL, ELEMENTAL_SPIRIT -> Optional.of(School.ARCANE);
            default -> Optional.empty();
        };
    }

    /** Independent school lock channels for the same mage. */
    public enum School {
        /** Fire spell and fire direction. */ FIRE,
        /** Frost spell and frost direction. */ FROST,
        /** Arcane spells and the bound spirit. */ ARCANE
    }

    /**
     * Typed action set for one selectable direction.
     * @param profession permanent owning class
     * @param actions registered server rules in display order
     */
    private record Grant(Profession profession, List<CombatActionId> actions) { }
}
