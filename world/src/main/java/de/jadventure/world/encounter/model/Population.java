package de.jadventure.world.encounter.model;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;
import org.jadv.protocol.terrain.Point;

/** Definitions and privileged observations of an authored level's inhabitants. */
public final class Population {
    /** Registered ordinary resident behavior, chosen from checked authoring data. */
    public enum Behavior {
        /** Ambient roaming, acquiring targets under the declared policy and ordinary melee pursuit. */
        ROAM_MELEE;

        /** @param key authoring key @return registered behavior, or null if unsupported */
        public static Behavior find(String key) {
            for (var behavior:values()) if (behavior.name().equals(key)) return behavior;
            return null;
        }
    }

    /** A placement's initial target acquisition policy. */
    public enum Aggression {
        /** Wait for a hostile effect. */ PASSIVE,
        /** Respond to a confirmed attack. */ RETALIATE,
        /** Select a visible target inside the acquisition radius. */ PROXIMITY
    }

    /** A level and its relative frequency.
     * @param level fixed level of a particular incarnation
     * @param weight positive relative frequency */
    public record LevelWeight(int level,int weight) {
        /** Validate the draw input. */
        public LevelWeight {
            if (level<1 || weight<1) throw new IllegalArgumentException("Ungültige NPC-Stufenwahl.");
        }
    }

    /** Geometric boundary of a confined roaming placement. */
    @FunctionalInterface
    public interface Range {
        /** @param from initial centre
         * @param to final centre
         * @param radius moving footprint in metres
         * @return whether the full sweep stays inside this area */
        boolean permits(Point from,Point to,double radius);
    }

    /** @param lootTable effectively resolved authored table for the spawned incarnation
     * @param experiencePerLevel unrounded experience basis for each drawn NPC level
     * @param partyRadius largest direct distance for a reward right through group proximity, null for contribution only */
    public record Reward(UUID lootTable,BigDecimal experiencePerLevel,Double partyRadius) {
        /** Validate the bound table and nonnegative basis. */
        public Reward {
            Objects.requireNonNull(lootTable);
            if (experiencePerLevel==null || experiencePerLevel.signum()<0)
                throw new IllegalArgumentException("Ungültiger Beutewert.");
            if (partyRadius!=null && (!Double.isFinite(partyRadius) || partyRadius<0))
                throw new IllegalArgumentException("Ungültige Gruppenreichweite für Beute.");
            experiencePerLevel=experiencePerLevel.stripTrailingZeros();
        }

        /** @param lootTable effectively resolved authored table for the spawned incarnation
         * @param experiencePerLevel unrounded experience basis for each drawn NPC level */
        public Reward(UUID lootTable,BigDecimal experiencePerLevel) { this(lootTable,experiencePerLevel,null); }

        /** @param level fixed NPC level of the defeated incarnation @return exact experience basis */
        public BigDecimal experience(int level) { return experiencePerLevel.multiply(BigDecimal.valueOf(level)); }
    }

    /**
     * @param blueprint durable authored definition UUID
     * @param name displayed name
     * @param role semantic position, such as merchant or cook, empty for an unassigned role
     * @param species stable and non-localized appearance family
     * @param protectedBody whether the resident is immune to hostile actions
     * @param footprint collision radius in metres
     * @param aggression initial acquisition policy
     * @param roam normal movement radius about the home
     * @param chase maximum pursuit radius about the home
     * @param aggroRange initial acquisition radius in metres
     * @param attackRange melee reach in metres beyond the bodies' radii
     * @param standardArtwork whether the checked blueprint authorizes the bundled species model
     * @param behavior registered ordinary action family
     * @param helpers maximum number of nearby allies to notify directly
     * @param callRadius maximum distance to a notified ally in metres
     * @param reward captured ordinary reward binding, absent for placements without a table
     * @param budget confirmed assessments from the same calculation as the live combat stats
     * @param combat validated combat projection for each possible level, empty on old profiles or protected services
     */
    public record Kind(UUID blueprint,String name,String role,String species,boolean protectedBody,double footprint,
                       Aggression aggression,double roam,double chase,double aggroRange,double attackRange,
                       boolean standardArtwork,Behavior behavior,int helpers,double callRadius,Reward reward,
                       Map<Integer,NpcBudget.Stats> combat,Map<Integer,NpcBudget.Assessment> budget) {
        /** Reject invalid movement and role data before preparing an activation. */
        public Kind {
            Objects.requireNonNull(blueprint);
            Objects.requireNonNull(role);
            Objects.requireNonNull(aggression);
            Objects.requireNonNull(behavior);
            combat=Map.copyOf(combat);
            budget=Map.copyOf(budget);
            if (!budget.isEmpty() && !combat.keySet().equals(budget.keySet()))
                throw new IllegalArgumentException("Unvollständige Gegnerbudgetbewertung.");
            if (name.isBlank() || species.isBlank() || !Double.isFinite(footprint+roam+chase+aggroRange+attackRange)
                    || footprint<=0 || footprint>64 || roam<0 || chase<0 || aggroRange<0 || attackRange<0
                    || helpers<0 || !Double.isFinite(callRadius) || callRadius<0
                    || protectedBody && (aggression!=Aggression.PASSIVE || reward!=null || !combat.isEmpty())
                    || combat.keySet().stream().anyMatch(level->level<1))
                throw new IllegalArgumentException("Ungültiger NPC-Typ.");
        }

        /** Creates a resident type with direct stats and without an authored budget. */
        public Kind(UUID blueprint,String name,String role,String species,boolean protectedBody,double footprint,
                    Aggression aggression,double roam,double chase,double aggroRange,double attackRange,
                    boolean standardArtwork,Behavior behavior,int helpers,double callRadius,Reward reward,
                    Map<Integer,NpcBudget.Stats> combat) {
            this(blueprint,name,role,species,protectedBody,footprint,aggression,roam,chase,aggroRange,attackRange,
                    standardArtwork,behavior,helpers,callRadius,reward,combat,Map.of());
        }

        /** @param blueprint durable definition identifier @param name displayed name @param role declared role
         * @param species stable species @param protectedBody whether hostile actions are refused
         * @param footprint collision radius in metres @param aggression initial acquisition policy
         * @param roam normal movement radius @param chase maximum pursuit radius from home
         * @param aggroRange initial acquisition radius in metres @param attackRange melee reach
         * @param standardArtwork whether approved bundled artwork applies @param behavior registered ordinary action family
         * @param helpers maximum directly recruited allies @param callRadius maximum notification radius
         * @param reward captured ordinary reward binding, absent for placements without a table */
        public Kind(UUID blueprint,String name,String role,String species,boolean protectedBody,double footprint,
                    Aggression aggression,double roam,double chase,double aggroRange,double attackRange,
                    boolean standardArtwork,Behavior behavior,int helpers,double callRadius,Reward reward) {
            this(blueprint,name,role,species,protectedBody,footprint,aggression,roam,chase,aggroRange,attackRange,
                    standardArtwork,behavior,helpers,callRadius,reward,Map.of());
        }

        /** @param blueprint durable definition identifier
         * @param name displayed name
         * @param role declared role
         * @param species stable species
         * @param protectedBody whether hostile actions are refused
         * @param footprint collision radius in metres
         * @param aggression initial acquisition policy
         * @param roam normal movement radius
         * @param chase maximum pursuit radius from home
         * @param aggroRange initial acquisition radius in metres
         * @param attackRange melee reach
         * @param standardArtwork whether approved bundled artwork applies
         * @param behavior registered ordinary action family
         * @param helpers maximum directly recruited allies
         * @param callRadius maximum notification radius */
        public Kind(UUID blueprint,String name,String role,String species,boolean protectedBody,double footprint,
                    Aggression aggression,double roam,double chase,double aggroRange,double attackRange,
                    boolean standardArtwork,Behavior behavior,int helpers,double callRadius) {
            this(blueprint,name,role,species,protectedBody,footprint,aggression,roam,chase,aggroRange,attackRange,
                    standardArtwork,behavior,helpers,callRadius,null);
        }

        /** @param blueprint durable definition identifier
         * @param name displayed name
         * @param role declared role
         * @param species stable species
         * @param protectedBody whether hostile actions are refused
         * @param footprint collision radius in metres
         * @param aggression initial acquisition policy
         * @param roam normal movement radius
         * @param chase maximum pursuit radius
         * @param aggroRange initial acquisition radius
         * @param attackRange melee reach
         * @param standardArtwork whether approved bundled artwork applies */
        public Kind(UUID blueprint,String name,String role,String species,boolean protectedBody,double footprint,
                    Aggression aggression,double roam,double chase,double aggroRange,double attackRange,
                    boolean standardArtwork) {
            this(blueprint,name,role,species,protectedBody,footprint,aggression,roam,chase,aggroRange,attackRange,
                    standardArtwork,Behavior.ROAM_MELEE,0,0);
        }

        /** @param blueprint durable definition identifier
         * @param name displayed name
         * @param role declared role
         * @param species stable species
         * @param protectedBody whether hostile actions are refused
         * @param footprint collision radius in metres
         * @param aggression initial acquisition policy
         * @param roam normal movement radius
         * @param chase maximum pursuit radius
         * @param aggroRange initial acquisition radius
         * @param attackRange melee reach */
        public Kind(UUID blueprint,String name,String role,String species,boolean protectedBody,double footprint,
                    Aggression aggression,double roam,double chase,double aggroRange,double attackRange) {
            this(blueprint,name,role,species,protectedBody,footprint,aggression,roam,chase,aggroRange,attackRange,false);
        }
    }

    /**
     * @param placement stable authored placement within its level
     * @param slot zero-based occurrence of the placement
     * @param kind resolved NPC definition
     * @param home checked point for this occurrence
     * @param facing authored heading, or null
     * @param spacing minimum distance to other homes in this placement
     * @param levels candidate levels in their declared order
     * @param respawnMillis base time from defeat, zero for no ordinary respawn
     * @param minRespawnMillis configured lower bound of a demand-driven deadline
     * @param dynamicRespawn whether verified hunting may advance this deadline
     * @param confinement ordinary roaming boundary, or null
     * @param huntingArea membership of the authored hunting ground, independent of confinement
     */
    public record Slot(String placement,int slot,Kind kind,Point home,Double facing,double spacing,List<LevelWeight> levels,
                       long respawnMillis,long minRespawnMillis,boolean dynamicRespawn,Range confinement,
                       Predicate<Point> huntingArea) {
        /** Freeze weighted options and validate the instance-independent values. */
        public Slot {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(home);
            levels=List.copyOf(levels);
            if (placement.isBlank() || slot<0 || !Double.isFinite(home.x()) || !Double.isFinite(home.y())
                    || facing!=null && (!Double.isFinite(facing) || facing<0 || facing>=360)
                    || !(spacing>=0) || !Double.isFinite(spacing) || levels.isEmpty()
                    || respawnMillis<0 || minRespawnMillis<0 || minRespawnMillis>respawnMillis
                    || !kind.combat().isEmpty() && levels.stream().anyMatch(level->!kind.combat().containsKey(level.level())))
                throw new IllegalArgumentException("Ungültiger NPC-Platz.");
        }

        /** @param placement stable authored placement within its level
         * @param slot occurrence within the placement
         * @param kind resolved NPC definition
         * @param home checked spawn point
         * @param facing authored heading, or null
         * @param spacing minimum distance to other homes
         * @param levels candidate levels and weights
         * @param respawnMillis base wait in milliseconds
         * @param minRespawnMillis configured minimum wait in milliseconds
         * @param dynamicRespawn whether verified hunting may advance this deadline
         * @param confinement optional ordinary roaming boundary */
        public Slot(String placement,int slot,Kind kind,Point home,Double facing,double spacing,List<LevelWeight> levels,
                    long respawnMillis,long minRespawnMillis,boolean dynamicRespawn,Range confinement) {
            this(placement,slot,kind,home,facing,spacing,levels,respawnMillis,minRespawnMillis,dynamicRespawn,confinement,
                    confinement==null?null:point->confinement.permits(point,point,0));
        }

        /** @param source activation-local level draw
         * @return one level retained for the whole incarnation */
        public int draw(RandomGenerator source) {
            if (levels.size()==1) return levels.getFirst().level();
            long total=levels.stream().mapToLong(LevelWeight::weight).sum();
            long choice=source.nextLong(total);
            for (var option:levels) {
                if (choice<option.weight()) return option.level();
                choice-=option.weight();
            }
            throw new IllegalStateException("Ungültige NPC-Stufenwahl.");
        }
    }

    /**
     * @param placement durable level-local placement
     * @param slot occurrence within that placement
     * @param incarnation exact live or defeated body identifier
     * @param blueprint authored definition UUID
     * @param name public label
     * @param role semantic position
     * @param species appearance family
     * @param protectedBody whether hostile actions are refused
     * @param level fixed level of this incarnation
     * @param home authored home
     * @param position actual current centre
     * @param footprint body radius in metres
     * @param life current health in thousandths
     * @param alive whether the incarnation is alive
     */
    public record Resident(String placement,int slot,UUID incarnation,UUID blueprint,String name,String role,String species,
                           boolean protectedBody,int level,Point home,Point position,double footprint,int life,boolean alive) {}

    /** Types only. */
    private Population() {}
}
