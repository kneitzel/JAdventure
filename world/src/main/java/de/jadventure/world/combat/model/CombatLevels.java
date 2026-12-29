package de.jadventure.world.combat.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Level adjustment for an outgoing attack in one authored balancing profile. */
public final class CombatLevels {
    /** A difference strictly below half a basis point rounds to the neutral factor. */
    private static final BigDecimal HALF_BASIS_POINT=new BigDecimal("0.00005");
    /** Greatest adjustment representable by the damage pipeline. */
    private static final BigDecimal MAX_ADJUSTMENT=BigDecimal.valueOf(Integer.MAX_VALUE-10000L,4);
    /** A difference of one level adds or subtracts this fraction. */
    private final BigDecimal step;
    /** Maximum absolute adjustment before the minimum of zero damage. */
    private final BigDecimal cap;

    /** @param step fractional change per level
     * @param cap absolute fractional bound */
    private CombatLevels(BigDecimal step,BigDecimal cap) {
        this.step=step;
        this.cap=cap;
    }

    /**
     * Reads the combat factors after the world has resolved inheritance and overrides.
     * @param combat effective {@code Balancing.combat} object, or absent for the documented profile defaults
     * @return immutable level adjustment
     * @throws IllegalArgumentException on a negative, nonfinite or malformed value
     */
    public static CombatLevels fromProfile(JsonNode combat) {
        if (combat==null || combat.isMissingNode()) combat=JsonNodeFactory.instance.objectNode();
        if (!combat.isObject()) throw new IllegalArgumentException("Balancing.combat: Objekt erwartet.");
        return new CombatLevels(fraction(combat.path("damageStep"),"0.05","damageStep"),
                fraction(combat.path("cap"),"0.30","cap"));
    }

    /**
     * Computes the single outgoing factor to apply before target mitigation.
     * @param attackerLevel positive level of the acting body
     * @param defenderLevel positive level of the target body
     * @return multiplier in basis points, where 10,000 is neutral
     */
    public int basisPoints(int attackerLevel,int defenderLevel) {
        if (attackerLevel<1 || defenderLevel<1) throw new IllegalArgumentException("Kampfstufe muss positiv sein.");
        long difference=(long)attackerLevel-defenderLevel;
        var adjustment=step.multiply(BigDecimal.valueOf(difference)).max(cap.negate()).min(cap);
        if (adjustment.abs().compareTo(HALF_BASIS_POINT)<0) return 10000;
        var supported=adjustment.max(BigDecimal.ONE.negate()).min(MAX_ADJUSTMENT);
        return BigDecimal.ONE.add(supported).movePointRight(4).setScale(0,RoundingMode.HALF_UP).intValueExact();
    }

    /** @param node optional authored number
     * @param fallback decimal default when the field is omitted
     * @param field field within the combat section
     * @return exact nonnegative fraction */
    private static BigDecimal fraction(JsonNode node,String fallback,String field) {
        if (node.isMissingNode()) return new BigDecimal(fallback);
        if (!node.isNumber() || node.isFloatingPointNumber() && !node.isBigDecimal()
                && !Double.isFinite(node.doubleValue())) {
            throw new IllegalArgumentException("Balancing.combat."+field+": Endliche Zahl erwartet.");
        }
        var value=node.decimalValue();
        if (value.signum()<0) throw new IllegalArgumentException("Balancing.combat."+field+": Darf nicht negativ sein.");
        return value;
    }
}
