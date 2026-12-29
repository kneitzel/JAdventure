package de.jadventure.world.encounter;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Encounter-local admission and consumption of group resurrection offers. */
public final class Recalls {
    /** A single battle resurrection offer.
     * @param group original group
     * @param attempt original attempt
     * @param until exclusive expiry */
    public record Ticket(UUID group,UUID attempt,long until) {}

    /** Spent group allowances for the running encounter. */
    private final Set<UUID> spent=new HashSet<>();
    /** Active offer keys. */
    private final Map<UUID,Ticket> offers=new HashMap<>();
    /** Deployment switch. */
    @lombok.Getter @lombok.Setter
    private boolean enabled=true;

    /** No offers in a new world. */
    public Recalls() {}

    /** Register a battle offer for its original group.
     * @param id unique offer
     * @param ticket original recipients and deadline */
    public void offer(UUID id,Ticket ticket) { offers.put(id,ticket); }

    /** Look up an issued offer.
     * @param id accepted offer
     * @return original ticket for delayed confirmation */
    public Ticket ticket(UUID id) { return offers.get(id); }

    /** Check the current encounter before consuming a recall.
     * @param group current team
     * @param attempt requested attempt
     * @param encounter active world encounter
     * @return whether a group charge is available */
    public boolean available(UUID group,UUID attempt,Encounter encounter) {
        return enabled && group!=null && encounter.status()==Encounter.Status.ACTIVE
                && encounter.id().equals(attempt) && !spent.contains(group);
    }

    /** Commit a shared charge even if the body has left.
     * @param ticket committed recall, even after departure of the recipient
     * @param attempt current attempt */
    public void confirm(Ticket ticket,UUID attempt) {
        if (ticket!=null && ticket.attempt.equals(attempt)) spent.add(ticket.group);
    }

    /** Remove expired offers.
     * @param now current server milliseconds */
    public void expire(long now) { offers.values().removeIf(t->t.until<=now); }

    /** Discard both issued and consumed offers at the encounter boundary. */
    public void reset() { offers.clear(); spent.clear(); }
}
