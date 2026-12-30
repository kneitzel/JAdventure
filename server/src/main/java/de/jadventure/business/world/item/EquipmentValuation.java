package de.jadventure.business.world.item;

import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.item.EquipmentValue.Bonus;
import de.jadventure.business.world.item.EquipmentValue.Quality;
import de.jadventure.business.world.item.EquipmentValue.Slot;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Evaluates original allocations and wearer-specific additions independently of piece ownership.
 *
 * <p>{@link #rate(ItemTemplate, long, Slot, Quality, int, Map)} captures the authored basis for original equipment. {@link #effective(EquipmentValue,
 * Optional)} later derives usable attributes for the current wearer. Changing the wearer or
 * progression changes the projection without reallocating the original rating.</p>
 */
public final class EquipmentValuation {
    /** One hundred represents a complete percentage allocation. */
    private static final BigDecimal PERCENT = BigDecimal.valueOf(100);

    /** Stateless rating and wearer-projection functions. */
    private EquipmentValuation() { }

    /**
     * Allocate the published linear slot budget without rounding intermediate points.
     * @param template reusable item definition
     * @param revision authored revision
     * @param slot published place
     * @param quality original production category
     * @param level fixed produced level
     * @param distribution complete nonnegative allocation percentages
     * @return captured proposed rating for an individual piece
     * @throws IllegalArgumentException if the percentages do not cover the whole budget
     */
    public static EquipmentValue rate(ItemTemplate template, long revision, Slot slot, Quality quality, int level,
                                      Map<String, Integer> distribution) {
        if (distribution.values().stream().mapToLong(Integer::longValue).sum() != 100
                || distribution.values().stream().anyMatch(value -> value < 0)) {
            throw new IllegalArgumentException("Equipment allocation must sum to 100 percent");
        }
        BigDecimal budget = BigDecimal.valueOf((long) level * slot.pointsPerLevel());
        var points = new LinkedHashMap<String, BigDecimal>();
        distribution.forEach((key, share) -> points.put(key, budget.multiply(BigDecimal.valueOf(share)).divide(PERCENT)));
        return new EquipmentValue(template.id(), revision, slot, quality, level, budget, points);
    }

    /**
     * Project current wearer effects and the distinction between global and usable value.
     * @param value confirmed piece rating
     * @param career wearer's own confirmed class, if selected
     * @return exact private equipment effects and level estimates
     */
    public static Effective effective(EquipmentValue value, Optional<Career> career) {
        String primary = career.map(EquipmentValuation::primary).orElse("PRIMARY");
        String secondary = career.map(profile -> secondary(profile, primary)).orElse("SECONDARY");
        var effective = new LinkedHashMap<String, BigDecimal>();
        value.points().forEach((statistic, points) -> add(effective, statistic, points, primary, secondary));
        BigDecimal applied = BigDecimal.ZERO;
        BigDecimal potential = BigDecimal.ZERO;
        var dormant = new java.util.ArrayList<Bonus>();
        for (var bonus : List.of(value.improvement(), value.socket()).stream().flatMap(Optional::stream).toList()) {
            potential = potential.add(bonus.points());
            if (usable(bonus, career, primary)) {
                applied = applied.add(bonus.points());
                add(effective, bonus.statistic(), bonus.points(), primary, secondary);
            } else {
                dormant.add(bonus);
            }
        }
        return new Effective(value.level(), itemLevel(value, potential), itemLevel(value, applied),
                Map.copyOf(effective), List.copyOf(dormant));
    }

    /**
     * Read the highest authored starting attribute as the primary attribute.
     * @param career exact wearer
     * @return class-relative primary attribute key
     */
    private static String primary(Career career) {
        return secondary(career, "");
    }

    /**
     * Resolve the highest available starting attribute with fixed declaration-order ties.
     * @param career exact wearer
     * @param exclude current primary key when finding the secondary value
     * @return corresponding fixed attribute key
     */
    private static String secondary(Career career, String exclude) {
        Career.Attribute selected = null;
        int maximum = -1;
        for (var attribute : Career.Attribute.values()) {
            int amount = career.profession().initial().get(attribute.ordinal());
            if (!attribute.name().equals(exclude) && amount > maximum) {
                selected = attribute;
                maximum = amount;
            }
        }
        return java.util.Objects.requireNonNull(selected).name();
    }

    /**
     * Determine whether a persistent addition can currently contribute its points.
     * @param bonus original wearer requirements
     * @param value exact confirmed career if selected
     * @param primary fixed attribute resolved for this wearer
     * @return whether the addition is active for this wearer
     */
    private static boolean usable(Bonus bonus, Optional<Career> value, String primary) {
        return value.map(career -> career.level() >= bonus.level()
                && career.stats().get(Career.Attribute.valueOf(primary).ordinal()) >= bonus.primary())
                .orElse(bonus.level() == 1 && bonus.primary() == 0);
    }

    /**
     * Collect points after resolving class-relative entries to their current fixed attributes.
     * @param values private detached attribute totals
     * @param statistic originally rated property
     * @param points precise value
     * @param primary current primary property
     * @param secondary current secondary property
     */
    private static void add(Map<String, BigDecimal> values, String statistic, BigDecimal points,
                            String primary, String secondary) {
        String resolved = switch (statistic) {
            case "PRIMARY" -> primary;
            case "SECONDARY" -> secondary;
            default -> statistic;
        };
        values.merge(resolved, points, BigDecimal::add);
    }

    /**
     * Compute the final level for additions using the original captured baseline per produced level.
     * @param value confirmed rating
     * @param extra effective or potential added points
     * @return calculated whole display level
     */
    private static int itemLevel(EquipmentValue value, BigDecimal extra) {
        return value.budget().add(extra).multiply(BigDecimal.valueOf(value.level()))
                .divide(value.budget(), 0, RoundingMode.CEILING).intValueExact();
    }

    /**
     * Private wearer projection using only attributes of the original piece.
     * @param originalLevel produced level
     * @param globalLevel level with all installed bonuses
     * @param usableLevel current level with only active bonuses
     * @param points exact active statistics
     * @param dormant installed bonuses whose wearer requirements are unmet
     */
    public record Effective(int originalLevel, int globalLevel, int usableLevel, Map<String, BigDecimal> points,
                            List<Bonus> dormant) { }
}
