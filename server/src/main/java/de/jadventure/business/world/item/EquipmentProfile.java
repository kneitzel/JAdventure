package de.jadventure.business.world.item;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.item.EquipmentValue.Slot;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Published definition of equipment allocation and conversion for one server start.
 *
 * <p>Use {@link #budget(Slot, int)} when making new equipment and
 * {@link #convert(String, BigDecimal)} when using already stored points.
 * Publication specifies a linear conversion or an exact increasing cost
 * curve for every supported statistic. Curve points describe cumulative
 * cost for an effective value. The final segment also supplies the rate
 * above its last point, keeping old fixed allocations usable.</p>
 *
 * <p>The profile contains authored rules only. It never rewrites an
 * existing piece, its original budget, or confirmation receipts.</p>
 */
public final class EquipmentProfile extends GameObject {
    /** Canonical offline profile address shared by persistence and publication. */
    public static final String ADDRESS = "equipment-profile/world";
    /** Precision used for exact deterministic interpolation or extrapolation. */
    private static final MathContext CURVE_PRECISION = MathContext.DECIMAL128;
    /** Maximum cost or effective value at an individual authored curve point. */
    private static final BigDecimal MAX_TERM = new BigDecimal("100000");
    /** Highest safe effective increase per allocated point for an authored segment. */
    private static final BigDecimal MAX_CURVE_RATE = new BigDecimal("100");
    /** All supported fixed and class-relative budget statistics. */
    private static final Set<String> STATS = statKeys();
    /** Backward-compatible formula for worlds without a published profile. */
    private static final EquipmentProfile STANDARD = standardProfile();

    /** Released unit points per produced item level before slot weighting. */
    @ManualAttributes("pointsPerLevel")
    private final BigDecimal pointsPerLevel;
    /** Optional exact slot multipliers replacing the standard slot factors. */
    @ManualAttributes("slotFactors")
    private final Map<Slot, BigDecimal> slotFactors;
    /** Effective units awarded per stored point for these statistics. */
    @ManualAttributes("factors")
    private final Map<String, BigDecimal> factors;
    /** Authoring knots storing strictly increasing cumulative cost and effective value. */
    @ManualAttributes("curves")
    private final Map<String, List<Knot>> curves;

    /**
     * Restore and validate the complete published profile before it is selected.
     * @param attributes authored numeric factors and cost curves
     */
    @RestoreConstructor
    EquipmentProfile(Attributes attributes) {
        this(attributes.require("name", String.class), number(attributes.map(), "pointsPerLevel"),
                slots(attributes.require("slotFactors", AttributeMap.class)),
                numbers(attributes.require("factors", AttributeMap.class)),
                readCurves(attributes.require("curves", AttributeMap.class)));
    }

    /**
     * Configure bounded and complete costs, holding immutable authored inputs.
     * @param name exact profile document key
     * @param pointsPerLevel base cost per authored level
     * @param slotFactors optional override by exact slot
     * @param factors direct linear conversion by statistic
     * @param curves cost knots by statistic with no overlap with linear factors
     * @throws IllegalArgumentException if a cost is missing, ambiguous or outside its bounds
     */
    private EquipmentProfile(String name, BigDecimal pointsPerLevel, Map<Slot, BigDecimal> slotFactors,
                             Map<String, BigDecimal> factors, Map<String, List<Knot>> curves) {
        super(name);
        checked(pointsPerLevel, new BigDecimal("100"));
        var priced = new TreeSet<>(factors.keySet());
        priced.addAll(curves.keySet());
        if (!"world".equals(name) || !priced.equals(STATS) || factors.size() + curves.size() != STATS.size()) {
            var missing = new TreeSet<>(STATS);
            missing.removeAll(priced);
            throw new IllegalArgumentException("Invalid equipment costs. Missing: " + missing);
        }
        slotFactors.values().forEach(value -> checked(value, BigDecimal.TEN));
        factors.values().forEach(value -> checked(value, BigDecimal.TEN));
        this.pointsPerLevel = pointsPerLevel.stripTrailingZeros();
        this.slotFactors = Map.copyOf(slotFactors);
        this.factors = Map.copyOf(factors);
        this.curves = Map.copyOf(curves);
    }

    /** @return original valuation rules when the edition supplies no separate profile */
    public static EquipmentProfile standard() {
        return STANDARD;
    }

    /**
     * Compute the produced budget from its slot and level without intermediate rounding.
     * @param slot exact equipment production placement
     * @param level fixed produced level
     * @return exact budget to capture on the new piece
     */
    public BigDecimal budget(Slot slot, int level) {
        var standardFactor = BigDecimal.valueOf(slot.pointsPerLevel(), 1);
        return pointsPerLevel.multiply(slotFactors.getOrDefault(slot, standardFactor)).multiply(BigDecimal.valueOf(level));
    }

    /**
     * Convert original points through this edition's factor or interpolated cost curve.
     * @param statistic known statistic after resolving class-relative entries where possible
     * @param points original exact allocated points
     * @return usable effective units for this profile
     */
    public BigDecimal convert(String statistic, BigDecimal points) {
        var factor = factors.get(statistic);
        if (factor != null) {
            return points.multiply(factor).stripTrailingZeros();
        }
        var curve = curves.get(statistic);
        if (curve == null) {
            throw new IllegalArgumentException("Missing equipment cost for " + statistic);
        }
        for (int upper = 1; upper < curve.size(); upper++) {
            var right = curve.get(upper);
            if (points.compareTo(right.cost()) <= 0 || upper == curve.size() - 1) {
                var left = curve.get(upper - 1);
                var fraction = points.subtract(left.cost()).divide(right.cost().subtract(left.cost()), CURVE_PRECISION);
                return left.value().add(right.value().subtract(left.value()).multiply(fraction)).stripTrailingZeros();
            }
        }
        throw new IllegalStateException("Equipment curve lacks a segment");
    }

    /**
     * Read a direct exact numeric field without dropping decimal precision.
     * @param row source field map
     * @param key exact authored key
     * @return captured decimal representation
     */
    static BigDecimal number(AttributeMap row, String key) {
        Object value = row.values().get(key);
        return value instanceof BigInteger whole ? new BigDecimal(whole) : row.require(key, BigDecimal.class);
    }

    /**
     * Validate a positive authored cost term and its bound.
     * @param value exact factor
     * @param maximum inclusive policy bound
     */
    private static void checked(BigDecimal value, BigDecimal maximum) {
        if (value.signum() <= 0 || value.compareTo(maximum) > 0) {
            throw new IllegalArgumentException("Equipment factor outside published bounds");
        }
    }

    /** @return catalogue of keys understood by valuation and combat */
    private static Set<String> statKeys() {
        var keys = new TreeSet<>(Set.of("PRIMARY", "SECONDARY", "BLOCK"));
        for (var attribute : Career.Attribute.values()) {
            keys.add(attribute.name());
        }
        return Set.copyOf(keys);
    }

    /** @return original linear slot budgets and one-to-one fixed attributes */
    private static EquipmentProfile standardProfile() {
        var factors = new LinkedHashMap<String, BigDecimal>();
        STATS.forEach(key -> factors.put(key, BigDecimal.ONE));
        return new EquipmentProfile("world", BigDecimal.TEN, Map.of(), factors, Map.of());
    }

    /**
     * Decode the exact per-statistic factors.
     * @param fields authored numeric map
     * @return detached values by stable statistic
     */
    private static Map<String, BigDecimal> numbers(AttributeMap fields) {
        var values = new LinkedHashMap<String, BigDecimal>();
        fields.values().keySet().forEach(key -> values.put(key, number(fields, key)));
        return values;
    }

    /**
     * Decode authored positive slot factors.
     * @param fields authored slot map
     * @return detached values using the real production slots
     */
    private static Map<Slot, BigDecimal> slots(AttributeMap fields) {
        var values = new EnumMap<Slot, BigDecimal>(Slot.class);
        fields.values().keySet().forEach(key -> values.put(Slot.valueOf(key), number(fields, key)));
        return values;
    }

    /**
     * Decode complete increasing curve points and require their original zero.
     * @param fields authored cost curves by statistic
     * @return detached curves in their original authored order
     */
    private static Map<String, List<Knot>> readCurves(AttributeMap fields) {
        var result = new LinkedHashMap<String, List<Knot>>();
        for (String key : fields.values().keySet()) {
            var curve = new ArrayList<Knot>();
            for (AttributeMap row : fields.requireList(key, AttributeMap.class)) {
                var next = new Knot(number(row, "cost"), number(row, "value"));
                if (curve.isEmpty() ? next.cost().signum() != 0 || next.value().signum() != 0
                        : next.cost().compareTo(curve.getLast().cost()) <= 0 || next.value().compareTo(curve.getLast().value()) <= 0) {
                    throw new IllegalArgumentException("Equipment curve must start at zero and strictly increase: " + key);
                }
                if (!curve.isEmpty()) {
                    checked(next.cost(), MAX_TERM);
                    checked(next.value(), MAX_TERM);
                    var previous = curve.getLast();
                    if (next.value().subtract(previous.value()).compareTo(next.cost().subtract(previous.cost())
                            .multiply(MAX_CURVE_RATE)) > 0) {
                        throw new IllegalArgumentException("Equipment curve segment exceeds supported effect rate: " + key);
                    }
                }
                curve.add(next);
            }
            if (curve.size() < 2 || curve.size() > 32) {
                throw new IllegalArgumentException("Equipment curve requires 2 to 32 complete points: " + key);
            }
            result.put(key, List.copyOf(curve));
        }
        return result;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("pointsPerLevel", pointsPerLevel);
        var slots = new LinkedHashMap<String, Object>();
        slotFactors.forEach((slot, value) -> slots.put(slot.name(), value));
        attributes.put("slotFactors", new AttributeMap(slots));
        attributes.put("factors", new AttributeMap(new LinkedHashMap<>(factors)));
        var storedCurves = new LinkedHashMap<String, Object>();
        curves.forEach((key, curve) -> storedCurves.put(key, curve.stream().map(Knot::attributes).toList()));
        attributes.put("curves", new AttributeMap(storedCurves));
    }

    /**
     * One cumulative published cost and the exact effect it purchases.
     * @param cost total fixed points spent
     * @param value total effective units
     */
    private record Knot(BigDecimal cost, BigDecimal value) {
        /** @return original numeric fields of the ordered breakpoint */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("cost", cost, "value", value));
        }
    }
}
