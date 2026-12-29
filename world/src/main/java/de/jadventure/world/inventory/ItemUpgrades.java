package de.jadventure.world.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Permanent requirements and additions retained with authored equipment. */
public final class ItemUpgrades {
    /** @param minimumLevel permanent wearer level before additions, zero for an attribute-only requirement
     * @param primary minimum independently earned primary attribute
     * @param sockets number of separate gem places
     * @param intrinsic direct effects identified as original enchantments */
    public record Base(int minimumLevel,int primary,int sockets,List<String> intrinsic) {
        /** Freeze the original requirements, sockets and enchantments as part of the issued piece. */
        public Base {
            intrinsic=List.copyOf(intrinsic);
            if (minimumLevel<0 || primary<0 || sockets<0 || sockets>1 || intrinsic.size()>4
                    || intrinsic.stream().distinct().count()!=intrinsic.size()) {
                throw new IllegalArgumentException("Ungültige Anforderungen am Grundgegenstand.");
            }
        }
    }

    /** @param id stable released enchantment identity
     * @param revision immutable recipe edition
     * @param label visible name of the addition
     * @param itemLevel minimum original level of the item
     * @param artisanLevel minimum level of the applying character
     * @param training minimum confirmed enchanting practice in tenths
     * @param wearerLevel minimum level for the effect to work
     * @param primary minimum independently earned primary attribute for the effect
     * @param points permanent points by direct effect */
    public record Recipe(UUID id,long revision,String label,int itemLevel,int artisanLevel,int training,
                         int wearerLevel,int primary,Map<String,BigDecimal> points) {
        /** Check recipe values before release and again when restoring a saved addition. */
        public Recipe {
            Objects.requireNonNull(id);
            points=ItemValues.amounts(points);
            if (revision<1 || label.isBlank() || label.length()>128 || itemLevel<1 || artisanLevel<1
                    || training<0 || training>1000 || wearerLevel<1 || primary<0 || points.isEmpty()
                    || points.containsKey("socket") || points.containsKey("requirementReduction")
                    || points.values().stream().noneMatch(value->value.signum()>0)) {
                throw new IllegalArgumentException("Ungültige dauerhafte Verzauberung.");
            }
        }

        /** @param level current wearer level @param attribute independently earned primary value
         * @return whether the stored addition currently contributes */
        public boolean activeFor(int level,int attribute) {
            return level>=wearerLevel && attribute>=primary;
        }

        /** @return combined exact points of this individual addition */
        public BigDecimal budget() {
            return points.values().stream().reduce(BigDecimal.ZERO,BigDecimal::add);
        }

        /** @param slot actual equipment category from the original item
         * @return an independent set of allocated points for the shared valuation */
        public ItemBudget.Origin origin(ItemBudget.Slot slot) {
            return new ItemBudget.Origin(id,revision,slot,budget(),points);
        }
    }

    /** No state outside the immutable item and recipe. */
    private ItemUpgrades() {}

    /** @param quality generated grade
     * @return number of original enchantments required by the starter policy */
    public static int intrinsicCount(Craft.Quality quality) {
        return Math.max(0,quality.ordinal()-1);
    }

    /** @param minimum lowest generated level @param maximum highest generated level
     * @param intrinsic required count of original enchantments */
    public record QualityRule(int minimum,int maximum,int intrinsic) {
        /** Check the supported creation range and durable original slots. */
        public QualityRule {
            if (minimum<1 || maximum<minimum || intrinsic<0 || intrinsic>4)
                throw new IllegalArgumentException("Ungültige Erzeugungsregeln der Qualität.");
        }

        /** @param quality declared grade @param level original level @param count original enchantments */
        public void check(Craft.Quality quality,int level,int count) {
            if (level<minimum || level>maximum || count!=intrinsic) {
                throw new IllegalArgumentException("Itemlevel oder Eigenverzauberungen passen nicht zur Qualität "+quality.getLabel()+".");
            }
        }
    }

    /** @param quality generated grade @return startup rule when the profile supplies no override */
    public static QualityRule qualityRule(Craft.Quality quality) {
        int minimum=switch (quality) {
            case POOR,COMMON -> 1;
            case UNCOMMON -> 3;
            case RARE -> 5;
            case EPIC -> 10;
            case LEGENDARY -> 15;
        };
        int maximum=switch (quality) {
            case POOR -> 10;
            case COMMON -> 40;
            case UNCOMMON -> 70;
            case RARE -> 100;
            case EPIC -> 150;
            case LEGENDARY -> 200;
        };
        return new QualityRule(minimum,maximum,intrinsicCount(quality));
    }

    /** @param items published balancing section @return complete grade policies for template validation */
    public static Map<Craft.Quality,QualityRule> qualityRules(JsonNode items) {
        var rules=new EnumMap<Craft.Quality,QualityRule>(Craft.Quality.class);
        for (var quality:Craft.Quality.values()) {
            var fallback=qualityRule(quality);
            var range=items.path("qualityRanges").path(quality.authoredKey());
            int minimum=range.path("min").asInt(fallback.minimum());
            int maximum=range.path("max").asInt(fallback.maximum());
            int count=items.path("intrinsicCount").path(quality.authoredKey()).asInt(fallback.intrinsic());
            rules.put(quality,new QualityRule(minimum,maximum,count));
        }
        return Map.copyOf(rules);
    }

    /** @param key registered direct effect
     * @return whether the effect consumes an original enchantment slot */
    public static boolean intrinsic(String key) {
        return !key.equals("damagePerSecond") && !key.equals("armor") && !key.equals("socket");
    }

    /** Evaluate only the points saved with the individual and its components under a single profile.
     * @param budget currently active profile, or null for a legacy world
     * @param state saved item and its permanent addition, or null for an unbudgeted piece
     * @param gem exact separately stored socket piece, or null
     * @param wearer profession whose relative effects should be resolved
     * @param includeAddition whether the proposed or effective wearer qualifies for the permanent addition
     * @return combined direct amounts with no downstream attribute effects
     * @throws IllegalArgumentException if the profile cannot value the saved points */
    public static ItemValues values(ItemBudget budget,Craft.State state,ItemInstance gem,Gear.Profession wearer,
                                    boolean includeAddition) {
        if (budget==null || state==null || state.origin()==null) return new ItemValues(Map.of());
        var base=budget.effects(state.origin(),wearer);
        var addition=includeAddition?state.additional():null;
        var stone=gem==null?null:gem.craft();
        boolean socketed=stone!=null && stone.origin()!=null && stone.intact();
        if (addition==null && !socketed) return base;
        var result=new HashMap<>(base.values());
        if (addition!=null) budget.effects(addition.origin(state.origin().slot()),wearer).values()
                .forEach((key,value)->result.merge(key,value,BigDecimal::add));
        if (socketed) budget.effects(stone.origin(),wearer).values()
                .forEach((key,value)->result.merge(key,value,BigDecimal::add));
        return new ItemValues(result);
    }

    /** @param state original equipment and optional addition @param gem separately stored socket piece
     * @return exact permanent points for valuation, before applying wearer conditions */
    public static BigDecimal totalBudget(Craft.State state,ItemInstance gem) {
        if (state.origin()==null) return BigDecimal.ZERO;
        return state.origin().totalBudget().add(gemBudget(state,gem))
                .add(state.additional()==null?BigDecimal.ZERO:state.additional().budget());
    }

    /** @param state original equipment and optional addition @param gem separately stored socket piece
     * @return current global item level including any dormant permanent addition */
    public static int totalLevel(Craft.State state,ItemInstance gem) {
        return level(state,totalBudget(state,gem));
    }

    /** @param state original equipment and optional addition @param gem separately stored socket piece
     * @param wearerLevel actual wearer level @param wearerPrimary independently earned primary attribute
     * @return current level with only the permanent effects that can work for this wearer */
    public static int usableLevel(Craft.State state,ItemInstance gem,int wearerLevel,int wearerPrimary) {
        var total=totalBudget(state,gem);
        if (state.additional()!=null && !state.additional().activeFor(wearerLevel,wearerPrimary))
            total=total.subtract(state.additional().budget());
        return level(state,total);
    }

    /** @param state parent equipment @param gem optional pointed socket piece @return its independent permanent budget */
    private static BigDecimal gemBudget(Craft.State state,ItemInstance gem) {
        return state.upgradeBase()==null || state.upgradeBase().sockets()==0 || gem==null || gem.craft()==null
                || gem.craft().origin()==null?BigDecimal.ZERO:gem.craft().origin().totalBudget();
    }

    /** @param state original equipment @param budget total including accepted upgrades
     * @return level using the original value per level for this exact piece */
    private static int level(Craft.State state,BigDecimal budget) {
        if (state.itemLevel()==null) return 1;
        if (state.origin()==null || state.origin().totalBudget().signum()==0) return state.itemLevel();
        return budget.multiply(BigDecimal.valueOf(state.itemLevel())).divide(state.origin().totalBudget(),0,RoundingMode.CEILING)
                .min(BigDecimal.valueOf(Integer.MAX_VALUE)).intValueExact();
    }
}
