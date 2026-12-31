package de.jadventure.business.world.combat;

/**
 * Resolve one deterministic weapon or spell impact before simultaneous living-state accounting.
 *
 * <p>Supply a captured {@link Hit} and {@link Defense} to {@link #resolve(Hit, Defense)}. The result
 * separates damage to the target, diversion, absorption, reflection and life steal. Percentage
 * inputs use {@link #BASIS} as the unit for one hundred percent. The caller combines independently
 * resolved impacts before accounting for simultaneous changes to health.</p>
 */
public final class DamageResolution {
    /** Unit for whole unmodified shares or percentages. */
    public static final int BASIS = 10_000;
    /** Individual passive defense cap. */
    private static final int MAX_PASSIVE = 7_500;

    /** Damage resolution reads only its captured inputs. */
    private DamageResolution() { }

    /**
     * Apply level, handedness, one critical roll, defense, diversion and absorption before calculating feedback.
     * @param hit rated attack and a captured critical roll
     * @param defense exact defender and potential protector state before any damage
     * @return resolved impact and separate feedback
     */
    public static Impact resolve(Hit hit, Defense defense) {
        if (defense.immune()) {
            return new Impact(0, 0, 0, 0, 0, false);
        }
        long amount = scale(hit.amount(), hit.levelFactor());
        if (hit.offHand()) {
            amount /= 2;
        }
        boolean critical = hit.roll() < hit.criticalChance();
        if (critical) {
            amount = scale(amount, hit.criticalFactor());
        }
        amount = scale(amount, BASIS - Math.min(defense.passive(), MAX_PASSIVE));
        amount = scale(amount, BASIS - defense.block());
        amount = scale(amount, BASIS - defense.armor());
        amount = scale(amount, BASIS - defense.resistance());
        long redirected = defense.protectorAvailable() ? scale(amount, defense.redirect()) : 0;
        long absorbed = Math.min(amount - redirected, defense.absorption());
        long actual = amount - redirected - absorbed;
        long reflection = Math.min(actual, scale(actual, defense.reflection()));
        long drain = Math.min(actual, scale(actual, hit.lifeSteal()));
        return new Impact(Math.toIntExact(actual), Math.toIntExact(redirected), Math.toIntExact(absorbed),
                Math.toIntExact(reflection), Math.toIntExact(drain), critical);
    }

    /**
     * Derive a drain request from the health actually assigned to this attack after simultaneous allocation.
     * @param healthLoss actual credited health loss, including any lawful redirected share
     * @param rate authorized nonnegative share in basis points
     * @return whole health points requested before the caster's own health limit
     * @throws IllegalArgumentException if the loss or share falls outside the damage domain
     */
    public static int drainHealing(int healthLoss, int rate) {
        ratios(rate);
        if (healthLoss < 0) {
            throw new IllegalArgumentException("Invalid credited health loss");
        }
        return Math.toIntExact(scale(healthLoss, rate));
    }

    /**
     * Calculate the rounded-down scaled share using exact multiplication.
     * @param quantity source magnitude
     * @param rate factor or share in basis points
     * @return nonnegative scaled magnitude
     */
    private static long scale(long quantity, int rate) {
        return Math.multiplyExact(quantity, rate) / BASIS;
    }

    /**
     * Require an ordinary nonnegative percentage.
     * @param values ratios supplied by the captured rules
     */
    private static void ratios(int... values) {
        for (int value : values) {
            if (value < 0 || value > BASIS) {
                throw new IllegalArgumentException("Invalid damage proportion");
            }
        }
    }

    /**
     * Inputs of one independently resolved weapon or spell.
     * @param amount unmitigated damage
     * @param levelFactor attacker-to-target multiplier
     * @param offHand whether the specific weapon is in the off hand
     * @param roll single deterministic roll in the half-open basis-point range
     * @param criticalChance critical-hit probability in basis points
     * @param criticalFactor critical multiplier applied once
     * @param lifeSteal fraction of post-defense damage converted into healing
     */
    public record Hit(int amount, int levelFactor, boolean offHand, int roll,
                      int criticalChance, int criticalFactor, int lifeSteal) {
        /** Reject an incomplete or overflowing attack before evaluating a phase. */
        public Hit {
            ratios(criticalChance, lifeSteal);
            if (amount < 0 || levelFactor < 0 || levelFactor > 20_000 || roll < 0 || roll >= BASIS
                    || criticalFactor < BASIS || criticalFactor > 30_000) {
                throw new IllegalArgumentException("Invalid rated attack");
            }
        }
    }

    /**
     * Captured permissions, defenses and budgets for one target.
     * @param immune whether applicable damage is completely rejected
     * @param passive passive damage reduction in basis points
     * @param block active blocking reduction
     * @param armor physical armor reduction
     * @param resistance applicable type resistance
     * @param protectorAvailable whether the separate protector is eligible and alive at phase start
     * @param redirect fraction diverted after reductions
     * @param absorption remaining applicable shield units
     * @param reflection fraction delivered back to the original source
     */
    public record Defense(boolean immune, int passive, int block, int armor, int resistance,
                          boolean protectorAvailable, int redirect, int absorption, int reflection) {
        /** Validate the individual shares without applying a hidden combined cap. */
        public Defense {
            ratios(passive, block, armor, resistance, redirect, reflection);
            if (absorption < 0) {
                throw new IllegalArgumentException("Negative absorption");
            }
        }

        /** @return an undefended but otherwise ordinary target */
        public static Defense none() {
            return new Defense(false, 0, 0, 0, 0, false, 0, 0, 0);
        }
    }

    /**
     * Outcome of resolving one impact, prior to simultaneous death or overkill accounting.
     * @param target damage remaining at the original target
     * @param redirected damage going to the confirmed protector
     * @param absorbed shield units spent
     * @param reflected feedback applied to the source
     * @param lifeStolen theoretical reciprocal healing available after damage
     * @param critical actual decision from the supplied roll
     */
    public record Impact(int target, int redirected, int absorbed, int reflected, int lifeStolen, boolean critical) { }
}
