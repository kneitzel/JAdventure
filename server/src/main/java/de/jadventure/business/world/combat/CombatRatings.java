package de.jadventure.business.world.combat;

import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Career.Attribute;
import de.jadventure.business.world.item.EquipmentProfile;
import de.jadventure.business.world.item.EquipmentValuation;
import de.jadventure.business.world.item.ItemPiece;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static de.jadventure.business.world.combat.EffectiveAttributes.Operation.ADD;
import static de.jadventure.business.world.combat.EffectiveAttributes.Operation.DEVELOPMENT;

/**
 * Resolve live class development and confirmed equipment through the same complete effective-value calculation.
 *
 * <p>Call {@link #rate(Optional, List)} using confirmed equipment and permanent progression. The returned
 * {@link Rating} supplies the effective combat attributes and the original career baseline. Class
 * resource maxima are derived by {@link #classVitals(Career)}. Ordering and evaluation of the attribute
 * graph belong to {@link EffectiveAttributes}.</p>
 */
public final class CombatRatings {
    /** Stateless rating functions. */
    private CombatRatings() { }

    /** Existing roleplay apparel pieces retain their purely visual effects. */
    private static final java.util.Set<String> VISUAL_APPAREL = java.util.Set.of("item:starter-boots", "item:travel-cloak",
            "item:starter-robe", "item:starter-chest", "item:starter-legs");

    /**
     * Resolve effective attribute inputs from the approved pieces currently equipped.
     * @param career character's confirmed career, if selected
     * @param equipped original equipped pieces with distinct ownership, including appearance-only clothing
     * @return effective combat snapshot for the current phase
     */
    public static Rating rate(Optional<Career> career, List<ItemPiece> equipped) {
        return rate(career, equipped, EquipmentProfile.standard());
    }

    /**
     * Resolve effective values using the same offline profile as ordinary personal comparisons.
     * @param career current trained attributes
     * @param equipped exact confirmed equipment on this recipient
     * @param profile startup equipment conversion
     * @return confirmed effective combat projection
     */
    public static Rating rate(Optional<Career> career, List<ItemPiece> equipped, EquipmentProfile profile) {
        return new Rating(EffectiveAttributes.evaluate(attributeRules(career, equipped, profile)), career);
    }

    /**
     * Derive class resource maxima from permanent confirmed progression.
     * @param career current class profile
     * @return complete positive resource capacities
     */
    public static CombatVitals classVitals(Career career) {
        var rules = attributeRules(Optional.of(career), List.of(), EquipmentProfile.standard());
        rules.put("health", rule(50, dependency(Attribute.CONSTITUTION, 10)));
        var resource = career.profession().resource();
        rules.put("resource", switch (resource) {
            case STAMINA -> rule(50, dependency(Attribute.CONSTITUTION, 5), dependency(Attribute.STRENGTH, 2));
            case MANA -> rule(20, dependency(Attribute.INTELLIGENCE, 8), dependency(Attribute.WISDOM, 2));
            case ENERGY -> rule(100);
        });
        var resolved = EffectiveAttributes.evaluate(rules);
        return CombatVitals.full(resource, resolved.get("health"), resolved.get("resource"));
    }

    /**
     * Capture declaration-order development and flat equipped sources before any dependency is evaluated.
     * @param career current trained attributes
     * @param equipped exact durable equipment
     * @param profile checked conversion used for confirmed effects
     * @return candidate attribute rules with all confirmed sources
     */
    private static Map<String, EffectiveAttributes.Rule> attributeRules(Optional<Career> career, List<ItemPiece> equipped,
                                                                        EquipmentProfile profile) {
        var sources = new LinkedHashMap<String, List<EffectiveAttributes.Source>>();
        for (Attribute attribute : Attribute.values()) {
            int progression = career.map(value -> value.stats().get(attribute.ordinal()) - initial(career, attribute)).orElse(0);
            sources.put(attribute.name(), new ArrayList<>(List.of(new EffectiveAttributes.Source("career-growth", DEVELOPMENT, progression))));
        }
        equipped.stream().filter(item -> item.value() != null && !VISUAL_APPAREL.contains(item.templateId())
                && (item.wear() == null || item.wear().remaining() > 0))
                .forEach(item -> EquipmentValuation.effective(item.value(), career, profile).points().forEach((name, amount) -> {
                    String field = switch (name) {
                        case "PRIMARY" -> Attribute.STRENGTH.name();
                        case "SECONDARY" -> Attribute.DEXTERITY.name();
                        default -> name;
                    };
                    sources.computeIfAbsent(field, ignored -> new ArrayList<>())
                            .add(new EffectiveAttributes.Source(item.pieceId().toString(), ADD, amount, null, 0, true));
                }));
        var rules = new LinkedHashMap<String, EffectiveAttributes.Rule>();
        sources.forEach((attribute, modifiers) -> rules.put(attribute, new EffectiveAttributes.Rule(
                BigDecimal.valueOf("BLOCK".equals(attribute) ? 0 : initial(career, Attribute.valueOf(attribute))),
                modifiers, RoundingMode.HALF_UP)));
        return rules;
    }

    /**
     * Resolve the original class allocation or a neutral legacy allocation.
     * @param career current confirmed profession if present
     * @param attribute stable attribute identity
     * @return starting value before development and added equipment
     */
    private static int initial(Optional<Career> career, Attribute attribute) {
        return career.map(value -> value.profession().initial().get(attribute.ordinal())).orElse(0);
    }

    /**
     * Construct a rounded resource-capacity rule.
     * @param base original capacity before attribute modifiers
     * @param sources contributions in evaluation order
     * @return rule for the capacity calculation
     */
    private static EffectiveAttributes.Rule rule(int base, EffectiveAttributes.Source... sources) {
        return new EffectiveAttributes.Rule(BigDecimal.valueOf(base), List.of(sources), RoundingMode.HALF_UP);
    }

    /**
     * Add one named attribute as a weighted input.
     * @param attribute source attribute
     * @param amount contribution per unit of the source attribute
     * @return dependent addition to a capacity rule
     */
    private static EffectiveAttributes.Source dependency(Attribute attribute, int amount) {
        return new EffectiveAttributes.Source("capacity-" + attribute.name(), ADD, BigDecimal.valueOf(amount), attribute.name(), 0, false);
    }

    /**
     * Exact effective combat attributes and their original baseline for rating weapon and defense outputs.
     * @param values complete checked integer attributes
     * @param career source of innate attributes
     */
    public record Rating(Map<String, Integer> values, Optional<Career> career) {
        /** Hold the candidate independently of later training or item mutations. */
        public Rating {
            values = Map.copyOf(values);
        }

        /**
         * Resolve the bonus over the initial class value.
         * @param attribute rated combat attribute
         * @return effective confirmed increment
         */
        public int bonus(Attribute attribute) {
            return values.get(attribute.name()) - initial(career, attribute);
        }

        /**
         * Resolve the complete effective value.
         * @param attribute rated combat attribute
         * @return confirmed effective value
         */
        public int value(Attribute attribute) {
            return values.get(attribute.name());
        }
    }
}
