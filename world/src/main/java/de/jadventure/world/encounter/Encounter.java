package de.jadventure.world.encounter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** One in-memory attempt for a placed enemy, independent of contribution and reward records. */
@lombok.RequiredArgsConstructor
public final class Encounter {
    /** Attempt disposition. */
    public enum Status {
        /** Available for engagement. */
        READY,
        /** Fight in progress. */
        ACTIVE,
        /** Encounter defeated. */
        WON,
        /** Encounter reset. */
        RESET,
        /** Access has reopened while the configured participants prepare. */
        PREPARING
    }

    /** @param percent inclusive health threshold
     * @param mandatory run when a large hit also crosses a later phase */
    public record Gate(int percent,boolean mandatory) {}

    /** @param lock include all residents and close the level during the attempt
     * @param grace recovery steps before an unsuccessful reset
     * @param gates descending trigger thresholds */
    public record Definition(boolean lock,int grace,List<Gate> gates) {
        /** Require unambiguous threshold ordering. */
        public Definition {
            gates=List.copyOf(gates);
            if (grace<0) throw new IllegalArgumentException("Ungültige Rettungsfrist");
            int prior=100;
            for (var gate:gates) {
                if (gate.percent>=prior || gate.percent<1) throw new IllegalArgumentException("Ungültige Phasenfolge");
                prior=gate.percent;
            }
        }
    }

    /** Decision valid only for this simulation. */
    private final Definition definition;
    /** Eligible occupants, not necessarily contributors. */
    private final Set<UUID> members=new LinkedHashSet<>();
    /** Attempt identity survives takeover of a connection. */
    private UUID id;
    /** Current disposition. */
    private Status status=Status.READY;
    /** Number of thresholds already crossed, retained even if the boss heals. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC) @lombok.experimental.Accessors(fluent=true)
    private int phase;
    /** First tick without a capable participant. */
    private long empty=-1;

    /** First step at which a completed preparation may admit a new attempt. */
    private long readyAt;

    /** @param first verified attacker
     * @param present eligible residents
     * @return true only on initial release */
    public boolean attack(UUID first,Set<UUID> present) {
        if (!present.contains(first)) return false;
        if (status==Status.ACTIVE) {
            if (!locked()) members.add(first);
            return false;
        }
        if (status!=Status.READY && status!=Status.RESET) return false;
        id=UUID.randomUUID();
        status=Status.ACTIVE;
        phase=0;
        empty=-1;
        members.clear();
        if (definition.lock) members.addAll(present);
        members.add(first);
        return true;
    }

    /** Count effective support only in the current open encounter.
     * @param actor assisting character
     * @param attempt credited encounter */
    public void support(UUID actor,UUID attempt) {
        if (status==Status.ACTIVE && !locked() && id.equals(attempt)) members.add(actor);
    }

    /** @return original identity or null before activation */
    public UUID id() { return id; }

    /** @return current disposition */
    public Status status() { return status; }

    /** @return active admission lock */
    public boolean locked() { return definition.lock && status==Status.ACTIVE; }

    /** @param actor participant @return whether the exact figure belongs to the attempt */
    public boolean includes(UUID actor) { return members.contains(actor); }

    /** @return current roster separate from effective contributions */
    public Set<UUID> members() { return Set.copyOf(members); }

    /** @param step current step
     * @param life post-settlement health
     * @param maximum max health
     * @param capable participants able to continue
     * @return exactly the actions required by this transition */
    public List<Integer> decide(long step,int life,int maximum,Set<UUID> capable) {
        if (status!=Status.ACTIVE) return List.of();
        if (life<=0 || members.stream().anyMatch(capable::contains)) empty=-1;
        else {
            if (empty<0) empty=step;
            if (step-empty>=definition.grace) {
                abort();
                return List.of();
            }
        }
        int start=phase;
        var gates=definition.gates;
        while (phase<gates.size() && (long)life*100<=(long)maximum*gates.get(phase).percent) phase++;
        var result=new ArrayList<Integer>();
        for (int i=start;i<phase;i++) if (life>0 && i==phase-1 || gates.get(i).mandatory) result.add(i+1);
        if (life<=0) status=Status.WON;
        return List.copyOf(result);
    }

    /** Administrative abort never awards a win. */
    public void abort() {
        if (status!=Status.ACTIVE) return;
        status=Status.RESET;
        members.clear();
        phase=0;
        empty=-1;
    }

    /** @param step first preparation step @param duration required inactive interval */
    public void prepare(long step,int duration) {
        if (status!=Status.RESET) throw new IllegalStateException("Begegnung wurde nicht abgebrochen");
        status=Status.PREPARING;
        readyAt=step+duration;
    }

    /** @param step current step @return whether all remaining preparation is physical */
    public boolean elapsed(long step) { return status==Status.PREPARING && step>=readyAt; }

    /** Clear the attempt key once a prepared or regularly replaced opponent is available. */
    public void ready() {
        status=Status.READY;
        members.clear();
        id=null;
        phase=0;
        empty=-1;
    }

    /** Restore a previously confirmed durable victory without executing encounter actions. */
    public void restoredVictory() {
        if (status!=Status.READY) throw new IllegalStateException("Begegnung wurde bereits gestartet");
        status=Status.WON;
    }
}
