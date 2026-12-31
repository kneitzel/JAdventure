package de.jadventure.business.world.career;

import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.combat.CombatVitals.Resource;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * Permanent classes, their original starter allocation and registered technique.
 *
 * <p>Each entry supplies the initial attribute allocation and the identifier of its registered combat
 * technique. Use a profession when starting a {@link Career}. The career holds the individual player's
 * experience, training and current specialization.</p>
 */
@Getter
@Accessors(fluent = true)
public enum Profession {
    /** Armored combat training and stamina. */
    WARRIOR(Resource.STAMINA, CombatActionId.WARRIOR_STRIKE, List.of(16, 9, 16, 5, 5, 9),
            List.of(0, 0, 2), List.of("defender", "berserker", "arms")),
    /** Arcane combat training and mana. */
    MAGE(Resource.MANA, CombatActionId.FIREBALL, List.of(5, 7, 9, 16, 12, 11),
            List.of(3, 3, 4), List.of("fire", "frost", "arcane")),
    /** Restorative combat training and mana. */
    PRIEST(Resource.MANA, CombatActionId.RENEWAL, List.of(6, 7, 10, 14, 16, 7),
            List.of(4, 4, 3), List.of("renewal", "protection", "devotion")),
    /** Precise weapon training and energy. */
    ROGUE(Resource.ENERGY, CombatActionId.QUICK_STRIKE, List.of(11, 18, 11, 7, 5, 8),
            List.of(1, 1, 0), List.of("assassin", "duelist", "ranger")),
    /** Protective combat training and mana. */
    PALADIN(Resource.MANA, CombatActionId.LAY_HANDS, List.of(14, 6, 14, 10, 10, 6),
            List.of(0, 2, 4), List.of("guardian", "light", "vindicator"));

    /** Verified resource name attached to the combat snapshot. */
    private final Resource resource;
    /** Stable server rule granted by this permanent class. */
    private final CombatActionId technique;
    /** Sixty base points in the stable Attribute declaration order. */
    private final List<Integer> initial;
    /** Three predetermined attribute gains at each promotion. */
    private final List<Integer> growth;
    /** Three independent directions offered by the trainer. */
    private final List<String> paths;

    /**
     * Register the immutable class data independently of game objects and accounts.
     * @param resource class resource
     * @param technique class action
     * @param initial initial attribute allocation
     * @param growth fixed gain indexes
     * @param paths available training directions
     */
    Profession(Resource resource, CombatActionId technique, List<Integer> initial, List<Integer> growth, List<String> paths) {
        this.resource = resource;
        this.technique = technique;
        this.initial = initial;
        this.growth = growth;
        this.paths = paths;
    }
}
