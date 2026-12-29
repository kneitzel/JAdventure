package org.jadv.server.operations;

import de.jadventure.world.simulation.Events;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;

/** One explicitly requested, monotonically timed diagnostic tree. No event payload is buffered. */
public final class Recording {
    /** First hard limit. */
    static final int LIMIT=10_000;
    /** Five minutes of elapsed time, independent of clock corrections. */
    static final long DURATION=300_000_000_000L;
    /** Audited operation key, never included in the exported text. */
    final UUID id;
    /** Scope within the selected dispatcher. */
    private final String assignment;
    /** Optional internal receipt filter. */
    private final UUID order;
    /** Roots of positively matched settlements. */
    private final java.util.Set<Events.Reference> roots=new HashSet<>();
    /** Elapsed timer. */
    private final LongSupplier timer;
    /** Exclusive end. */
    private final long deadline;
    /** Only kernel-projected observations. */
    private final List<EventTrace.Node> entries=new ArrayList<>();
    /** Closed category describing why subsequent information is absent. */
    private String end="";

    /** Start a capture without copying the rolling history.
     * @param id operation key
     * @param filter empty, an assignment or a receipt prefixed by #
     * @param timer monotonic nanoseconds */
    public Recording(UUID id,String filter,LongSupplier timer) {
        this.id=id;
        this.timer=timer;
        deadline=timer.getAsLong()+DURATION;
        order=filter.startsWith("#")?UUID.fromString(filter.substring(1)):null;
        assignment=order==null?filter:"";
    }

    /** Test duration also on idle instances.
     * @return true when no more entries are accepted */
    synchronized boolean ended() {
        if (end.isEmpty() && timer.getAsLong()-deadline>=0) end="Zeitgrenze";
        return !end.isEmpty();
    }

    /** Stop before the first limit on explicit cancellation or departure. */
    public synchronized void close() {
        if (!ended()) end="Beendet";
    }

    /** Filter at the source. Never convert a signal or its arguments into text.
     * @param node decision from the dispatcher
     * @param signal transient kernel signal */
    synchronized void add(EventTrace.Node node,Events.Signal signal) {
        if (ended()) return;
        if (order!=null) {
            if (signal instanceof Events.Paid paid && order.equals(paid.order())) roots.add(node.root());
            if (!roots.contains(node.root())) return;
        }
        if (!assignment.isEmpty() && !assignment.equals(node.assignment())) return;
        entries.add(node);
        if (entries.size()==LIMIT) end="Mengengrenze";
    }

    /** Copy once at completion. Rendering may run outside the simulation lock.
     * @return ordered detached decisions */
    synchronized List<EventTrace.Node> snapshot() { return List.copyOf(entries); }

    /** Export only typed coordinates, contract names, versions and kernel verdicts.
     * @return causal tree, including explicit gaps at the edges and absent parents */
    public String render() {
        var nodes=snapshot();
        var seen=new HashSet<Events.Reference>();
        var output=new StringBuilder("Lücke vor Beginn · Einträge ").append(nodes.size()).append('\n');
        for (var n:nodes) {
            var stamp=n.stamp();
            if (n.parent()!=null && !seen.contains(n.parent())) output.append("Lücke · Ursache außerhalb der Auswahl\n");
            seen.add(new Events.Reference(stamp.instance(),stamp.generation(),n.id()));
            output.append("  ".repeat(Math.clamp(n.depth(),0,16))).append(n.root()).append(" · ")
                    .append(n.parent()).append(" → ").append(n.id()).append(" Schritt ").append(stamp.step())
                    .append(' ').append(stamp.phase()).append(' ').append(n.kind()).append(' ')
                    .append(n.assignment()).append(" v").append(n.implementation().version()).append(' ')
                    .append(n.action()).append(' ').append(n.decision()).append(' ').append(n.nanos()).append(" ns\n");
        }
        return output.append("Lücke nach Ende · ").append(end).append('\n').toString();
    }
}
