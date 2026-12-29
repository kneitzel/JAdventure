package de.jadventure.world.combat.model;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToIntFunction;
import org.jadv.protocol.terrain.Point;

/** Server-only contribution history for one enemy life and one attempt. */
public final class Participation {
    /** @param actor persistent hero, including the owner of a summon
     * @param circle first eligible circle, null for a helper outside the window
     * @param entered admission step
     * @param first first effective contribution
     * @param last latest effective contribution
     * @param amounts confirmed effective amounts by kind
     * @param died fell at least once
     * @param fled voluntary abandonment
     * @param proximity a reward right earned through the group and position at defeat */
    public record Record(UUID actor,UUID circle,long entered,long first,long last,Map<String,Long> amounts,
                         boolean died,boolean fled,boolean proximity) {
        /** Seal personal contributions even for externally assembled records. */
        public Record { amounts=Map.copyOf(amounts); }

        /** @param actor persistent hero, including the owner of a summon
         * @param circle first eligible circle, null for a helper outside the window
         * @param entered admission step
         * @param first first effective contribution
         * @param last latest effective contribution
         * @param amounts confirmed effective amounts by kind
         * @param died fell at least once
         * @param fled voluntary abandonment */
        public Record(UUID actor,UUID circle,long entered,long first,long last,Map<String,Long> amounts,
                      boolean died,boolean fled) {
            this(actor,circle,entered,first,last,amounts,died,fled,false);
        }

        /** @return whether the sealed record grants personal rewards */
        public boolean eligible() { return circle!=null && !fled && (first>=0 || proximity); }
    }

    /** @param incarnation exact body defeated in this attempt
     * @param blueprint authored NPC identity bound on spawn
     * @param lootTable authored table identity bound on spawn
     * @param level owning simulation's level key
     * @param position authoritative death position
     * @param defeatedAt final simulation step in the owning level
     * @param npcLevel fixed level drawn for the exact incarnation
     * @param baseExperience exact unrounded basis for this enemy
     * @param participantLevels levels of eligible participants at defeat, retaining the last known level for absent actors */
    public record ResidentDefeat(UUID incarnation,UUID blueprint,UUID lootTable,String level,Point position,long defeatedAt,
                                 int npcLevel,BigDecimal baseExperience,Map<UUID,Integer> participantLevels) {
        /** Validate authoritative defeat metadata and freeze levels for later booking. */
        public ResidentDefeat {
            java.util.Objects.requireNonNull(incarnation);
            java.util.Objects.requireNonNull(blueprint);
            java.util.Objects.requireNonNull(lootTable);
            if (level==null || level.isBlank() || position==null || !Double.isFinite(position.x()) || !Double.isFinite(position.y())
                    || defeatedAt<0 || npcLevel<1 || baseExperience==null || baseExperience.signum()<0)
                throw new IllegalArgumentException("Ungültiger gewöhnlicher Sieg.");
            participantLevels=Map.copyOf(participantLevels);
        }
    }

    /** @param attempt unique attempt
     * @param enemy stable placement
     * @param records sealed personal records
     * @param resident ordinary corpse and reward metadata, absent on legacy enemies */
    public record Victory(UUID attempt,String enemy,Map<UUID,Record> records,ResidentDefeat resident) {
        /** Prevent subsequent membership changes. */
        public Victory { records=Map.copyOf(records); }

        /** @param attempt unique attempt @param enemy legacy placement @param records sealed personal records */
        public Victory(UUID attempt,String enemy,Map<UUID,Record> records) { this(attempt,enemy,records,null); }
    }

    /** One person may have served multiple groups. */
    private static final class Entry {
        /** First observed step. */
        final long entered;
        /** Most recently observed circle, null after leaving or when solo. */
        UUID current;
        /** Circles with proven overlap and first overlapping step. */
        final Map<UUID,Long> memberships=new LinkedHashMap<>();
        /** Effective credit by role. */
        final Map<String,Long> amounts=new LinkedHashMap<>();
        /** First effective act. */
        long first=-1;
        /** Last effective act. */
        long last=-1;
        /** Last known level from an effective contribution. */
        int level=1;
        /** Death has no effect on eligibility. */
        boolean died;
        /** Voluntary departure disqualifies this attempt. */
        boolean fled;
        /** @param tick first appearance */
        Entry(long tick) { entered=tick; }
    }

    /** Server attempt id. */
    private final UUID attempt;
    /** @return current encounter identity */
    public UUID identity() { return attempt; }
    /** Explicit world boss rule. */
    private final boolean open;
    /** Verified attacks already queued for this protected target and attempt. */
    private final java.util.Set<UUID> reported=new java.util.HashSet<>();

    /** Keep witness evidence independent of earlier help or unobserved damage.
     * @param actor identified attacker
     * @param witnesses number of identifying observers
     * @return true for the first witnessed attack by this actor */
    public boolean reportAttack(UUID actor,int witnesses) {
        return witnesses>0 && reported.add(actor);
    }

    /** Voluntary departures before the first recorded contribution or membership. */
    private final java.util.Set<UUID> departed=new java.util.HashSet<>();

    /** First effective hostility. */
    private long started=-1;
    /** Admitted circles and their first effective hostile act. */
    private final Map<UUID,Long> admitted=new LinkedHashMap<>();
    /** One record per persistent identity. */
    private final Map<UUID,Entry> entries=new LinkedHashMap<>();

    /** @param attempt fresh id
     * @param open explicitly admit late attacks */
    public Participation(UUID attempt,boolean open) {
        this.attempt=attempt;
        this.open=open;
    }

    /** @param tick event step
     * @param actor resident or ally
     * @param group actual social identity at this step, null when solo */
    public void member(long tick,UUID actor,UUID group) {
        var entry=entries.computeIfAbsent(actor,k->new Entry(tick));
        entry.fled|=departed.remove(actor);
        entry.current=group;
        if (group!=null && admitted.containsKey(group)) entry.memberships.putIfAbsent(group,tick);
    }

    /** @param tick authoritative simulation time
     * @param actor responsible character
     * @param group current team
     * @param kind successful operation
     * @param effective confirmed value, excluding overheal
     * @param hostile may establish a circle */
    public void credit(long tick,UUID actor,UUID group,String kind,long effective,boolean hostile) {
        if (effective<=0 || actor==null) return;
        member(tick,actor,group);
        var entry=entries.get(actor);
        if (entry.fled) return;
        if (entry.first<0) entry.first=tick;
        entry.last=tick;
        entry.amounts.merge(kind,effective,Math::addExact);
        if (hostile) {
            if (started<0) started=tick;
            if (open || tick-started<20) {
                UUID circle=group==null?actor:group;
                if (admitted.putIfAbsent(circle,tick)==null && group!=null)
                    for (var member:entries.values()) if (group.equals(member.current))
                        member.memberships.putIfAbsent(circle,tick);
                entry.memberships.putIfAbsent(circle,tick);
            }
        }
    }

    /** @param actor possibly associated participant @param group current group
     * @return whether the figure has already contributed or can use a currently admitted circle */
    public boolean associated(UUID actor,UUID group) {
        return involved(actor) || group!=null && admitted.containsKey(group);
    }

    /** @param actor known contributor @param level current positive character level */
    public void level(UUID actor,int level) {
        var entry=entries.get(actor);
        if (entry!=null && entry.first>=0) entry.level=Math.max(1,level);
    }

    /** @param records sealed personal records, including any authorized proximity rights
     * @param current current personal level, or zero when absent
     * @return one level per eligible recipient */
    public Map<UUID,Integer> eligibleLevels(Map<UUID,Record> records,ToIntFunction<UUID> current) {
        var result=new LinkedHashMap<UUID,Integer>();
        records.forEach((id,record)->{
            if (!record.eligible()) return;
            int level=current.applyAsInt(id);
            var entry=entries.get(id);
            result.put(id,level>0?level:entry==null?1:entry.level);
        });
        return result;
    }

    /** @param actor deceased contributor */
    public void death(UUID actor) {
        var entry=entries.get(actor);
        if (entry!=null) entry.died=true;
    }

    /** @param actor voluntary departure only */
    public void abandon(UUID actor) {
        var entry=entries.get(actor);
        if (entry==null) departed.add(actor);
        else entry.fled=true;
    }

    /** @param entry membership history
     * @return earliest overlap with an entitlement, stable UUID on ties */
    private UUID circle(Entry entry) {
        UUID best=null;
        long first=Long.MAX_VALUE;
        for (var pair:entry.memberships.entrySet()) {
            var admittedAt=admitted.get(pair.getKey());
            if (admittedAt==null) continue;
            long time=Math.max(pair.getValue(),admittedAt);
            if (best==null || time<first || time==first && pair.getKey().compareTo(best)<0) {
                first=time;
                best=pair.getKey();
            }
        }
        return best;
    }

    /** @param tick current server step
     * @param actor observing character
     * @return current lock indication with no group or preference disclosure */
    public boolean locked(long tick,UUID actor) {
        var entry=entries.get(actor);
        return departed.contains(actor) || entry!=null && entry.fled || !open && started>=0 && tick-started>=20 && (entry==null || circle(entry)==null);
    }

    /** @param actor potential beneficiary of effective support
     * @return whether the character is involved */
    public boolean involved(UUID actor) { return actor!=null && entries.containsKey(actor) && entries.get(actor).first>=0; }

    /** Evaluate eligibility with the same rule used at settlement.
     * @param actor verified observer
     * @return whether the observer already earned a share in this attempt
     */
    public boolean eligible(UUID actor) {
        var entry=entries.get(actor);
        return entry!=null && entry.first>=0 && !entry.fled && circle(entry)!=null;
    }

    /** @param enemy placement
     * @return immutable result at a contribution-only victory */
    public Victory finish(String enemy) { return new Victory(attempt,enemy,records(0,Map.of())); }

    /** Seal effective history and supplement it with current members of admitted groups.
     * @param tick death step
     * @param nearby living connected visitors whose positions qualify, keyed by hero with the current group as value
     * @return distinct immutable personal records for settlement */
    public Map<UUID,Record> records(long tick,Map<UUID,UUID> nearby) {
        var result=new LinkedHashMap<UUID,Record>();
        entries.forEach((id,e)->result.put(id,new Record(id,circle(e),e.entered,e.first,e.last,e.amounts,e.died,e.fled)));
        for (var candidate:nearby.entrySet()) {
            UUID id=candidate.getKey(),group=candidate.getValue();
            if (!admitted.containsKey(group) || departed.contains(id)) continue;
            var known=result.get(id);
            if (known!=null && (known.fled() || known.eligible())) continue;
            var granted=known==null?new Record(id,group,tick,-1,-1,Map.of(),false,false,true)
                    :new Record(id,group,known.entered(),known.first(),known.last(),known.amounts(),known.died(),false,true);
            result.put(id,granted);
        }
        return Map.copyOf(result);
    }
}
