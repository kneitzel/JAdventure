package de.jadventure.world.encounter;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.simulation.model.TurnPhase;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.jadv.protocol.terrain.Point;

/** Keeps the verified hunting activity and deadline calculation of one level activation. */
public final class SpawnDemand {
    /**
     * Effective configuration shared by newly loaded levels.
     * @param lookbackSteps number of simulation steps for which a release is recent
     */
    public record Profile(long lookbackSteps) {
        /** Standard window at the simulation clock's resolution. */
        private static final Profile STANDARD=new Profile(300L*Body.HZ);

        /** Require a nonnegative hunting window. */
        public Profile {
            if (lookbackSteps<0) throw new IllegalArgumentException("Ungültiger Jagdzeitraum.");
        }

        /** @return default hunting activity window */
        public static Profile standard() { return STANDARD; }

        /** @param spawn effective spawn section, or null if absent
         * @return validated hunting profile
         * @throws IllegalArgumentException if the window or divisor is unsupported */
        public static Profile fromProfile(JsonNode spawn) {
            if (spawn==null || spawn.isMissingNode()) return STANDARD;
            if (!spawn.isObject()) throw new IllegalArgumentException("Balancing.spawn muss ein Objekt sein.");
            if (spawn.has("divisor") && !spawn.path("divisor").asText().equals("HUNTING_UNITS"))
                throw new IllegalArgumentException("Balancing.spawn.divisor muss HUNTING_UNITS sein.");
            var seconds=spawn.path("lookbackSeconds");
            if (seconds.isMissingNode()) return STANDARD;
            if (!seconds.isNumber() || seconds.isFloatingPointNumber() && !seconds.isBigDecimal()
                    && !Double.isFinite(seconds.doubleValue()) || seconds.decimalValue().signum()<0)
                throw new IllegalArgumentException("Balancing.spawn.lookbackSeconds muss eine nichtnegative Zahl sein.");
            long steps=seconds.decimalValue().multiply(BigDecimal.valueOf(Body.HZ)).min(BigDecimal.valueOf(Long.MAX_VALUE))
                    .setScale(0,RoundingMode.CEILING).longValueExact();
            return new Profile(steps);
        }
    }

    /** @param placement stable authored area @param blueprint corresponding animal definition */
    private record Ground(String placement,UUID blueprint) {
        /** @param slot relevant incarnation definition @return activation-local hunting ground identity */
        static Ground of(Population.Slot slot) { return new Ground(slot.placement(),slot.kind().blueprint()); }
    }

    /** Window used for this activation. */
    private final Profile profile;
    /** Most recent verified action by each character within each affected authored hunting area. */
    private final Map<Ground,Map<UUID,Long>> activity=new HashMap<>();

    /** @param profile authorized authored balance */
    public SpawnDemand(Profile profile) { this.profile=java.util.Objects.requireNonNull(profile); }

    /** @param slot original definition of the released target
     * @param hunter responsible character currently present in this activation
     * @param location the hunter's actual centre on the release step
     * @param step committed simulation step */
    public void record(Population.Slot slot,UUID hunter,Point location,long step) {
        if (profile.lookbackSteps()>0 && slot.dynamicRespawn() && slot.respawnMillis()>0
                && slot.huntingArea()!=null && slot.huntingArea().test(location))
            activity.computeIfAbsent(Ground.of(slot),ground->new HashMap<>()).put(hunter,step);
    }

    /** Discard verified activity when the level activation retires. */
    public void clear() { activity.clear(); }

    /** @param step committed simulation step for retention */
    public void expire(long step) {
        activity.values().removeIf(hunters->{
            hunters.values().removeIf(last->step-last>=profile.lookbackSteps());
            return hunters.isEmpty();
        });
    }

    /** @param slot definition that supplied the defeated incarnation
     * @param location current local positions of living characters
     * @param group current trusted group identity, or null for a solo hunter
     * @param step committed simulation step
     * @return delay in whole simulation steps */
    public long delay(Population.Slot slot,Function<UUID,Point> location,Function<UUID,UUID> group,long step) {
        var hunters=slot.dynamicRespawn()?activity.get(Ground.of(slot)):null;
        if (hunters==null || slot.huntingArea()==null) return delay(slot,1);
        var groups=new HashSet<UUID>();
        int solo=0;
        for (var entry:hunters.entrySet()) {
            if (step-entry.getValue()>=profile.lookbackSteps()) continue;
            var current=location.apply(entry.getKey());
            if (current==null || !slot.huntingArea().test(current)) continue;
            var team=group.apply(entry.getKey());
            if (team==null) solo++;
            else groups.add(team);
        }
        return delay(slot,Math.max(1L,(long)solo+groups.size()));
    }

    /** @param slot original delay and minimum @param units independent hunting units, at least one
     * @return shortened delay rounded up after division, respecting the configured floor */
    public static long delay(Population.Slot slot,long units) {
        return Math.max(Math.ceilDiv(slot.respawnMillis(),TurnPhase.STEP_MILLIS*units),
                Math.ceilDiv(slot.minRespawnMillis(),TurnPhase.STEP_MILLIS));
    }
}
