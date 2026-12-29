package de.jadventure.world.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Computes the exact permanent budget of equipment in one effective balancing profile. */
public final class ItemBudget {
    /** Equipment categories used by the authoring format. */
    public enum Slot {
        /** One-handed weapon. */ ONE_HAND("1"),
        /** Two-handed weapon. */ TWO_HAND("2"),
        /** Shield. */ SHIELD("1"),
        /** Chest piece, including a robe. */ CHEST("1"),
        /** Legwear. */ LEGS("0.8"),
        /** Headwear. */ HEAD("0.7"),
        /** Footwear. */ BOOTS("0.5"),
        /** Ring. */ RING("0.4");

        /** Starter profile multiplier when the authored value is omitted. */
        private final BigDecimal defaultFactor;

        /** @param defaultFactor exact decimal multiplier */
        Slot(String defaultFactor) { this.defaultFactor=new BigDecimal(defaultFactor); }
    }

    /** @param templateId stable authored item definition
     * @param revision bound definition revision
     * @param slot actual budget slot of this instance
     * @param totalBudget complete awarded slot budget at creation, including the unallocated reserve
     * @param points fixed points assigned to each individual direct effect */
    public record Origin(UUID templateId,long revision,Slot slot,BigDecimal totalBudget,Map<String,BigDecimal> points) {
        /** Check and freeze the original allocation without resolving any wearer-specific values. */
        public Origin {
            Objects.requireNonNull(templateId,"templateId");
            Objects.requireNonNull(slot,"slot");
            points=ItemValues.amounts(points);
            if (revision<1 || totalBudget==null || totalBudget.signum()<0 || sum(points).compareTo(totalBudget)>0)
                throw new IllegalArgumentException("Ungültige Herkunft des Gegenstandsbudgets.");
            totalBudget=totalBudget.stripTrailingZeros();
        }
    }

    /** @param level assessed whole item level for the actual slot
     * @param origin the immutable allocation retained on the issued piece */
    public record Appraisal(int level,Origin origin) {
        /** Validate the assessed item level and its origin. */
        public Appraisal {
            if (level<1) throw new IllegalArgumentException("Itemlevel muss positiv sein.");
            Objects.requireNonNull(origin,"origin");
        }
    }

    /** Only direct, independently priced effects can receive budget. */
    private static final Set<String> EFFECTS=Set.of("damagePerSecond","armor","primaryAttribute","secondaryAttribute1",
            "secondaryAttribute2","strength","dexterity","constitution","intellect","wisdom","charisma","criticalChance",
            "blockChance","health","regeneration","cooldownReduction","ability","requirementReduction","socket");
    /** Conservative point rounding when an inverse cost is a repeating decimal. */
    private static final MathContext COST_PRECISION=new MathContext(MathContext.DECIMAL128.getPrecision(),RoundingMode.CEILING);
    /** Greatest representable public item level. */
    private static final BigDecimal MAX_LEVEL=BigDecimal.valueOf(Integer.MAX_VALUE);
    /** Complete percentage allocation. */
    private static final BigDecimal FULL=BigDecimal.valueOf(100);

    /** A reversible profile rule for one direct effect. */
    private interface Cost {
        /** @param value requested direct amount @return points required to buy it */
        BigDecimal points(BigDecimal value);
        /** @param points fixed allocation @return realized direct amount */
        BigDecimal effect(BigDecimal points);
    }

    /** @param perPoint positive direct amount gained per point */
    private record Linear(BigDecimal perPoint) implements Cost {
        @Override public BigDecimal points(BigDecimal value) { return divide(value,perPoint,COST_PRECISION); }
        @Override public BigDecimal effect(BigDecimal points) { return points.multiply(perPoint); }
    }

    /** @param points known allocated points @param value known effective amount */
    private record Knot(BigDecimal points,BigDecimal value) {}

    /** @param knots monotonically rising points and direct values including the origin */
    private record Curve(List<Knot> knots) implements Cost {
        @Override public BigDecimal points(BigDecimal value) { return interpolate(value,true); }
        @Override public BigDecimal effect(BigDecimal points) { return interpolate(points,false); }

        /** @param input value or point coordinate @param inverse whether the input is a value
         * @return interpolated other coordinate @throws IllegalArgumentException outside the rated interval */
        private BigDecimal interpolate(BigDecimal input,boolean inverse) {
            var from=knots.getFirst();
            if (input.signum()==0) return BigDecimal.ZERO;
            for (var to:knots.subList(1,knots.size())) {
                BigDecimal start=inverse?from.value:from.points;
                BigDecimal end=inverse?to.value:to.points;
                BigDecimal lower=inverse?from.points:from.value;
                BigDecimal upper=inverse?to.points:to.value;
                int compare=input.compareTo(end);
                if (compare==0) return upper;
                if (compare<0) return lower.add(divide(input.subtract(start).multiply(upper.subtract(lower)),
                        end.subtract(start),inverse?COST_PRECISION:MathContext.DECIMAL128)).min(upper);
                from=to;
            }
            throw new IllegalArgumentException("Gegenstandswert außerhalb der bewerteten Kurve.");
        }
    }

    /** @param factor positive point cost of the first full level of requirement reduction */
    private record RequirementReduction(BigDecimal factor) implements Cost {
        @Override public BigDecimal points(BigDecimal value) {
            try {
                var levels=value.toBigIntegerExact();
                return factor.multiply(new BigDecimal(levels.multiply(levels)));
            } catch (ArithmeticException fractional) {
                throw new IllegalArgumentException("Anforderungen können nur um ganze Stufen gesenkt werden.",fractional);
            }
        }

        @Override public BigDecimal effect(BigDecimal points) {
            return new BigDecimal(points.divideToIntegralValue(factor).toBigIntegerExact().sqrt());
        }
    }

    /** Points for each item level before applying the slot factor. */
    private final BigDecimal pointsPerLevel;
    /** Multipliers from the same effective balancing profile. */
    private final Map<Slot,BigDecimal> factors;
    /** Checked direct cost rule by effect key. */
    private final Map<String,Cost> costs;
    /** Optional exact copper amount per complete budget point, by registered catalogue type. */
    private final Map<String,BigDecimal> prices;
    /** Active primary and secondary attribute assignments for each profession. */
    private final Map<Gear.Profession,List<String>> attributes;

    /** @param pointsPerLevel base points
     * @param factors nonnegative multipliers by equipment category
     * @param costs direct effect rules in this profile
     * @param prices simple pricing factors by catalogue type
     * @param attributes complete immutable primary and secondary targets by profession */
    private ItemBudget(BigDecimal pointsPerLevel,Map<Slot,BigDecimal> factors,Map<String,Cost> costs,
                       Map<String,BigDecimal> prices,Map<Gear.Profession,List<String>> attributes) {
        this.pointsPerLevel=pointsPerLevel;
        this.factors=Map.copyOf(factors);
        this.costs=Map.copyOf(costs);
        this.prices=Map.copyOf(prices);
        this.attributes=attributes;
    }

    /**
     * Reads the equipment factors after inheritance and overrides have been applied.
     * @param items effective {@code Balancing.items} object, or absent for the starter defaults
     * @return one immutable budget profile
     * @throws IllegalArgumentException for malformed factors, curves or references
     */
    public static ItemBudget fromProfile(JsonNode items) { return fromProfile(items,Map.of()); }

    /** @param items effective {@code Balancing.items} object, or absent for the starter defaults
     * @param attributes published primary and secondary attribute order by profession, with defaults for omissions
     * @return one immutable budget profile with the released attribute mappings
     * @throws IllegalArgumentException for malformed factors, curves, references or attribute assignments */
    public static ItemBudget fromProfile(JsonNode items,Map<Gear.Profession,List<String>> attributes) {
        if (items==null || items.isMissingNode()) items=JsonNodeFactory.instance.objectNode();
        if (!items.isObject()) throw new IllegalArgumentException("Balancing.items: Objekt erwartet.");
        var pointsPerLevel=amount(items.path("pointsPerLevel"),BigDecimal.TEN,"pointsPerLevel");
        var slotFactors=object(items,"slotFactor");
        var factors=new EnumMap<Slot,BigDecimal>(Slot.class);
        for (var slot:Slot.values()) factors.put(slot,amount(slotFactors.path(slot.name()),slot.defaultFactor,"slotFactor."+slot.name()));

        var references=new HashMap<String,BigDecimal>();
        object(items,"references").properties().forEach(entry->references.put(entry.getKey(),
                amount(entry.getValue(),null,"references."+entry.getKey())));
        var costs=new HashMap<String,Cost>();
        object(items,"effects").properties().forEach(entry->{
            String key=entry.getKey();
            if (!EFFECTS.contains(key)) throw new IllegalArgumentException("Unbekannte Bewertung für "+key+".");
            costs.put(key,cost(entry.getValue(),key,references));
        });
        var block=items.path("blockPointsPerBudgetUnit");
        if (!block.isMissingNode()) {
            BigDecimal factor=amount(block,null,"blockPointsPerBudgetUnit");
            if (factor.signum()>0) costs.putIfAbsent("blockChance",new Linear(factor));
        }
        var prices=new HashMap<String,BigDecimal>();
        object(items,"pricePerPoint").properties().forEach(entry->prices.put(entry.getKey(),
                amount(entry.getValue(),null,"pricePerPoint."+entry.getKey())));
        return new ItemBudget(pointsPerLevel,factors,costs,prices,ItemValues.attributes(attributes));
    }

    /** Applies the equipment factor once to the global item level.
     * @param level positive global item level
     * @param slot equipment category
     * @return exact budget before allocation or presentation rounding */
    public BigDecimal points(int level,Slot slot) {
        if (level<=0) throw new IllegalArgumentException("Itemlevel muss positiv sein.");
        return pointsPerLevel.multiply(BigDecimal.valueOf(level)).multiply(factors.get(Objects.requireNonNull(slot)));
    }

    /** Convert either a complete percentage allocation or desired direct values to committed points.
     * @param templateId stable authored definition identity
     * @param revision bound definition revision
     * @param slot effective budget slot
     * @param level declared level, required for percentages and optional for direct values
     * @param allocationPercent direct cost categories distributed across the declared budget, empty in direct-value mode
     * @param directValues desired direct effects before incidental attribute consequences, empty in percentage mode
     * @return global item level and the durable exact allocation
     * @throws IllegalArgumentException on an invalid distribution, missing valuation or insufficient declared level */
    public Appraisal appraisal(UUID templateId,long revision,Slot slot,Integer level,Map<String,BigDecimal> allocationPercent,
                               Map<String,BigDecimal> directValues) {
        boolean percentage=!allocationPercent.isEmpty();
        boolean direct=!directValues.isEmpty();
        if (percentage==direct) throw new IllegalArgumentException("Genau eine Werteverteilung ist erforderlich.");
        if (level!=null && level<1) throw new IllegalArgumentException("Itemlevel muss positiv sein.");
        var capacity=points(1,slot);
        var allocation=new HashMap<String,BigDecimal>();
        if (percentage) {
            if (level==null) throw new IllegalArgumentException("Eine prozentuale Verteilung benötigt ein Itemlevel.");
            var shares=ItemValues.amounts(allocationPercent);
            if (sum(shares).compareTo(FULL)!=0) throw new IllegalArgumentException("Die Verteilung muss genau 100 Prozent ergeben.");
            BigDecimal total=points(level,slot);
            shares.forEach((key,share)->{
                var rule=requireCost(key);
                BigDecimal used=total.multiply(share).movePointLeft(2);
                rule.effect(used);
                allocation.put(key,used);
            });
        } else {
            ItemValues.amounts(directValues).forEach((key,value)->allocation.put(key,requireCost(key).points(value)));
        }
        BigDecimal used=sum(allocation);
        if (level==null && used.signum()==0) level=1;
        if (level==null) {
            if (capacity.signum()==0) throw new IllegalArgumentException("Für diesen Platz fehlt ein verteilbares Budget.");
            var required=used.divide(capacity,0,RoundingMode.CEILING);
            if (required.compareTo(MAX_LEVEL)>0) throw new IllegalArgumentException("Erforderliches Itemlevel zu groß.");
            level=required.intValueExact();
        }
        BigDecimal total=points(level,slot);
        if (used.compareTo(total)>0) throw new IllegalArgumentException("Das Itemlevel deckt die Gegenstandswerte nicht.");
        return new Appraisal(level,new Origin(templateId,revision,slot,total,allocation));
    }

    /** Resolve direct effects from the stored allocation under the effective profile.
     * @param origin immutable points, budget, slot and template revision of the actual item
     * @param wearer current class, required for relative attributes
     * @return concrete direct effects for the current wearer */
    public ItemValues effects(Origin origin,Gear.Profession wearer) {
        var resolved=new HashMap<String,BigDecimal>();
        var targets=wearer==null?null:attributes.get(wearer);
        origin.points.forEach((key,points)->resolved.merge(ItemValues.concrete(key,targets),requireCost(key).effect(points),BigDecimal::add));
        return new ItemValues(resolved);
    }

    /** @param proposed proposed budget, possibly absent in an older world
     * @return whether the same saved allocations or future prices can change under the proposal */
    public boolean revalues(ItemBudget proposed) {
        return proposed==null || !costs.equals(proposed.costs) || !prices.equals(proposed.prices);
    }

    /** @param effect registered direct effect
     * @param points checked reference allocation
     * @return the published amount at that reference, if rated and in range */
    public Optional<BigDecimal> reference(String effect,BigDecimal points) {
        var cost=costs.get(effect);
        if (cost==null) return Optional.empty();
        try {
            return Optional.of(cost.effect(points));
        } catch (IllegalArgumentException outside) {
            return Optional.empty();
        }
    }

    /** @param type actual item type
     * @param origin immutable awarded budget of this instance
     * @return exact undiscounted base price if this profile prices the type */
    public Optional<BigDecimal> price(String type,Origin origin) {
        return Optional.ofNullable(prices.get(type)).map(rate->rate.multiply(origin.totalBudget));
    }

    /** @param type actual item type @param points permanent points to quote
     * @return the exact configured price if the item type is priced */
    public Optional<BigDecimal> price(String type,BigDecimal points) {
        return Optional.ofNullable(prices.get(type)).map(rate->rate.multiply(points));
    }

    /** @param key abstract attribute slot @param wearer actual permanent profession
     * @return the resolved combat attribute key */
    public String attribute(String key,Gear.Profession wearer) {
        return ItemValues.concrete(key,wearer==null?null:attributes.get(wearer));
    }

    /** @param key a direct effect receiving a nonnegative amount
     * @return the explicit recognized cost rule @throws IllegalArgumentException when the effect is unpriced */
    private Cost requireCost(String key) {
        var rule=costs.get(key);
        if (rule==null) throw new IllegalArgumentException("Bewertung für "+key+" fehlt.");
        return rule;
    }

    /** @param node authored cost definition @param key known direct effect
     * @param references declared fixed reference metrics @return checked reversible rule */
    private static Cost cost(JsonNode node,String key,Map<String,BigDecimal> references) {
        String field="effects."+key;
        if (node.isNumber()) return new Linear(positive(node,field));
        return switch (node.path("kind").asText()) {
            case "CURVE" -> curve(node.path("points"),field);
            case "RELATIVE" -> {
                var reference=references.get(node.path("reference").asText());
                if (reference==null || reference.signum()<=0)
                    throw new IllegalArgumentException("Balancing.items."+field+": Positive Referenz fehlt.");
                yield new Linear(reference.multiply(positive(node.path("percentPerPoint"),field+".percentPerPoint")).movePointLeft(2));
            }
            case "REGISTERED" -> {
                if (!"requirementReduction".equals(key) || !key.equals(node.path("rule").asText()))
                    throw new IllegalArgumentException("Unbekannte registrierte Bewertung für "+key+".");
                yield new RequirementReduction(positive(node.path("factor"),field+".factor"));
            }
            default -> throw new IllegalArgumentException("Unbekannte Bewertungsart für "+key+".");
        };
    }

    /** @param values authored interpolation knots @param field description for diagnostics
     * @return piecewise linear interpolation with a single inverse */
    private static Curve curve(JsonNode values,String field) {
        if (!values.isArray() || values.size()<2) throw new IllegalArgumentException("Bewertungskurve für "+field+" unvollständig.");
        var knots=new ArrayList<Knot>();
        for (var node:values) {
            var next=new Knot(amount(node.path("points"),null,field+".points"),amount(node.path("value"),null,field+".value"));
            if (knots.isEmpty()) {
                if (next.points.signum()!=0 || next.value.signum()!=0)
                    throw new IllegalArgumentException("Bewertungskurve für "+field+" muss bei null beginnen.");
            } else {
                var last=knots.getLast();
                if (next.points.compareTo(last.points)<=0 || next.value.compareTo(last.value)<=0)
                    throw new IllegalArgumentException("Bewertungskurve für "+field+" muss streng steigen.");
            }
            knots.add(next);
        }
        return new Curve(List.copyOf(knots));
    }

    /** @param parent effective item profile @param key optional profile object
     * @return supplied object or an empty object @throws IllegalArgumentException on a malformed property */
    private static JsonNode object(JsonNode parent,String key) {
        var value=parent.path(key);
        if (value.isMissingNode()) return JsonNodeFactory.instance.objectNode();
        if (!value.isObject()) throw new IllegalArgumentException("Balancing.items."+key+": Objekt erwartet.");
        return value;
    }

    /** @param node required positive amount @param field diagnostic property path
     * @return exact positive amount @throws IllegalArgumentException on a nonpositive or invalid factor */
    private static BigDecimal positive(JsonNode node,String field) {
        var value=amount(node,null,field);
        if (value.signum()==0) throw new IllegalArgumentException("Balancing.items."+field+": Positive Zahl erwartet.");
        return value;
    }

    /** @param node optional JSON input @param fallback accepted base value for an omission, or null when required
     * @param field field within the equipment section
     * @return nonnegative decimal without rounding @throws IllegalArgumentException for invalid values */
    private static BigDecimal amount(JsonNode node,BigDecimal fallback,String field) {
        if (node.isMissingNode() && fallback!=null) return fallback;
        if (!node.isNumber() || node.isFloatingPointNumber() && !node.isBigDecimal() && !Double.isFinite(node.doubleValue()))
            throw new IllegalArgumentException("Balancing.items."+field+": Endliche Zahl erwartet.");
        var value=node.decimalValue();
        if (value.signum()<0) throw new IllegalArgumentException("Balancing.items."+field+": Darf nicht negativ sein.");
        return value;
    }

    /** @param values checked exact nonnegative entries @return the exact total */
    private static BigDecimal sum(Map<String,BigDecimal> values) {
        return values.values().stream().reduce(BigDecimal.ZERO,BigDecimal::add);
    }

    /** @param numerator exact dividend @param denominator positive exact divisor
     * @param rounding precision to use only for repeating decimals @return quotient */
    private static BigDecimal divide(BigDecimal numerator,BigDecimal denominator,MathContext rounding) {
        try { return numerator.divide(denominator); }
        catch (ArithmeticException repeating) { return numerator.divide(denominator,rounding); }
    }
}
