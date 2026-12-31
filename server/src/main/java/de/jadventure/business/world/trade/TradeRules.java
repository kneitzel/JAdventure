package de.jadventure.business.world.trade;

import de.jadventure.business.world.quest.VisitorCondition;
import de.jadventure.business.world.quest.VisitorCondition.Facts;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Select one directed, authored market category for the current visitor.
 *
 * <p>Every matching exclusion takes precedence. Among the remaining categories, the highest
 * priority takes effect. Fixed baseline tariffs still apply to items without a category tariff.
 * The constructor and {@link #validate(Map)} reject ambiguous rates and same-stock trading loops
 * before the market can offer a preview. Neither selection nor evaluation books a cart.</p>
 * @param faction merchant faction used for the directed decision
 * @param categories checked price overrides or explicit access exclusions
 */
public record TradeRules(String faction, List<Category> categories) {
    /** Maximum number of authored rules evaluated for any one market. */
    private static final int MAX_CATEGORIES = 32;

    /** Ensure each category belongs to this contact's faction. */
    public TradeRules {
        new Facts(faction, 0, 0);
        categories = List.copyOf(categories);
        if (categories.size() > MAX_CATEGORIES || categories.stream().anyMatch(rule -> !rule.condition().faction().equals(faction))) {
            throw new IllegalArgumentException("Invalid directed market categories");
        }
    }

    /**
     * Verify category prices against the baseline inventory contract before use.
     * @param baseline market's complete map of offered item templates
     * @throws IllegalArgumentException if two applicable categories disagree or permit a gain against the same stock
     */
    public void validate(Map<String, Market.Rate> baseline) {
        var limits = new HashMap<String, Bounds>();
        baseline.forEach((key, rate) -> limits.put(key, new Bounds(rate.buying(), rate.selling())));
        for (int first = 0; first < categories.size(); first++) {
            var category = categories.get(first);
            for (var price : category.rates().values()) {
                if (!baseline.containsKey(price.template())) {
                    throw new IllegalArgumentException("Unknown category tariff for " + price.template());
                }
                limits.compute(price.template(), (key, previous) -> previous.include(price));
            }
            for (Category other : categories.subList(first + 1, categories.size())) {
                if (!category.excluded() && !other.excluded() && category.priority() == other.priority()
                        && overlap(category.condition(), other.condition())) {
                    baseline.forEach((item, rate) -> {
                        if (!category.rates().getOrDefault(item, rate).equals(other.rates().getOrDefault(item, rate))) {
                            throw new IllegalArgumentException("Conflicting price categories at priority "
                                    + category.priority() + " for " + item);
                        }
                    });
                }
            }
        }
        limits.forEach((key, bound) -> {
            if (bound.cheapestPurchase() >= 0 && bound.bestSale() > bound.cheapestPurchase()) {
                throw new IllegalArgumentException("Profitable trading cycle for " + key);
            }
        });
    }

    /**
     * Find the winning price category using the exact same pure decision for preview and booking.
     * @param facts private standing and membership of the current visitor
     * @return the winning tariff overrides, possibly empty
     * @throws IllegalArgumentException if the visitor is excluded or the rule cannot be evaluated
     */
    public Map<String, Market.Rate> select(Facts facts) {
        if (facts == null || !faction.equals(facts.faction())) {
            throw new Rejected(Outcome.INVALID_FACTS);
        }
        Category best = null;
        for (Category rule : categories) {
            switch (rule.condition().evaluate(facts)) {
                case ERROR -> throw new Rejected(Outcome.INVALID_FACTS);
                case FAILED -> { }
                case PASSED -> {
                    if (rule.excluded()) {
                        throw new Rejected(Outcome.EXCLUDED);
                    }
                    if (best == null || rule.priority() > best.priority()) {
                        best = rule;
                    }
                }
            }
        }
        return best == null ? Map.of() : best.rates();
    }

    /** Public-independent reasons usable by the visitor's private shop response. */
    public enum Outcome {
        /** A matching authored exclusion blocked this visit. */
        EXCLUDED,
        /** The condition could not evaluate its required personal facts. */
        INVALID_FACTS,
        /** The selected item is unavailable in the requested direction. */
        ITEM_UNAVAILABLE
    }

    /** A category evaluation or item exclusion with a stable private response code. */
    public static final class Rejected extends IllegalArgumentException {
        /** Serialization version of the Java exception. */
        private static final long serialVersionUID = 1L;
        /** Stable per-visit decision. */
        private final Outcome reason;

        /**
         * Describe one authorized visitor's reason without leaking other facts.
         * @param reason one stable market decision
         */
        public Rejected(Outcome reason) {
            super(reason.name());
            this.reason = reason;
        }

        /** {@return the private response code for this caller} */
        public Outcome reason() {
            return reason;
        }
    }

    /**
     * Check both predicates at their rank and standing boundaries, including negation.
     * @param left first candidate at a priority
     * @param right second candidate at the same priority
     * @return whether any supported visitor could satisfy both
     */
    private static boolean overlap(VisitorCondition left, VisitorCondition right) {
        for (int standing : List.of(-1000, left.minimumStanding(), right.minimumStanding())) {
            for (int rank : List.of(0, 1, left.minimumRank(), right.minimumRank())) {
                var facts = new Facts(left.faction(), standing, rank);
                if (left.evaluate(facts) == VisitorCondition.Outcome.PASSED
                        && right.evaluate(facts) == VisitorCondition.Outcome.PASSED) {
                    return true;
                }
            }
        }
        return false;
    }

    /** {@return the authored category sequence and its faction} */
    public AttributeMap attributes() {
        return new AttributeMap(Map.of("faction", faction, "categories", categories.stream().map(Category::attributes).toList()));
    }

    /**
     * Load the exact authored pricing conditions of a market.
     * @param attributes saved market rule attributes
     * @return checked directed rule set whose prices still need market validation
     */
    public static TradeRules read(AttributeMap attributes) {
        return new TradeRules(attributes.require("faction", String.class),
                attributes.requireList("categories", AttributeMap.class).stream().map(Category::read).toList());
    }

    /**
     * One authored exclusion or price category.
     * @param priority explicit precedence among matching price categories
     * @param condition exact fact restriction on the current visitor
     * @param excluded whether matching removes merchant access altogether
     * @param rates overridden rates of individually known item templates
     */
    public record Category(int priority, VisitorCondition condition, boolean excluded, Map<String, Market.Rate> rates) {
        /** Reject conflicting meanings and rate keys before trying to price a visitor's item. */
        public Category {
            Objects.requireNonNull(condition, "condition");
            rates = Map.copyOf(rates);
            if (excluded && !rates.isEmpty() || rates.entrySet().stream().anyMatch(row -> !row.getKey().equals(row.getValue().template()))) {
                throw new IllegalArgumentException("Invalid market price category");
            }
        }

        /** {@return authored attributes of this category} */
        private AttributeMap attributes() {
            var prices = new ArrayList<>(rates.values());
            prices.sort(Comparator.comparing(Market.Rate::template));
            return new AttributeMap(Map.of("priority", priority, "condition", condition.attributes(), "excluded", excluded,
                    "rates", prices.stream().map(Market.Rate::attributes).toList()));
        }

        /**
         * Restore a category and the exact per-item rate choices.
         * @param attributes authored category fields
         * @return validated authored category
         */
        private static Category read(AttributeMap attributes) {
            var rates = new HashMap<String, Market.Rate>();
            for (var row : attributes.requireList("rates", AttributeMap.class)) {
                Market.Rate rate = Market.Rate.read(row);
                if (rates.putIfAbsent(rate.template(), rate) != null) {
                    throw new IllegalArgumentException("Duplicate category tariff for " + rate.template());
                }
            }
            return new Category(attributes.require("priority", BigInteger.class).intValueExact(),
                    VisitorCondition.read(attributes.require("condition", AttributeMap.class)),
                    attributes.require("excluded", Boolean.class), rates);
        }
    }

    /**
     * Extremes of a template's authorized unit prices across all categories.
     * @param cheapestPurchase smallest available buying price or minus one
     * @param bestSale largest available selling price or minus one
     */
    private record Bounds(long cheapestPurchase, long bestSale) {
        /**
         * Extend the price limits without treating an unavailable price as an offer.
         * @param rate one additional category's validated rate
         * @return updated extremes of the same stock
         */
        private Bounds include(Market.Rate rate) {
            long buy = rate.buying() < 0 ? cheapestPurchase : cheapestPurchase < 0 ? rate.buying()
                    : Math.min(cheapestPurchase, rate.buying());
            return new Bounds(buy, Math.max(bestSale, rate.selling()));
        }
    }
}
