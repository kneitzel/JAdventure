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
        return rate(template, revision, slot, quality, level, distribution, EquipmentProfile.standard());
    }

    /**
     * Allocate the published profile's budget and retain the original independent points.
     * @param template reusable item definition
     * @param revision authored revision
     * @param slot published place
     * @param quality original production category
     * @param level fixed produced level
     * @param distribution complete nonnegative allocation percentages
     * @param profile active offline valuation
     * @return captured proposed rating for an individual piece
     */
    public static EquipmentValue rate(ItemTemplate template, long revision, Slot slot, Quality quality, int level,
                                      Map<String, Integer> distribution, EquipmentProfile profile) {
        if (distribution.values().stream().mapToLong(Integer::longValue).sum() != 100
                || distribution.values().stream().anyMatch(value -> value < 0)) {
            throw new IllegalArgumentException("Equipment allocation must sum to 100 percent");
        }
        BigDecimal budget = profile.budget(slot, level);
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
        return effective(value, career, EquipmentProfile.standard());
    }

    /**
     * Evaluate active and potential properties using the same profile as the live combat graph.
     * @param value exact original equipment rating
     * @param career wearer's confirmed class and independently earned training
     * @param profile startup conversion authority
     * @return converted active and potential statistics with independent dormancy and base usability
     */
    public static Effective effective(EquipmentValue value, Optional<Career> career, EquipmentProfile profile) {
        String primary = career.map(EquipmentValuation::primary).orElse("PRIMARY");
        String secondary = career.map(candidate -> secondary(candidate, primary)).orElse("SECONDARY");
        var potential = new LinkedHashMap<String, BigDecimal>();
        value.points().forEach((statistic, points) -> add(potential, statistic, points, primary, secondary));
        var active = new LinkedHashMap<>(potential);
        var baseFailure = value.wearer().flatMap(requirements -> reason(requirements, career, primary));
        if (baseFailure.isPresent()) {
            active.clear();
        }
        var bonuses = new java.util.ArrayList<>(value.nativeBonuses());
        value.improvement().ifPresent(bonuses::add);
        value.socket().ifPresent(bonuses::add);
        value.stone().ifPresent(piece -> {
            var requirement = piece.value().wearer().orElseGet(() -> new EquipmentValue.Requirements(1, 0));
            piece.value().points().forEach((stat, points) -> {
                if (points.signum() > 0) {
                    bonuses.add(new Bonus(stat, points, requirement.level(), requirement.primary()));
                }
            });
        });
        BigDecimal activeExtra = BigDecimal.ZERO;
        BigDecimal potentialExtra = BigDecimal.ZERO;
        var dormant = new java.util.ArrayList<Bonus>();
        for (var bonus : bonuses) {
            potentialExtra = potentialExtra.add(bonus.points());
            add(potential, bonus.statistic(), bonus.points(), primary, secondary);
            if (baseFailure.isEmpty() && usable(bonus, career, primary)) {
                activeExtra = activeExtra.add(bonus.points());
                add(active, bonus.statistic(), bonus.points(), primary, secondary);
            } else {
                dormant.add(bonus);
            }
        }
        active.replaceAll(profile::convert);
        potential.replaceAll(profile::convert);
        return new Effective(value.level(), itemLevel(value, potentialExtra),
                baseFailure.isPresent() ? 0 : itemLevel(value, activeExtra), Map.copyOf(active),
                List.copyOf(dormant), Map.copyOf(potential), baseFailure);
    }

    /**
     * Find the first independently verifiable reason a wearer cannot use an equipment effect.
     * @param required authored level and class-relative attribute requirements
     * @param career confirmed current career
     * @param primary resolved class-relative attribute key
     * @return a private diagnostic with the required value, if unavailable
     */
    private static Optional<String> reason(EquipmentValue.Requirements required, Optional<Career> career, String primary) {
        int level = career.map(Career::level).orElse(1);
        int points = career.map(current -> current.stats().get(Career.Attribute.valueOf(primary).ordinal())).orElse(0);
        if (level < required.level()) {
            return Optional.of("Requires level " + required.level());
        }
        return points < required.primary() ? Optional.of("Requires " + required.primary() + " " + primary) : Optional.empty();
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
        return reason(new EquipmentValue.Requirements(bonus.level(), bonus.primary()), value, primary).isEmpty();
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
     * @param potentialPoints converted benefits when every addition can be used
     * @param unavailable independent unmet requirement of the original piece
     */
    public record Effective(int originalLevel, int globalLevel, int usableLevel, Map<String, BigDecimal> points,
                            List<Bonus> dormant, Map<String, BigDecimal> potentialPoints, Optional<String> unavailable) { }
}
