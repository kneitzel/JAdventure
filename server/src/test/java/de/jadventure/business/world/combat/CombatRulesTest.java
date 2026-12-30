package de.jadventure.business.world.combat;

import de.jadventure.business.world.combat.DamageResolution.Defense;
import de.jadventure.business.world.combat.DamageResolution.Hit;
import de.jadventure.business.world.combat.EffectiveAttributes.Rule;
import de.jadventure.business.world.combat.EffectiveAttributes.Source;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

import static de.jadventure.business.world.combat.EffectiveAttributes.Operation.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Controlled examples of the ordered arithmetic independently of clocks and serialization.
 *
 * <p>These fixtures use fixed input values to check the arithmetic used for combat and
 * attribute ratings. Resolving effects independently of a live world lets the assertions
 * identify ordering and rounding problems directly.</p>
 */
@Tag("JADV-245")
class CombatRulesTest {
    /** Development, addition, sum of rates, factors, priority and bounds together. */
    @Test
    @Tag("JADV-245/A")
    void derivesCompleteAttributesInPhaseOrder() {
        var derivation = rule(30, new Source("consumable", ADD, 3), new Source("armor", ADD, BigDecimal.valueOf(2), "base", 0, true),
                new Source("progress", DEVELOPMENT, 6), new Source("first-rate", BASIS_POINTS, 1_000),
                new Source("second-rate", BASIS_POINTS, -500), new Source("effect", MULTIPLY, new BigDecimal("1.2"), null, 0, false),
                new Source("floor", LOWER, 10), new Source("ceiling", UPPER, 62));
        var replaced = rule(30, new Source("fallback", SET, BigDecimal.valueOf(40), null, 1, false),
                new Source("stronger", SET, new BigDecimal("49.99"), null, 2, false),
                new Source("same-rank-later", SET, BigDecimal.valueOf(70), null, 2, false),
                new Source("ceiling", UPPER, new BigDecimal("49.70"), null, 0, false));
        var result = EffectiveAttributes.evaluate(Map.of("base", rule(6), "rated", derivation, "replaced", replaced));
        assertEquals(Map.of("base", 6, "rated", 62, "replaced", 49), result);
        assertEquals(64, EffectiveAttributes.scalar(rule(51, new Source("rate", BASIS_POINTS, 2_500))));
    }

    /** Missing and cyclic dependencies, impossible bounds, and an out-of-range result never return a publication. */
    @Test
    @Tag("JADV-245/A")
    void rejectsInvalidFormulasCompletely() {
        var left = rule(10, new Source("dependent", ADD, BigDecimal.ONE, "right", 0, false));
        var right = rule(10, new Source("dependent", ADD, BigDecimal.ONE, "left", 0, false));
        assertThrows(IllegalArgumentException.class, () -> EffectiveAttributes.evaluate(Map.of("left", left, "right", right)));
        assertThrows(IllegalArgumentException.class, () -> EffectiveAttributes.evaluate(Map.of("left", left)));
        assertThrows(IllegalArgumentException.class, () -> EffectiveAttributes.scalar(
                rule(4, new Source("low", LOWER, 6), new Source("high", UPPER, 5))));
        assertThrows(ArithmeticException.class, () -> EffectiveAttributes.scalar(rule(Integer.MAX_VALUE, new Source("increase", ADD, 1))));
    }

    /** Fixed off-hand, critical, defenses, shield, redirection and feedback in one known calculation. */
    @Test
    @Tag("JADV-245/C")
    void resolvesConditionalAndOrderedDamage() {
        var critical = new Hit(200, 12_000, true, 499, 500, 15_000, 2_000);
        var defenses = new Defense(false, 2_000, 1_000, 2_500, 1_000, true, 2_500, 8, 3_000);
        assertEquals(new DamageResolution.Impact(57, 21, 8, 17, 11, true), DamageResolution.resolve(critical, defenses));
        var ordinary = new Hit(200, 12_000, true, 500, 500, 15_000, 0);
        var unavailable = new Defense(false, 2_000, 1_000, 2_500, 1_000, false, 2_500, 8, 0);
        assertEquals(new DamageResolution.Impact(49, 0, 8, 0, 0, false), DamageResolution.resolve(ordinary, unavailable));
        var immune = new Defense(true, 0, 0, 0, 0, false, 0, 0, 0);
        assertEquals(new DamageResolution.Impact(0, 0, 0, 0, 0, false), DamageResolution.resolve(critical, immune));
    }

    /**
     * Use the same explicit rounding on each arithmetic fixture.
     * @param base original integer value
     * @param sources ordered contributions
     * @return rule evaluated by the scenario
     */
    private static Rule rule(long base, Source... sources) {
        return new Rule(BigDecimal.valueOf(base), List.of(sources), RoundingMode.HALF_UP);
    }
}
