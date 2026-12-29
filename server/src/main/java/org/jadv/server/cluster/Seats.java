package org.jadv.server.cluster;

import java.util.HashMap;
import java.util.Map;
import org.jadv.server.travel.Passages;

/** Short-lived activation-local reservations. Expired requests cannot be replayed after eviction. */
@lombok.NoArgsConstructor
public final class Seats {
    /** Keep both accepted and refused results, bounded independently of player capacity. */
    private final Map<String,Decision> results=new HashMap<>();
    /** Original input and answer for an idempotent retry.
     * @param command immutable call
     * @param accepted original decision for retries
     * @param consumed converted into a live visit */
    private record Decision(Placement.Request command,boolean accepted,boolean consumed) {}

    /** Count only unexpired occupied seats.
     * @param now current UTC millisecond
     * @return reserved places */
    public int size(long now) {
        results.values().removeIf(d->d.command.until()<=now);
        return (int)results.values().stream().filter(d->d.accepted && !d.consumed).count();
    }

    /** Prove this public listener owns the internal reservation. No credential grants a visit here.
     * @param challenge public key from the source
     * @param now current UTC millisecond
     * @return secret answer for the source
     * @throws SecurityException on an unknown, consumed or expired seat */
    public String answer(String challenge,long now) {
        var decision=results.get(challenge);
        if (decision==null || !decision.accepted || decision.consumed || decision.command.until()<=now)
            throw new SecurityException("Platz nicht verfügbar.");
        return decision.command.operation().toString();
    }

    /** Require the same unexpired reservation that was recorded at departure.
     * @param trip pending receipt
     * @param now current UTC millisecond
     * @return whether the place is still held */
    public boolean reserved(Passages.Pending trip,long now) {
        var decision=results.get(Passages.challenge(trip.seat()));
        return decision!=null && decision.accepted && !decision.consumed && decision.command.target().equals(trip.owner())
                && decision.command.until()==trip.until() && trip.until()>now;
    }

    /** Remove the place only after the target has won settlement.
     * @param trip completed arrival */
    public void consume(Passages.Pending trip) {
        results.computeIfPresent(Passages.challenge(trip.seat()),(id,old)->new Decision(old.command,old.accepted,true));
    }

    /** Decide once under the same lock as player entry. Old activations never reach this table.
     * @param command immutable request
     * @param now server time
     * @param free capacity after current residents
     * @return saved decision
     * @throws IllegalArgumentException on expiry or conflicting input
     * @throws IllegalStateException when the bounded receipt set is full */
    public boolean hold(Placement.Request command,long now,int free) {
        if (command.until()<=now || command.until()>now+30_000) throw new IllegalArgumentException("Frist prüfen.");
        int used=size(now);
        var key=Passages.challenge(command.operation());
        var previous=results.get(key);
        if (previous!=null) {
            if (!previous.command.equals(command)) throw new IllegalArgumentException("Abweichende Reservierung.");
            return previous.accepted;
        }
        if (results.size()>=4096) throw new IllegalStateException("Reservierungen ausgelastet.");
        var answer=new Decision(command,used<free,false);
        results.put(key,answer);
        return answer.accepted;
    }
}
