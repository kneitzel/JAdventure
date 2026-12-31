package de.jadventure.business.world.combat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Derives an integer attribute graph from bounded, ordered and attributable sources.
 *
 * <p>Use {@link #evaluate(Map)} for a set of named rules. Rules contribute a base and an ordered list of
 * sources, some of which reference other values. Evaluation checks dependencies for missing names
 * and cycles, applies each operation phase and rounds once according to each attribute's rule.
 * Use {@link #scalar(Rule)} when every contribution is constant.</p>
 */
public final class EffectiveAttributes {
    /** Reject unreasonable input before beginning a complete calculation. */
    private static final int LIMIT = 64;
    /** Intermediate magnitude bound across stage accumulation. */
    private static final BigDecimal MAX_INTERMEDIATE = BigDecimal.valueOf(1_000_000_000_000L);
    /** Conversion from percentages in basis points. */
    private static final BigDecimal BASIS = BigDecimal.valueOf(10_000);

    /** No game state is modified while computing a candidate publication. */
    private EffectiveAttributes() { }

    /**
     * Resolve all affected values, rejecting invalid dependencies or arithmetic before returning any result.
     * @param rules named input rules in stable declaration order
     * @return complete immutable candidate publication
     */
    public static Map<String, Integer> evaluate(Map<String, Rule> rules) {
        if (rules.size() > LIMIT) {
            throw new IllegalArgumentException("Too many effective attribute rules");
        }
        var values = new LinkedHashMap<String, Integer>();
        var visiting = new HashMap<String, Boolean>();
        for (String id : rules.keySet()) {
            resolve(id, rules, values, visiting);
        }
        return Map.copyOf(values);
    }

    /**
     * Calculate the result of a scalar rule whose sources are all constants.
     * @param rule bounded scalar formula
     * @return resulting integer attribute
     */
    public static int scalar(Rule rule) {
        return apply(rule, source -> {
            if (source.dependency() != null) {
                throw new IllegalArgumentException("Scalar depends on an unavailable attribute");
            }
            return source.amount();
        });
    }

    /**
     * Recursively resolve a single dependency, with a precise cycle and missing-reference check.
     * @param id rule key
     * @param rules named input
     * @param values fully calculated earlier values
     * @param visiting current dependency marks
     * @return completed value
     */
    private static int resolve(String id, Map<String, Rule> rules, Map<String, Integer> values, Map<String, Boolean> visiting) {
        Integer recorded = values.get(id);
        if (recorded != null) {
            return recorded;
        }
        Rule rule = rules.get(id);
        if (rule == null || visiting.putIfAbsent(id, true) != null) {
            throw new IllegalArgumentException("Invalid effective attribute dependency: " + id);
        }
        int value = apply(rule, source -> {
            String dependency = source.dependency();
            return dependency == null ? source.amount() : bounded(source.amount().multiply(
                    BigDecimal.valueOf(resolve(dependency, rules, values, visiting))));
        });
        visiting.remove(id);
        values.put(id, value);
        return value;
    }

    /**
     * Apply source phases in declared order while accumulating factors and summed basis points.
     * @param rule complete bounded formula
     * @param resolve value lookup for one source
     * @return definitive integer result
     */
    private static int apply(Rule rule, java.util.function.Function<Source, BigDecimal> resolve) {
        BigDecimal value = rule.base();
        BigDecimal lower = null;
        BigDecimal upper = null;
        BigDecimal progress = BigDecimal.ZERO;
        BigDecimal flat = BigDecimal.ZERO;
        BigDecimal points = BigDecimal.ZERO;
        BigDecimal factor = BigDecimal.ONE;
        BigDecimal assigned = null;
        int assignmentPriority = Integer.MIN_VALUE;
        for (Source source : rule.sources()) {
            BigDecimal amount = resolve.apply(source);
            switch (source.operation()) {
                case DEVELOPMENT -> progress = bounded(progress.add(amount));
                case ADD -> flat = bounded(flat.add(amount));
                case BASIS_POINTS -> points = bounded(points.add(amount));
                case MULTIPLY -> factor = bounded(factor.multiply(amount));
                case SET -> {
                    if (assigned == null || source.priority() > assignmentPriority) {
                        assigned = amount;
                        assignmentPriority = source.priority();
                    }
                }
                case LOWER -> lower = lower == null ? amount : lower.max(amount);
                case UPPER -> upper = upper == null ? amount : upper.min(amount);
            }
        }
        value = bounded(value.add(progress));
        value = bounded(value.add(flat));
        value = bounded(value.multiply(BigDecimal.ONE.add(points.divide(BASIS))));
        value = bounded(value.multiply(factor));
        if (assigned != null) {
            value = assigned;
        }
        if (lower != null) {
            lower = lower.setScale(0, RoundingMode.CEILING);
            value = value.max(lower);
        }
        if (upper != null) {
            upper = upper.setScale(0, RoundingMode.FLOOR);
            if (lower != null && lower.compareTo(upper) > 0) {
                throw new IllegalArgumentException("Effective attribute bounds have no integer");
            }
            value = value.min(upper);
        }
        return value.setScale(0, rule.rounding()).intValueExact();
    }

    /**
     * Bound numeric scale and magnitude to avoid silently accepting pathological or overflowing rules.
     * @param amount provided or derived amount
     * @return same checked amount
     */
    private static BigDecimal bounded(BigDecimal amount) {
        if (amount.abs().compareTo(MAX_INTERMEDIATE) > 0 || amount.precision() > 100 || Math.abs((long) amount.scale()) > 60) {
            throw new ArithmeticException("Effective attribute arithmetic outside supported range");
        }
        return amount;
    }

    /** Source phases in the business calculation, independent from serialization. */
    public enum Operation {
        /** Add the confirmed change from progression. */
        DEVELOPMENT,
        /** Add an independent flat modifier. */
        ADD,
        /** Sum rate changes before multiplying. */
        BASIS_POINTS,
        /** Multiply independently rated factors. */
        MULTIPLY,
        /** Apply the highest priority replacement after arithmetic. */
        SET,
        /** Apply an inclusive lower bound. */
        LOWER,
        /** Apply an inclusive upper bound. */
        UPPER
    }

    /**
     * One explicitly identified contribution. A source may be private even when its resulting total is public.
     * @param id stable source label
     * @param operation calculation stage
     * @param amount constant amount or coefficient of a named input
     * @param dependency exact other attribute, or null for a constant
     * @param priority assignment priority, with earlier equal-priority sources winning
     * @param privateSource whether policy prohibits releasing the source name
     */
    public record Source(String id, Operation operation, BigDecimal amount, String dependency,
                         int priority, boolean privateSource) {
        /** Check the bounded numeric input and source identity. */
        public Source {
            if (id == null || id.isBlank() || id.length() > 80 || dependency != null && dependency.isBlank()) {
                throw new IllegalArgumentException("Invalid effective attribute source");
            }
            Objects.requireNonNull(operation, "calculation stage");
            bounded(amount);
        }

        /**
         * Construct an ordinary constant source.
         * @param id stable source label
         * @param operation calculation stage
         * @param amount constant magnitude
         */
        public Source(String id, Operation operation, long amount) {
            this(id, operation, BigDecimal.valueOf(amount), null, 0, false);
        }
    }

    /**
     * Complete inputs for one integer attribute.
     * @param base immutable starting value
     * @param sources ordered attributable sources
     * @param rounding final rounding policy after bounds
     */
    public record Rule(BigDecimal base, List<Source> sources, RoundingMode rounding) {
        /** Capture one bounded canonical declaration. */
        public Rule {
            bounded(base);
            sources = List.copyOf(sources);
            if (sources.size() > LIMIT) {
                throw new IllegalArgumentException("Too many attribute sources");
            }
            Objects.requireNonNull(rounding, "final rounding");
        }
    }
}
