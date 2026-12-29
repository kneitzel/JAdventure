package org.jadv.server.operations;

import de.jadventure.world.simulation.Events.Event;
import de.jadventure.world.simulation.Events.Reference;
import de.jadventure.world.simulation.Events.Stamp;
import java.util.ArrayDeque;
import java.util.List;
import org.jadv.server.simulation.GameEvents;

/** Bounded operational evidence. No actor, input payload, exception text or result body is retained. */
@lombok.NoArgsConstructor
public final class EventTrace {
    /**
     * One observed decision in the causal tree.
     * @param stamp level and logical point
     * @param root first occurrence, including the original activation
     * @param parent direct parent, including a remote activation if applicable
     * @param origin first local occurrence
     * @param cause direct parent
     * @param id local occurrence
     * @param depth tree level
     * @param assignment deployment key
     * @param implementation approved Java class and version
     * @param kind event type from the contract
     * @param action proposed contract or empty when no proposal was offered
     * @param decision closed kernel reason
     * @param nanos measured callback duration
     */
    public record Node(Stamp stamp,Reference root,Reference parent,long origin,long cause,long id,int depth,String assignment,
                GameEvents.Implementation implementation,String kind,String action,String decision,long nanos) {}

    /** Optional, independently bounded capture requested by an operator. */
    volatile Recording recording;

    /** @param value optional, independently bounded capture requested by an operator */
    public void recordTo(Recording value) { recording=value; }

    /** Finite history independent of the lifetime of player and NPC bodies. */
    private final ArrayDeque<Node> history=new ArrayDeque<>();

    /**
     * Record a decision without calling extension-defined formatting.
     * @param event causal coordinates
     * @param assignment deployed assignment
     * @param reason decision or rejection category
     * @param elapsed execution time in nanoseconds
     */
    public void record(Event event,GameEvents.Assignment assignment,String reason,long elapsed) {
        record(event,assignment,"",reason,elapsed);
    }

    /** Record an individual proposal decision.
     * @param event causal occurrence
     * @param assignment active binding
     * @param action contract name
     * @param reason closed decision
     * @param elapsed execution time charged once per callback */
    public synchronized void record(Event event,GameEvents.Assignment assignment,String action,String reason,long elapsed) {
        if (history.size()==2048) history.removeFirst();
        var entry=new Node(event.stamp(),event.root(),event.parent(),event.origin(),event.cause(),event.id(),event.depth(),
                assignment.id(),assignment.implementation(),event.signal().getClass().getSimpleName(),action,reason,elapsed);
        history.addLast(entry);
        var capture=recording;
        if (capture!=null) capture.add(entry,event.signal());
    }

    /** Read a detached snapshot.
     * @return current diagnostic window in delivery order */
    public synchronized List<Node> snapshot() { return List.copyOf(history); }

    /**
     * Select a single local chain, preserving delivery order within the retained window.
     * @param origin root ID
     * @return detached diagnostic data
     */
    synchronized List<Node> chain(long origin) {
        return history.stream().filter(node->node.origin==origin).toList();
    }

    /**
     * Render a developer view with parent identifiers even when earlier records have expired.
     * @param origin local root
     * @return bounded text without personal data
     */
    public String tree(long origin) {
        var result=new StringBuilder();
        for (var n:chain(origin)) result.append("  ".repeat(n.depth)).append(n.root).append(' ')
                .append(n.parent).append(" → ").append(n.id)
                .append(' ').append(n.stamp.phase()).append(' ').append(n.stamp.step()).append(' ').append(n.kind)
                .append(' ').append(n.assignment).append(' ').append(n.implementation.name()).append('@')
                .append(n.implementation.version()).append(' ').append(n.action).append(' ').append(n.decision).append(' ').append(n.nanos).append(" ns\n");
        return result.toString();
    }
}
