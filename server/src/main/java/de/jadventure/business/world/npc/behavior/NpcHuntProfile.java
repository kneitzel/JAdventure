package de.jadventure.business.world.npc.behavior;

import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.Set;

/**
 * Checked optional field behavior settings for a placed hunter.
 *
 * <p>The registered rule caps recruitment before accepting these settings. The area simulation
 * observes the selected arrival and regeneration deadlines on each NPC. Return cadence can only
 * slow the movement interval already set by that actor's budget or legacy rule.</p>
 *
 * @param helpers maximum recruits per encounter, within the registered role's cap
 * @param callRadius largest legal separation of two compatible pack members, in cells
 * @param returnSteps minimum simulation steps between return movement opportunities, or zero to use normal cadence
 * @param restSeconds passive period after a valid return or replacement
 * @param regenSeconds interval between healing decisions while still returning
 * @param regenPercent percentage of maximum health restored at each eligible recovery, or zero to disable it
 */
public record NpcHuntProfile(int helpers, int callRadius, int returnSteps, int restSeconds,
                             int regenSeconds, int regenPercent) {
    /** All supported authored keys below {@code behavior.parameters.hunt}. */
    private static final Set<String> FIELDS = Set.of("helpers", "callRadius", "returnSteps", "restSeconds",
            "regenSeconds", "regenPercent");
    /** Longest rest or regeneration interval that can be configured or restored. */
    static final int MAX_SECONDS = 30;

    /**
     * Validate the common bounds for a resolved profile.
     * @throws IllegalArgumentException if any value lies outside its supported range
     */
    public NpcHuntProfile {
        bound("helpers", helpers, 0, 2);
        bound("callRadius", callRadius, 1, 8);
        bound("returnSteps", returnSteps, 0, 100);
        bound("restSeconds", restSeconds, 1, MAX_SECONDS);
        bound("regenSeconds", regenSeconds, 1, MAX_SECONDS);
        bound("regenPercent", regenPercent, 0, 50);
    }

    /**
     * Resolve the optional settings using the capabilities of the existing registered rule.
     * @param attributes authored fields under {@code behavior.parameters.hunt}
     * @param maximumHelpers maximum recruitment allowed by this registered rule
     * @return checked settings with defaults for omitted fields
     * @throws IllegalArgumentException if a field is invalid or the rule cannot recruit configured helpers
     */
    static NpcHuntProfile read(AttributeMap attributes, int maximumHelpers) {
        attributes.values().keySet().stream().filter(key -> !FIELDS.contains(key)).sorted().findFirst()
                .ifPresent(key -> { throw new IllegalArgumentException("Unknown behavior.parameters.hunt." + key); });
        int helpers = integer(attributes, "helpers", maximumHelpers, 0, maximumHelpers);
        if (helpers == 0 && attributes.values().containsKey("callRadius")) {
            throw new IllegalArgumentException("behavior.parameters.hunt.callRadius requires at least one helper");
        }
        return new NpcHuntProfile(helpers, integer(attributes, "callRadius", 5, 1, 8),
                integer(attributes, "returnSteps", 0, 0, 100), integer(attributes, "restSeconds", 3, 1, MAX_SECONDS),
                integer(attributes, "regenSeconds", 1, 1, MAX_SECONDS), integer(attributes, "regenPercent", 25, 0, 50));
    }

    /**
     * Charge improvements over the standard radius, rest and pace-independent healing.
     * The existing field rule's ordinary assist count, acquisition and mobility are charged separately.
     * @return additional whole behavior allocation points
     */
    public int extraCost() {
        return (helpers == 0 ? 0 : Math.max(0, callRadius - 5)) + Math.max(0, 3 - restSeconds)
                + Math.ceilDiv(Math.max(0, regenPercent - 25 * regenSeconds), 10);
    }

    /**
     * Decode a whole number using the complete offline field name for errors.
     * @param attributes authored hunt settings
     * @param field field to read
     * @param fallback default when absent
     * @param minimum inclusive lower bound
     * @param maximum inclusive upper bound
     * @return checked resulting integer
     */
    private static int integer(AttributeMap attributes, String field, int fallback, int minimum, int maximum) {
        var value = attributes.values().get(field);
        if (value == null && !attributes.values().containsKey(field)) {
            return fallback;
        }
        if (!(value instanceof BigInteger number) || number.compareTo(BigInteger.valueOf(minimum)) < 0
                || number.compareTo(BigInteger.valueOf(maximum)) > 0) {
            throw bounds(field, minimum, maximum);
        }
        return number.intValue();
    }

    /**
     * Require an integer within the allowed bounds of the authored field.
     * @param field exact parameter key
     * @param value resolved value
     * @param minimum inclusive lower bound
     * @param maximum inclusive upper bound
     */
    private static void bound(String field, int value, int minimum, int maximum) {
        if (value < minimum || value > maximum) {
            throw bounds(field, minimum, maximum);
        }
    }

    /**
     * Name the offending field consistently in offline validation.
     * @param field exact parameter key
     * @param minimum inclusive lower bound
     * @param maximum inclusive upper bound
     * @return failure suitable for an authoring diagnostic
     */
    private static IllegalArgumentException bounds(String field, int minimum, int maximum) {
        return new IllegalArgumentException("behavior.parameters.hunt." + field + " must be an integer in ["
                + minimum + ", " + maximum + "]");
    }
}
