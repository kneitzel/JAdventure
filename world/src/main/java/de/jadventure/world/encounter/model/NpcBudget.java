package de.jadventure.world.encounter.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.model.AnimalAppearance;

/** Published ordinary opponent budgets and their deterministic combat projection. */
public final class NpcBudget {
    /** All axes that can spend a share of the same opponent budget. */
    private enum Axis {
        /** Maximum life. */ HEALTH("health"),
        /** Outgoing contact strength. */ DAMAGE("damage"),
        /** Cadence of ordinary contacts. */ ATTACK_SPEED("attackSpeed"),
        /** Physical mitigation. */ ARMOR("armor"),
        /** General magical resistance. */ RESISTANCE("resistance"),
        /** Walking and pursuit speed. */ MOVEMENT("movement"),
        /** Defensive dodge probability. */ DODGE("dodge"),
        /** Combat reach. */ REACH("reach"),
        /** Known registered movement and group behaviours. */ BEHAVIOR("behavior");

        /** Exact authoring key. */
        final String key;

        /** @param key exact authoring key */
        Axis(String key) { this.key=key; }
    }

    /** @param key registered executable behaviour
     * @param role effective NPC role
     * @param roam approved ambient radius in metres
     * @param chase approved pursuit radius in metres
     * @param acquisition active radius for proactive acquisition in metres, zero for passive behaviour
     * @param reach nominal weapon contact reach in metres
     * @param helpers maximum direct calls during one encounter
     * @param callRadius approved maximum distance for each call */
    public record Behavior(String key,String role,double roam,double chase,double acquisition,double reach,int helpers,double callRadius) {
        /** Validate the actual behaviour inputs before charging their cost. */
        public Behavior {
            if (key==null || key.isBlank() || role==null || !Double.isFinite(roam+chase+acquisition+reach+callRadius)
                    || roam<0 || chase<0 || acquisition<0 || reach<=0 || helpers<0 || callRadius<0)
                throw new IllegalArgumentException("Ungültiges Gegnerverhalten.");
        }
    }

    /** @param health maximum whole life
     * @param damageBasisPoints outgoing damage multiplier before mitigation
     * @param attackInterval ordinary weapon interval in simulation steps
     * @param armor physical armour rating
     * @param resistance general magical resistance in basis points
     * @param dodge dodge chance in basis points
     * @param walking ambient movement in metres per second
     * @param running normal pursuit movement in metres per second
     * @param reach actual contact reach in metres */
    public record Stats(int health,int damageBasisPoints,int attackInterval,int armor,int resistance,int dodge,
                        double walking,double running,double reach) {
        /** Bound each value by its simulation representation and its effective units. */
        public Stats {
            if (health<1 || health>Integer.MAX_VALUE/1000 || damageBasisPoints<1 || damageBasisPoints>100_000
                    || attackInterval<AnimalAppearance.WINDUP_STEPS+AnimalAppearance.RECOVERY_STEPS
                    || armor<0 || armor>900 || resistance<0 || resistance>7500 || dodge<0 || dodge>7500
                    || !Double.isFinite(walking+running+reach) || walking<=0 || running<walking || reach<0)
                throw new IllegalArgumentException("Gegnerwerte liegen außerhalb der möglichen Kampfwerte.");
        }

        /** @param reach existing ordinary contact reach in metres @return the original unprofiled combat rules */
        public static Stats legacy(double reach) { return new Stats(150,10_000,30,0,0,0,1.7,3,reach); }
    }

    /** @param stats fixed authoritative values for a spawned opponent of the evaluated level
     * @param strength total level budget before allocation
     * @param behaviorPoints actual cost of the registered behaviour
     * @param offence relative effective contact pressure including cadence
     * @param defence relative effective survivability including mitigation
     * @param engagement combined pressure including contact reach and pursuit movement */
    public record Assessment(Stats stats,BigDecimal strength,BigDecimal behaviorPoints,
                             BigDecimal offence,BigDecimal defence,BigDecimal engagement) {}

    /** @param min inclusive lower bound @param max inclusive upper bound */
    private record Band(BigDecimal min,BigDecimal max) {
        /** @param value tested dimension @param key diagnostic property name */
        void require(BigDecimal value,String key) {
            if (value.compareTo(min)<0 || value.compareTo(max)>0)
                throw new IllegalArgumentException("Gegnerbudget "+key+" außerhalb "+min+"–"+max+": "+value);
        }
    }

    /** @param referenceShare percentage assigned by the reference creature
     * @param unitsPerPoint change in direct units for one extra budget point
     * @param shares allowed explicit percentages */
    private record Allocation(BigDecimal referenceShare,BigDecimal unitsPerPoint,Band shares) {}

    /** @param values direct values of the configured reference
     * @param walking neutral ambient speed @param running neutral pursuit speed
     * @param interval neutral ordinary action interval */
    private record Reference(Map<Axis,BigDecimal> values,BigDecimal walking,BigDecimal running,int interval) {}

    /** @param strength total points at this level @param reference actual level reference
     * @param costs registered behaviour factors at this level */
    private record Tier(BigDecimal strength,Reference reference,Map<String,BigDecimal> costs) {}

    /** Percentage total for an ordinary budget. */
    private static final BigDecimal FULL=BigDecimal.valueOf(100);
    /** Exact basis-point divisor before converting to the simulation unit. */
    private static final BigDecimal BASIS=BigDecimal.valueOf(10_000);
    /** Pure calculations retain decimal precision until the simulation requires a discrete value. */
    private static final MathContext PRECISION=MathContext.DECIMAL128;
    /** Executable and geometrically governed behaviour cost categories. */
    private static final Set<String> COST_KEYS=Set.of("ROAM_MELEE","roamPerMetre","chasePerMetre","acquisitionPerMetre",
            "reachPerMetre","packHelper","callPerMetre");

    /** Complete reference allocation and axis constraints of the released combat profile. */
    private final Map<Axis,Allocation> axes;
    /** Profiled levels, including optional individual reference and behaviour overrides. */
    private final Map<Integer,Tier> tiers;
    /** Hard limits on interactions beyond single-axis share bounds. */
    private final Map<String,Band> combinations;
    /** Per-role physical limit on one-hop helper count. */
    private final Map<String,Integer> packLimits;

    /** @param axes complete budget axes and rates @param tiers available level references
     * @param combinations hard performance bands @param packLimits limits by executable role */
    private NpcBudget(Map<Axis,Allocation> axes,Map<Integer,Tier> tiers,Map<String,Band> combinations,Map<String,Integer> packLimits) {
        this.axes=Map.copyOf(axes);
        this.tiers=Map.copyOf(tiers);
        this.combinations=Map.copyOf(combinations);
        this.packLimits=Map.copyOf(packLimits);
    }

    /** @param balance entire effective world balancing definition
     * @return checked strength profile, null when the older world does not opt in
     * @throws IllegalArgumentException on an incomplete or invalid authored profile */
    public static NpcBudget fromProfile(JsonNode balance) {
        var combat=balance.path("npcCombat");
        if (combat.isMissingNode()) return null;
        requireObject(combat,"npcCombat");
        var reference=reference(combat.path("reference"),null);
        var allocations=allocations(combat.path("axes"));
        var baseCosts=costs(combat.path("behaviorCosts"),false);
        var limits=new HashMap<String,Integer>();
        requireObject(combat.path("maxPackHelpers"),"maxPackHelpers");
        combat.path("maxPackHelpers").properties().forEach(entry->limits.put(entry.getKey(),whole(entry.getValue(),entry.getKey())));
        var combinations=new HashMap<String,Band>();
        requireObject(combat.path("combinations"),"combinations");
        for (String key:Set.of("offence","defence","engagement"))
            combinations.put(key,band(combat.path("combinations").path(key),key,null));
        var tiers=new HashMap<Integer,Tier>();
        requireObject(balance.path("npcLevels"),"npcLevels");
        for (var entry:balance.path("npcLevels").properties()) {
            int level;
            try { level=Integer.parseInt(entry.getKey()); }
            catch (NumberFormatException invalid) { throw new IllegalArgumentException("Ungültige Gegnerstufe: "+entry.getKey(),invalid); }
            var tier=entry.getValue();
            if (level<1) throw new IllegalArgumentException("Ungültige Gegnerstufe: "+entry.getKey());
            BigDecimal strength=amount(tier.path("strength"),"strength");
            if (strength.signum()<=0) throw new IllegalArgumentException("Gegnerstufe ohne positives Stärkebudget: "+level);
            var effectiveCosts=new HashMap<>(baseCosts);
            effectiveCosts.putAll(costs(tier.path("behaviorCosts"),true));
            tiers.put(level,new Tier(strength,reference(tier.path("reference"),reference),Map.copyOf(effectiveCosts)));
        }
        if (tiers.isEmpty()) throw new IllegalArgumentException("Gegnerprofil ohne Stufenreferenz.");
        return new NpcBudget(allocations,tiers,combinations,limits);
    }

    /** @param level fixed candidate level for this placement
     * @param percentages complete effective authoring allocation
     * @param behavior actual registered NPC configuration to be charged
     * @return authoritative candidate stats and auditable budget results
     * @throws IllegalArgumentException on unbalanced allocations, unpriced behaviour or unavailable references */
    public Assessment assess(int level,Map<String,BigDecimal> percentages,Behavior behavior) {
        var tier=tiers.get(level);
        if (tier==null) throw new IllegalArgumentException("Gegnerstufe ohne Stufenreferenz: "+level);
        if (percentages.size()!=Axis.values().length) throw new IllegalArgumentException("Gegnerbudget muss alle Anteile enthalten.");
        var share=new EnumMap<Axis,BigDecimal>(Axis.class);
        for (var axis:Axis.values()) {
            var value=percentages.get(axis.key);
            if (value==null) throw new IllegalArgumentException("Gegnerbudget ohne Anteil: "+axis.key);
            axes.get(axis).shares.require(value,axis.key);
            share.put(axis,value);
        }
        if (share.values().stream().reduce(BigDecimal.ZERO,BigDecimal::add).compareTo(FULL)!=0)
            throw new IllegalArgumentException("Gegnerbudget muss genau 100 Prozent verteilen.");
        var spent=behaviorPoints(tier,behavior);
        BigDecimal behaviorBudget=tier.strength.multiply(share.get(Axis.BEHAVIOR)).movePointLeft(2);
        if (spent.compareTo(behaviorBudget)>0) throw new IllegalArgumentException("Verhalten überschreitet das Gegnerbudget.");
        var resolved=new EnumMap<Axis,BigDecimal>(Axis.class);
        for (var axis:Axis.values()) if (axis!=Axis.BEHAVIOR) {
            var definition=axes.get(axis);
            BigDecimal delta=tier.strength.multiply(share.get(axis).subtract(definition.referenceShare)).movePointLeft(2);
            resolved.put(axis,tier.reference.values.get(axis).add(delta.multiply(definition.unitsPerPoint)));
        }
        return assessResolved(tier,resolved,behavior,spent);
    }

    /** @param tier checked level factors @param resolved direct result for each axis
     * @param behavior actual configured enemy @param spent exact registered cost @return simulation bounds and budget report */
    private Assessment assessResolved(Tier tier,Map<Axis,BigDecimal> resolved,Behavior behavior,BigDecimal spent) {
        for (var value:resolved.entrySet()) if (value.getValue().signum()<0)
            throw new IllegalArgumentException("Negativer Gegnerwert: "+value.getKey().key);
        var reference=tier.reference;
        var speed=resolved.get(Axis.ATTACK_SPEED);
        if (speed.signum()<=0) throw new IllegalArgumentException("Gegner kann keine Angriffe ausführen.");
        int interval=rounded(BigDecimal.valueOf(reference.interval).divide(speed,PRECISION),"attackSpeed");
        var movement=resolved.get(Axis.MOVEMENT);
        var reach=resolved.get(Axis.REACH).multiply(BigDecimal.valueOf(behavior.reach));
        if (reach.signum()<=0) throw new IllegalArgumentException("Gegner ohne wirksame Reichweite.");
        var stats=new Stats(rounded(resolved.get(Axis.HEALTH),"health"),basis(resolved.get(Axis.DAMAGE),"damage"),interval,
                rounded(resolved.get(Axis.ARMOR),"armor"),basis(resolved.get(Axis.RESISTANCE),"resistance"),
                basis(resolved.get(Axis.DODGE),"dodge"),reference.walking.multiply(movement).doubleValue(),
                reference.running.multiply(movement).doubleValue(),reach.doubleValue());
        var offence=ratio(stats.damageBasisPoints,10_000).multiply(ratio(reference.interval,interval),PRECISION);
        var defence=BigDecimal.valueOf(stats.health).divide(reference.values.get(Axis.HEALTH),PRECISION)
                .multiply(ratio(100+stats.armor,100),PRECISION)
                .multiply(ratio(10_000,10_000-stats.resistance),PRECISION)
                .multiply(ratio(10_000,10_000-stats.dodge),PRECISION);
        var engagement=offence.multiply(defence,PRECISION).multiply(movement,PRECISION).multiply(reach,PRECISION);
        combinations.get("offence").require(offence,"offence");
        combinations.get("defence").require(defence,"defence");
        combinations.get("engagement").require(engagement,"engagement");
        return new Assessment(stats,tier.strength,spent,offence,defence,engagement);
    }

    /** @param tier checked cost factors @param behavior actual configured capabilities @return points used by the registered behaviour */
    private BigDecimal behaviorPoints(Tier tier,Behavior behavior) {
        if (!"ROAM_MELEE".equals(behavior.key)) throw new IllegalArgumentException("Unbewertetes Gegnerverhalten: "+behavior.key);
        int max=packLimits.getOrDefault(behavior.role,0);
        if (behavior.helpers>max) throw new IllegalArgumentException("Zu viele Rudelhelfer für "+behavior.role+".");
        if (behavior.helpers>0 && behavior.callRadius==0) throw new IllegalArgumentException("Rudelruf ohne Reichweite.");
        return charge(tier,behavior.key,1).add(charge(tier,"roamPerMetre",behavior.roam))
                .add(charge(tier,"chasePerMetre",behavior.chase)).add(charge(tier,"acquisitionPerMetre",behavior.acquisition))
                .add(charge(tier,"reachPerMetre",behavior.reach)).add(charge(tier,"packHelper",behavior.helpers))
                .add(charge(tier,"callPerMetre",behavior.helpers==0?0:behavior.callRadius));
    }

    /** @param tier active level pricing @param key exactly one supported capability @param units used amount
     * @return configured cost @throws IllegalArgumentException if an active capability has no factor */
    private static BigDecimal charge(Tier tier,String key,double units) {
        if (units==0) return BigDecimal.ZERO;
        var cost=tier.costs.get(key);
        if (cost==null) throw new IllegalArgumentException("Unbewertetes Gegnermerkmal: "+key);
        return cost.multiply(BigDecimal.valueOf(units));
    }

    /** @param source common or tier-specific reference values @param defaults optional inherited reference
     * @return immutable resolved reference */
    private static Reference reference(JsonNode source,Reference defaults) {
        if (source.isMissingNode() && defaults!=null) return defaults;
        requireObject(source,"reference");
        var values=new EnumMap<Axis,BigDecimal>(Axis.class);
        for (var axis:Axis.values()) if (axis!=Axis.BEHAVIOR) {
            var field=source.path(axis.key);
            values.put(axis,field.isMissingNode() && defaults!=null?defaults.values.get(axis):amount(field,"reference."+axis.key));
        }
        var walking=source.path("walkMetresPerSecond");
        var running=source.path("runMetresPerSecond");
        var interval=source.path("intervalSteps");
        var reference=new Reference(Map.copyOf(values),walking.isMissingNode() && defaults!=null?defaults.walking:amount(walking,"walkMetresPerSecond"),
                running.isMissingNode() && defaults!=null?defaults.running:amount(running,"runMetresPerSecond"),
                interval.isMissingNode() && defaults!=null?defaults.interval:whole(interval,"intervalSteps"));
        if (Set.of(Axis.HEALTH,Axis.DAMAGE,Axis.ATTACK_SPEED,Axis.MOVEMENT,Axis.REACH).stream()
                .anyMatch(axis->reference.values.get(axis).signum()==0) || reference.walking.signum()==0
                || reference.running.compareTo(reference.walking)<0
                || reference.interval<AnimalAppearance.WINDUP_STEPS+AnimalAppearance.RECOVERY_STEPS)
            throw new IllegalArgumentException("Ungültige Stufenreferenz für Gegner.");
        return reference;
    }

    /** @param source exact common axis constraints @return complete allocation definitions */
    private static Map<Axis,Allocation> allocations(JsonNode source) {
        requireObject(source,"axes");
        if (source.size()!=Axis.values().length) throw new IllegalArgumentException("Gegnerprofil hat unvollständige Bewertungsachsen.");
        var values=new EnumMap<Axis,Allocation>(Axis.class);
        for (var axis:Axis.values()) {
            var field=source.path(axis.key);
            requireObject(field,axis.key);
            var share=amount(field.path("referenceShare"),axis.key+".referenceShare");
            var band=band(field,axis.key,FULL);
            band.require(share,axis.key+".referenceShare");
            var rate=axis==Axis.BEHAVIOR?BigDecimal.ZERO:amount(field.path("unitsPerPoint"),axis.key+".unitsPerPoint");
            if (axis!=Axis.BEHAVIOR && rate.signum()==0) throw new IllegalArgumentException("Gegnerachse ohne wirksame Bewertung: "+axis.key);
            values.put(axis,new Allocation(share,rate,band));
        }
        if (values.values().stream().map(Allocation::referenceShare).reduce(BigDecimal.ZERO,BigDecimal::add).compareTo(FULL)!=0)
            throw new IllegalArgumentException("Referenz verteilt nicht genau 100 Prozent.");
        return values;
    }

    /** @param fields known authored cost factors @param optional whether the entire override can be absent
     * @return registered factors by executable capability */
    private static Map<String,BigDecimal> costs(JsonNode fields,boolean optional) {
        if (optional && fields.isMissingNode()) return Map.of();
        requireObject(fields,"behaviorCosts");
        var result=new HashMap<String,BigDecimal>();
        fields.properties().forEach(entry->{
            if (!COST_KEYS.contains(entry.getKey())) throw new IllegalArgumentException("Unbekannte Verhaltensbewertung: "+entry.getKey());
            var factor=amount(entry.getValue(),entry.getKey());
            if (factor.signum()==0) throw new IllegalArgumentException("Aktives Gegnerverhalten benötigt positive Kosten: "+entry.getKey());
            result.put(entry.getKey(),factor);
        });
        return Map.copyOf(result);
    }

    /** @param fields inclusive min and max @param key diagnostic path @param ceiling largest possible bound, or null
     * @return validated performance band */
    private static Band band(JsonNode fields,String key,BigDecimal ceiling) {
        requireObject(fields,key);
        var min=amount(fields.path("min"),key+".min");
        var max=amount(fields.path("max"),key+".max");
        if (min.compareTo(max)>0 || ceiling!=null && max.compareTo(ceiling)>0)
            throw new IllegalArgumentException("Ungültige Grenzen für "+key+".");
        return new Band(min,max);
    }

    /** @param field expected object @param key diagnostic path */
    private static void requireObject(JsonNode field,String key) {
        if (!field.isObject()) throw new IllegalArgumentException("Unvollständiges Gegnerbudget: "+key);
    }

    /** @param field required decimal field @param key diagnostic path @return checked nonnegative value */
    private static BigDecimal amount(JsonNode field,String key) {
        if (!field.isNumber() || field.isFloatingPointNumber() && !field.isBigDecimal() && !Double.isFinite(field.doubleValue()))
            throw new IllegalArgumentException("Ungültiger Gegnerwert: "+key);
        var value=field.decimalValue();
        if (value.signum()<0) throw new IllegalArgumentException("Negativer Gegnerwert: "+key);
        return value;
    }

    /** @param field required whole field @param key diagnostic path @return checked nonnegative integer */
    private static int whole(JsonNode field,String key) {
        if (!field.isIntegralNumber() || !field.canConvertToInt() || field.intValue()<0)
            throw new IllegalArgumentException("Ungültiger Gegnerwert: "+key);
        return field.intValue();
    }

    /** @param decimal nonnegative factor @param key diagnostic path @return factor in basis points */
    private static int basis(BigDecimal decimal,String key) { return rounded(decimal.multiply(BASIS),key); }

    /** @param value direct amount in a discrete system @param key diagnostic path @return rounded simulation value */
    private static int rounded(BigDecimal value,String key) {
        try { return value.setScale(0,RoundingMode.HALF_UP).intValueExact(); }
        catch (ArithmeticException invalid) { throw new IllegalArgumentException("Gegnerwert nicht darstellbar: "+key,invalid); }
    }

    /** @param one numerator @param other positive denominator @return reference ratio */
    private static BigDecimal ratio(int one,int other) { return BigDecimal.valueOf(one).divide(BigDecimal.valueOf(other),PRECISION); }
}
