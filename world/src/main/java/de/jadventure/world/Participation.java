package de.jadventure.world;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Server-only contribution history for one enemy life and one attempt. */
public final class Participation {
    /** @param actor persistent hero, including the owner of a summon
     * @param circle first eligible circle, null for a helper outside the window
     * @param entered admission step
     * @param first first effective contribution
     * @param last latest effective contribution
     * @param amounts confirmed effective amounts by kind
     * @param died fell at least once
     * @param fled voluntary abandonment */
    public record Record(UUID actor,UUID circle,long entered,long first,long last,Map<String,Long> amounts,
                         boolean died,boolean fled) {
        /** Seal personal contributions even for externally assembled records. */
        public Record { amounts=Map.copyOf(amounts); }
        /** @return default eligibility for rewards */
        public boolean eligible() { return circle!=null && first>=0 && !fled; }
    }

    /** @param attempt unique attempt
     * @param enemy stable placement
     * @param records sealed personal records */
    public record Victory(UUID attempt,String enemy,Map<UUID,Record> records) {
        /** Prevent subsequent membership changes. */
        public Victory { records=Map.copyOf(records); }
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
    UUID identity() { return attempt; }
    /** Explicit world boss rule. */
    private final boolean open;
    /** Verified attacks already queued for this protected target and attempt. */
    private final java.util.Set<UUID> reported=new java.util.HashSet<>();

    /** Keep witness evidence independent of earlier help or unobserved damage.
     * @param actor identified attacker
     * @param witnesses number of identifying observers
     * @return true for the first witnessed attack by this actor */
    boolean reportAttack(UUID actor,int witnesses) {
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
    boolean eligible(UUID actor) {
        var entry=entries.get(actor);
        return entry!=null && entry.first>=0 && !entry.fled && circle(entry)!=null;
    }

    /** @param enemy placement
     * @return immutable result at victory */
    public Victory finish(String enemy) {
        var result=new LinkedHashMap<UUID,Record>();
        entries.forEach((id,e)->result.put(id,new Record(id,circle(e),e.entered,e.first,e.last,
                Map.copyOf(e.amounts),e.died,e.fled)));
        return new Victory(attempt,enemy,result);
    }
}
