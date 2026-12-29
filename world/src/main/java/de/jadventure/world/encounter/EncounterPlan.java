package de.jadventure.world.encounter;

import de.jadventure.world.encounter.model.Population;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;

/**
 * Checked settings for an encounter in one simulation.
 * @param id stable definition identity
 * @param scope configured access restriction
 * @param area closed encounter area, required for area scope
 * @param reset recovery strategy after a failed attempt
 * @param rescueSteps logical steps during which an unsecured fight can still finish
 * @param preparationSteps logical steps before the next fight can start
 * @param draws whether recreation keeps the realized properties within the instance
 * @param anchor placed main opponent whose defeat decides the fight
 * @param participants additional placed actors reset with the anchor
 * @param summonReward confirmed participation policy for attempt-owned helpers
 * @param summons finite set of generated bodies and their resources
 */
public record EncounterPlan(UUID id,Scope scope,Region area,Reset reset,int rescueSteps,int preparationSteps,
                            Draws draws,Slot anchor,List<Slot> participants,SummonReward summonReward,List<Summon> summons) {
    /**
     * Validate the policy and each placement identity before attaching live bodies.
     * @throws IllegalArgumentException on a missing area, negative interval or repeated slot
     * @throws NullPointerException on missing required definition values
     */
    public EncounterPlan {
        Objects.requireNonNull(id);
        Objects.requireNonNull(scope);
        Objects.requireNonNull(reset);
        Objects.requireNonNull(draws);
        Objects.requireNonNull(anchor);
        Objects.requireNonNull(summonReward);
        participants=List.copyOf(participants);
        summons=List.copyOf(summons);
        if (scope==Scope.AREA_WHILE_ACTIVE && area==null || rescueSteps<0 || preparationSteps<0)
            throw new IllegalArgumentException("Ungültiger Begegnungsbereich oder Zeitraum");
        var slots=new HashSet<>(participants);
        if (slots.size()!=participants.size() || slots.contains(anchor))
            throw new IllegalArgumentException("Begegnungsplatz doppelt belegt");
        slots.add(anchor);
        var graph=new HashMap<String,Summon>();
        if (summons.size()>32 || summons.stream().mapToInt(summon->summon.obstacles.size()).sum()>32
                || summons.stream().mapToInt(summon->summon.pulses.size()).sum()>32)
            throw new IllegalArgumentException("Zu viele Ressourcen des Begegnungsversuchs");
        for (var summon:summons) {
            if (graph.putIfAbsent(summon.key,summon)!=null
                    || !slots.add(new Slot(summon.placement.placement(),summon.placement.slot())))
                throw new IllegalArgumentException("Beschwörung doppelt belegt: "+summon.key);
        }
        for (var summon:summons) {
            var chain=new HashSet<String>();
            for (var current=summon; current!=null && current.parent!=null; current=graph.get(current.parent)) {
                if (!chain.add(current.key) || !graph.containsKey(current.parent))
                    throw new IllegalArgumentException("Ungültiger Elternbezug für Beschwörung: "+summon.key);
            }
        }
    }

    /** @param id stable definition @param scope access restriction @param area optional closed area
     * @param reset failure strategy @param rescueSteps rescue window @param preparationSteps inactive interval
     * @param draws recreation draw policy @param anchor main placed body @param participants additional fixed bodies */
    public EncounterPlan(UUID id,Scope scope,Region area,Reset reset,int rescueSteps,int preparationSteps,
                         Draws draws,Slot anchor,List<Slot> participants) {
        this(id,scope,area,reset,rescueSteps,preparationSteps,draws,anchor,participants,SummonReward.NONE,List.of());
    }

    /** Access scope while the attempt is active. */
    public enum Scope {
        /** Unrestricted by the encounter. */
        OPEN,
        /** Only entries into the configured closed region are restricted. */
        AREA_WHILE_ACTIVE,
        /** Entry to the instance is restricted. */
        INSTANCE_WHILE_ACTIVE
    }

    /** Treatment of configured participants after unsuccessful combat. */
    public enum Reset {
        /** Retain the bodies and use their ordinary homeward movement. */
        RETURN_HOME,
        /** Restore the existing bodies and their state. */
        RESET_STATE,
        /** Replace the configured bodies with fresh incarnations. */
        RECREATE
    }

    /** Lifetime of draws used by recreated participants. */
    public enum Draws {
        /** Keep realized properties for the current run. */
        WITHIN_RUN,
        /** Take fresh draws on recreation. */
        NEVER
    }

    /** Contribution handling for generated bodies, separate from their defeat. */
    public enum SummonReward {
        /** No derived boss contribution from the summoned body. */
        NONE,
        /** Confirmed aid against a summon can contribute to the existing boss victory. */
        BUDGETED
    }

    /** @param key stable key scoped to this plan @param parent originating summon key, absent for the anchor
     * @param delaySteps delay following the actual appearance of the source
     * @param placement checked finite position and single allowed level
     * @param obstacles temporary collision volumes @param pulses finite area effects using the live body's paid combat values */
    public record Summon(String key,String parent,int delaySteps,Population.Slot placement,List<Obstacle> obstacles,
                         List<Pulse> pulses) {
        /** Make the projection immutable and reject unbounded or independently persistent resources. */
        public Summon {
            Objects.requireNonNull(placement);
            obstacles=List.copyOf(obstacles);
            pulses=List.copyOf(pulses);
            if (key==null || key.isBlank() || parent!=null && parent.isBlank() || delaySteps<0
                    || placement.kind().protectedBody() || placement.levels().size()!=1 || placement.respawnMillis()!=0
                    || obstacles.size()>4 || pulses.size()>4)
                throw new IllegalArgumentException("Ungültige Beschwörung: "+key);
            for (var obstacle:obstacles) if (!"rock".equals(obstacle.kind()) || !(obstacle.radius()>0 && obstacle.radius()<=4)
                    || !Double.isFinite(obstacle.x()) || !Double.isFinite(obstacle.y()))
                throw new IllegalArgumentException("Ungültiges vorübergehendes Begegnungshindernis");
        }
    }

    /** @param point authoritative effect centre @param radius effect radius in metres
     * @param periodSteps interval between pulses @param count maximum number of pulses */
    public record Pulse(Point point,double radius,int periodSteps,int count) {
        /** Reject unsafe geometry and schedules that could generate unbounded combat. */
        public Pulse {
            Objects.requireNonNull(point);
            if (!Double.isFinite(point.x()) || !Double.isFinite(point.y()) || !(radius>0 && radius<=8)
                    || periodSteps<20 || count<1 || count>8)
                throw new IllegalArgumentException("Ungültiger Begegnungsflächeneffekt");
        }
    }

    /** @param placement stable level-local placement name @param slot zero-based index of the body slot */
    public record Slot(String placement,int slot) {
        /** @throws IllegalArgumentException on an empty placement name or negative index */
        public Slot {
            if (placement==null || placement.isBlank() || slot<0)
                throw new IllegalArgumentException("Ungültiger Begegnungsplatz");
        }
    }

    /** Collision and containment of the configured closed area. */
    public interface Region {
        /** @param point local position @return whether the point is in the area or on its boundary */
        boolean contains(Point point);

        /** @param from initial center @param to final center @param radius moving footprint
         * @return whether the swept footprint touches the closed area */
        boolean crosses(Point from,Point to,double radius);
    }
}
