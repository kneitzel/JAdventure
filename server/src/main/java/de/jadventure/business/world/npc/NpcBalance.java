package de.jadventure.business.world.npc;

import de.jadventure.business.world.npc.behavior.NpcBehaviorProgress;
import de.jadventure.business.world.npc.behavior.NpcBehaviorReference;
import de.jadventure.business.world.npc.behavior.NpcHuntProfile;
import de.jadventure.business.world.npc.behavior.NpcBehaviorRegistry;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Percentage allocation for an ordinary placed V2 opponent, evaluated against its own level.
 *
 * <p>The distribution uses exactly the reference axes and must total one hundred percent within
 * each axis's allowed range. {@link #assess(int, NpcBehaviorReference)} compares a spawn at the
 * requested level against the reference at that same level. An existing NPC keeps the effective
 * stats captured when it spawned. The behavior allocation includes the registered movement, acquisition
 * and recruitment and any configured additional capabilities rated by {@link NpcHuntProfile}.</p>
 *
 * @param shares exact whole percentage points on all nine axes
 */
public record NpcBalance(Map<String, Integer> shares) {
    /** Published reference allocations. Behavior leaves room for a basic patrol and acquisition. */
    public static final Map<String, Integer> REFERENCE = Map.of("health", 20, "damage", 18, "attackSpeed", 12,
            "armor", 8, "resistance", 7, "movement", 10, "dodge", 5, "reach", 10, "behavior", 10);

    /**
     * Enforce the full total and half-to-one-and-a-half of each reference share.
     * @throws IllegalArgumentException if axes, percentages or bounds are invalid
     */
    public NpcBalance {
        shares = Map.copyOf(shares);
        if (!shares.keySet().equals(REFERENCE.keySet())) {
            throw new IllegalArgumentException("balance must include exactly " + REFERENCE.keySet().stream().sorted().toList());
        }
        for (var entry : new java.util.TreeMap<>(shares).entrySet()) {
            var bounds = range(entry.getKey());
            if (entry.getValue() < bounds.minimum() || entry.getValue() > bounds.maximum()) {
                throw axisBounds(entry.getKey(), bounds);
            }
        }
        if (shares.values().stream().mapToInt(Integer::intValue).sum() != 100) {
            throw new IllegalArgumentException("balance must allocate exactly 100 points");
        }
    }

    /**
     * Return the allowed whole-point boundaries for an authoring control.
     * @param axis exact reference allocation key
     * @return inclusive mathematical bounds used by the gameplay validator
     * @throws IllegalArgumentException if the axis is unknown
     */
    public static Range range(String axis) {
        var points = REFERENCE.get(axis);
        if (points == null) {
            throw new IllegalArgumentException("Unknown NPC budget axis: " + axis);
        }
        return new Range((points + 1) / 2, 3 * points / 2);
    }

    /**
     * Describe the inclusive integer limits of one allocation axis.
     * @param minimum smallest permitted value
     * @param maximum largest permitted value
     */
    public record Range(int minimum, int maximum) {
    }

    /**
     * Restore a complete percentage allocation with no free absolute values.
     * @param attributes one integer percentage per axis
     * @return checked allocation
     * @throws IllegalArgumentException if an axis is invalid or the individually valid values do not total 100
     */
    public static NpcBalance read(AttributeMap attributes) {
        var values = new LinkedHashMap<String, Integer>();
        attributes.values().keySet().stream().sorted().forEach(key -> {
            if (!REFERENCE.containsKey(key)) {
                throw new IllegalArgumentException("Unknown balance." + key);
            }
            var bounds = range(key);
            if (!(attributes.values().get(key) instanceof BigInteger value)
                    || value.compareTo(BigInteger.valueOf(bounds.minimum())) < 0
                    || value.compareTo(BigInteger.valueOf(bounds.maximum())) > 0) {
                throw axisBounds(key, bounds);
            }
            values.put(key, value.intValue());
        });
        return new NpcBalance(values);
    }

    /**
     * Describe the exact invalid field before converting an authored number or checking the complete allocation.
     * @param axis rejected allocation key
     * @param bounds inclusive range allowed by the same-level budget
     * @return error identifying the original field and allowed values
     */
    private static IllegalArgumentException axisBounds(String axis, Range bounds) {
        return new IllegalArgumentException("balance." + axis + " must be an integer in ["
                + bounds.minimum() + ", " + bounds.maximum() + "]");
    }

    /** @return original authored percentages */
    public AttributeMap attributes() {
        return new AttributeMap(new LinkedHashMap<>(shares));
    }

    /**
     * Evaluate the authoring choice against the equal-level reference and registered behavior.
     * @param level selected ordinary spawn level
     * @param behavior exact registered movement and acquisition behavior
     * @return reference, effective values and charged behavior budget
     * @throws IllegalArgumentException if a constraint or combined value exceeds the published bounds
     */
    public Assessment assess(int level, NpcBehaviorReference behavior) {
        if (level < 1 || level > 100) {
            throw new IllegalArgumentException("NPC balance reference level must be 1 through 100");
        }
        if (behavior.parameters().values().containsKey("interval")) {
            throw new IllegalArgumentException("behavior.parameters.interval cannot override the balance.movement allocation");
        }
        var profile = NpcBehaviorRegistry.builtIns().fieldRule(NpcBehaviorProgress.start(behavior))
                .filter(rule -> !behavior.id().value().equals("npc-behavior:dragon"))
                .map(rule -> rule.profile(behavior.parameters()))
                .orElseThrow(() -> new IllegalArgumentException("Uncosted behavior.id for a balanced NPC: " + behavior.id().value()));
        int cost = 2 + (profile.sight() + 2) / 3 + (profile.aggressive() ? 2 : 0)
                + (profile.packMember() ? 1 : 0) + 2 * profile.helpers()
                + profile.hunt().map(NpcHuntProfile::extraCost).orElse(0);
        if (cost > shares.get("behavior")) {
            throw new IllegalArgumentException("balance.behavior has " + shares.get("behavior") + " points but " + behavior.id().value()
                    + " requires " + cost + " at behavior.parameters");
        }
        Stats reference = new Stats(50 + 10 * level, 7 + 2 * level, 20, 5 + level / 4,
                4 + level / 5, 10, 2 + level / 8, 2);
        Stats effective = new Stats(scale(reference.health(), "health"), scale(reference.damage(), "damage"),
                interval(reference.attackSteps(), "attackSpeed"), scale(reference.armor(), "armor"),
                scale(reference.resistance(), "resistance"), interval(reference.movementSteps(), "movement"),
                scale(reference.dodge(), "dodge"), scale(reference.reach(), "reach"));
        double offense = (double) effective.damage() * reference.attackSteps() / (reference.damage() * effective.attackSteps());
        double defense = (double) effective.health() / reference.health()
                * guard(reference.armor(), effective.armor()) * guard(reference.resistance(), effective.resistance())
                * guard(reference.dodge(), effective.dodge());
        double reach = (double) effective.reach() * reference.movementSteps() / (reference.reach() * effective.movementSteps());
        if (offense > 1.65 || defense > 1.65 || reach > 1.65 || offense * defense * reach > 1.85) {
            throw new IllegalArgumentException("balance combined limits at level " + level + ": offense=" + offense
                    + ", defense=" + defense + ", reach=" + reach);
        }
        return new Assessment(reference, effective, cost, offense, defense, reach);
    }

    /**
     * Scale one magnitude by its integer percentage relative to the reference.
     * @param base equal-level reference value
     * @param axis allocation axis
     * @return positive effective value
     */
    private int scale(int base, String axis) {
        return Math.max(1, (base * shares.get(axis) + REFERENCE.get(axis) / 2) / REFERENCE.get(axis));
    }

    /**
     * Scale a period inversely so more speed shortens the interval.
     * @param base equal-level interval in steps
     * @param axis speed allocation axis
     * @return positive effective period in steps
     */
    private int interval(int base, String axis) {
        return Math.max(1, (base * REFERENCE.get(axis) + shares.get(axis) / 2) / shares.get(axis));
    }

    /**
     * Compare the effective durability of one positive percentage mitigation.
     * @param baseline reference mitigation percentage
     * @param effective evaluated mitigation percentage
     * @return effective durability multiplier against the same attacks
     */
    private static double guard(int baseline, int effective) {
        return (100.0 - baseline) / (100 - effective);
    }

    /**
     * Exact stats captured at spawn and saved with the actor.
     * @param health maximum health
     * @param damage ordinary attack strength
     * @param attackSteps interval between ordinary attacks
     * @param armor physical damage reduction in percent
     * @param resistance magical damage reduction in percent
     * @param movementSteps interval between confirmed movement steps
     * @param dodge chance of evading an ordinary harmful release in percent
     * @param reach ordinary attack range in grid cells
     */
    public record Stats(int health, int damage, int attackSteps, int armor, int resistance, int movementSteps,
                        int dodge, int reach) {
        /**
         * Validate captured values independently of changes to the authored world.
         * @throws IllegalArgumentException if a restored value cannot be a balanced stat
         */
        public Stats {
            if (health < 1 || health > 2000 || damage < 1 || damage > 400 || attackSteps < 1 || attackSteps > 60
                    || armor < 0 || armor > 75 || resistance < 0 || resistance > 75 || movementSteps < 1
                    || movementSteps > 60 || dodge < 0 || dodge > 50 || reach < 1 || reach > 3) {
                throw new IllegalArgumentException("Invalid captured NPC balance stats");
            }
        }

        /** @return persisted combat and movement values */
        public AttributeMap attributes() {
            return new AttributeMap(Map.of("health", health, "damage", damage, "attackSteps", attackSteps, "armor", armor,
                    "resistance", resistance, "movementSteps", movementSteps, "dodge", dodge, "reach", reach));
        }

        /**
         * Restore captured values without consulting a potentially changed template.
         * @param map snapshot stats
         * @return exact original values
         * @throws IllegalArgumentException if a stat is absent or invalid
         * @throws ArithmeticException if a stat is not a representable integer
         */
        public static Stats read(AttributeMap map) {
            return new Stats(number(map, "health"), number(map, "damage"), number(map, "attackSteps"), number(map, "armor"),
                    number(map, "resistance"), number(map, "movementSteps"), number(map, "dodge"), number(map, "reach"));
        }

        /**
         * Read a checked integer stat by its snapshot name.
         * @param map captured attributes
         * @param key selected stat
         * @return original value
         */
        private static int number(AttributeMap map, String key) {
            return map.require(key, BigInteger.class).intValueExact();
        }
    }

    /**
     * Author-facing results of comparing effective values to an equal-level reference.
     * @param reference baseline stats
     * @param effective values captured when this level is drawn
     * @param behaviorCost actually charged percentage points
     * @param offense relative damage per step
     * @param defense relative durability
     * @param reach relative movement and attack coverage
     */
    public record Assessment(Stats reference, Stats effective, int behaviorCost, double offense, double defense, double reach) { }
}
