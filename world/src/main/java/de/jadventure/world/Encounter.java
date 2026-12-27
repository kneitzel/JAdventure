package de.jadventure.world;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** One in-memory attempt for a placed enemy, independent of contribution and reward records. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Encounter {
    /** Attempt disposition. */
    enum Status {
        /** Available for engagement. */
        READY,
        /** Fight in progress. */
        ACTIVE,
        /** Encounter defeated. */
        WON,
        /** Encounter reset. */
        RESET
    }

    /** @param percent inclusive health threshold
     * @param mandatory run when a large hit also crosses a later phase */
    record Gate(int percent,boolean mandatory) {}

    /** @param lock include all residents and close the level during the attempt
     * @param grace recovery steps before an unsuccessful reset
     * @param gates descending trigger thresholds */
    record Definition(boolean lock,int grace,List<Gate> gates) {
        /** Require unambiguous threshold ordering. */
        Definition {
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
    @lombok.Getter(lombok.AccessLevel.PACKAGE) @lombok.experimental.Accessors(fluent=true)
    private int phase;
    /** First tick without a capable participant. */
    private long empty=-1;

    /** @param first verified attacker
     * @param present eligible residents
     * @return true only on initial release */
    boolean attack(UUID first,Set<UUID> present) {
        if (!present.contains(first) || status==Status.WON) return false;
        if (status==Status.ACTIVE) {
            if (!locked()) members.add(first);
            return false;
        }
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
    void support(UUID actor,UUID attempt) {
        if (status==Status.ACTIVE && !locked() && id.equals(attempt)) members.add(actor);
    }

    /** @return original identity or null before activation */
    UUID id() { return id; }

    /** @return current disposition */
    Status status() { return status; }

    /** @return active admission lock */
    boolean locked() { return definition.lock && status==Status.ACTIVE; }

    /** @return current roster separate from effective contributions */
    Set<UUID> members() { return Set.copyOf(members); }

    /** @param step current step
     * @param life post-settlement health
     * @param maximum max health
     * @param capable participants able to continue
     * @return exactly the actions required by this transition */
    List<Integer> decide(long step,int life,int maximum,Set<UUID> capable) {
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
    void abort() {
        if (status!=Status.ACTIVE) return;
        status=Status.RESET;
        members.clear();
        phase=0;
        empty=-1;
    }
}
