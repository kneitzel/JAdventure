package de.jadventure.world.combat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Timings and exact life recovery shared by one running area's NPCs. */
public final class HomeRecovery {
    /** Divisor for whole life recovered at the simulation clock's resolution. */
    private static final BigDecimal TICKS_PER_SECOND=BigDecimal.valueOf(Body.HZ);
    /** Largest step count supported by the movement and rest counters. */
    private static final BigDecimal MAX_STEPS=BigDecimal.valueOf(Integer.MAX_VALUE);
    /** Timing used when the world omits its own recovery policy. */
    private static final HomeRecovery STANDARD=new HomeRecovery(Body.HZ,3*Body.HZ,new BigDecimal("0.25"));

    /** Failed active steps that qualify a blocked route for a correction. */
    private final int blockedSteps;
    /** Passive steps after returning home or appearing. */
    private final int restSteps;
    /** Exact fraction of maximum life recovered per second. */
    private final BigDecimal lifeFraction;

    /** @param blockedSteps threshold for actual obstructed movement
     * @param restSteps length of passive rest
     * @param lifeFraction recovery per simulation second */
    private HomeRecovery(int blockedSteps,int restSteps,BigDecimal lifeFraction) {
        this.blockedSteps=blockedSteps;
        this.restSteps=restSteps;
        this.lifeFraction=lifeFraction;
    }

    /** @return default timing for worlds without a selected balancing profile */
    public static HomeRecovery standard() { return STANDARD; }

    /**
     * Reads already inherited values from the world's selected profile.
     * @param returnHome effective return section, or null when absent
     * @param spawn effective spawn section, or null when absent
     * @return recovery policy for a newly activated area
     * @throws IllegalArgumentException on a malformed or out-of-range value
     */
    public static HomeRecovery fromProfile(JsonNode returnHome,JsonNode spawn) {
        var returning=section(returnHome,"returnHome");
        var spawning=section(spawn,"spawn");
        var health=returning.path("healthFractionPerSecond");
        var fraction=health.isMissingNode()?STANDARD.lifeFraction:number(health,"returnHome.healthFractionPerSecond");
        if (fraction.compareTo(BigDecimal.ONE)>0)
            throw new IllegalArgumentException("Balancing.returnHome.healthFractionPerSecond darf höchstens 1 sein.");
        return new HomeRecovery(steps(returning.path("blockedSeconds"),STANDARD.blockedSteps,"returnHome.blockedSeconds"),
                steps(spawning.path("restSeconds"),STANDARD.restSteps,"spawn.restSeconds"),fraction);
    }

    /** @return obstructed attempts before a legal correction may follow */
    public int blockedSteps() { return blockedSteps; }

    /** @return passive steps after complete recovery or ordinary arrival */
    public int restSteps() { return restSteps; }

    /**
     * Takes the difference of cumulative whole-point healing at two steps, preserving the fractional remainder.
     * @param maximumLife maximum life of the returning actor
     * @param previousElapsedTicks earlier steps since the start of return
     * @param currentElapsedTicks current steps since the start of return
     * @return newly recovered whole life points
     * @throws IllegalArgumentException on nonpositive life or a negative or reversed interval
     */
    public int healing(int maximumLife,long previousElapsedTicks,long currentElapsedTicks) {
        if (maximumLife<=0 || previousElapsedTicks<0 || currentElapsedTicks<previousElapsedTicks)
            throw new IllegalArgumentException("Ungültiger Zeitraum oder Höchstwert für die Regeneration.");
        return cumulative(maximumLife,currentElapsedTicks)-cumulative(maximumLife,previousElapsedTicks);
    }

    /** @param maximumLife maximum life of the returning actor
     * @param elapsedTicks steps since it started its return
     * @return cumulative whole points, limited to maximum life */
    private int cumulative(int maximumLife,long elapsedTicks) {
        var recovered=lifeFraction.multiply(BigDecimal.valueOf(elapsedTicks));
        if (recovered.compareTo(TICKS_PER_SECOND)>=0) return maximumLife;
        var scaled=recovered.multiply(BigDecimal.valueOf(maximumLife));
        if (scaled.compareTo(TICKS_PER_SECOND)<0) return 0;
        return scaled.divide(TICKS_PER_SECOND,0,RoundingMode.DOWN).intValueExact();
    }

    /** @param node authored section or null
     * @param path section key for the validation message
     * @return object or missing node
     * @throws IllegalArgumentException on an authored value other than an object */
    private static JsonNode section(JsonNode node,String path) {
        if (node==null || node.isMissingNode()) return MissingNode.getInstance();
        if (!node.isObject()) throw new IllegalArgumentException("Balancing."+path+" muss ein Objekt sein.");
        return node;
    }

    /** @param node optional authored seconds
     * @param fallback whole steps used when absent
     * @param field field path for validation
     * @return whole steps rounded up to preserve positive waits
     * @throws IllegalArgumentException on a negative, nonfinite or malformed value */
    private static int steps(JsonNode node,int fallback,String field) {
        if (node.isMissingNode()) return fallback;
        var ticks=number(node,field).multiply(TICKS_PER_SECOND);
        if (ticks.signum()==0) return 0;
        if (ticks.compareTo(BigDecimal.ONE)<=0) return 1;
        return ticks.min(MAX_STEPS).setScale(0,RoundingMode.CEILING).intValueExact();
    }

    /** @param node authored number
     * @param field field path for validation
     * @return exact nonnegative number
     * @throws IllegalArgumentException on a negative, nonfinite or malformed value */
    private static BigDecimal number(JsonNode node,String field) {
        if (!node.isNumber() || node.isFloatingPointNumber() && !node.isBigDecimal()
                && !Double.isFinite(node.doubleValue()))
            throw new IllegalArgumentException("Balancing."+field+" muss eine endliche Zahl sein.");
        var value=node.decimalValue();
        if (value.signum()<0) throw new IllegalArgumentException("Balancing."+field+" darf nicht negativ sein.");
        return value;
    }
}
