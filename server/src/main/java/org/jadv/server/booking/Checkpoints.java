package org.jadv.server.booking;

import de.jadventure.world.movement.Timings;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jadv.server.simulation.InstanceDirectory;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.travel.Positions;

/** Capture and acknowledge checkpoints only under the session owner's exclusive access. */
@lombok.RequiredArgsConstructor
public final class Checkpoints {
    /** One second of dispatch and write margin within the shorter five-second bound. */
    public static final long INTERVAL=4000;
    /** Detached storage access. */
    private final Positions positions;
    /** Process admission, shared with non-coalescible bookings. */
    private final WriteQueue writes;
    /** A retired visit keeps only its outstanding result, never the deadline of a new arrival. */
    private final Map<InstanceDirectory.Stay,Pending> active=new LinkedHashMap<>();
    /** Elapsed time from the previous capture, including storage and delivery. */
    private final Timings age=new Timings();
    /** Admission backpressure, write failure or loss of authority. */
    @lombok.Getter(value=lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent=true)
    private volatile boolean paused;
    /** First unacknowledged failure or saturation, negative while healthy. */
    private long stalled=-1;

    /**
     * Measure the unresolved checkpoint interruption independently of synchronous storage failures.
     * @param now real milliseconds
     * @return age in milliseconds or zero
     */
    public long delay(long now) { return stalled<0?0:Math.max(0,now-stalled); }

    /** Both position and private-map data share the shorter durable snapshot.
     * @param now UTC milliseconds
     * @return age of the oldest unacknowledged capture interval */
    public long oldest(long now) { return active.values().stream().mapToLong(p->Math.max(0,now-p.since)).max().orElse(0); }

    /** Confirmed current saves since launch. */
    @lombok.Getter(value=lombok.AccessLevel.PACKAGE)
    @lombok.experimental.Accessors(fluent=true)
    private long saved;

    /** Progress for a single visit, retained only until delivery or departure. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Pending {
        /** Previous capture time, unaffected by subsequent ordinary movement. */
        long since;
        /** Last known durable revision and local movement number. */
        long revision,motion;
        /** Time and contents of the outstanding immutable capture. */
        long captured;
        /** Snapshot in flight, absent between jobs. */
        Positions.Snapshot snapshot;
        /** Single response slot, absent before dispatch and after consumption. */
        WriteQueue.Job<Positions.Outcome> job;
        /** Backoff for a failed save, cleared only by a successful replacement. */
        long retry;
        /** Lost writer authority may never be reissued locally. */
        boolean revoked;
    }

    /**
     * Consume available results and capture at most one due checkpoint per visit.
     * @param worlds live session state
     * @param now server time in milliseconds
     */
    public void advance(Worlds worlds,long now) {
        var visits=worlds.visits();
        collect(worlds,now);
        for (var stay:visits.values()) active.computeIfAbsent(stay,ignored->{
            var pending=new Pending();
            pending.since=now;
            return pending;
        });
        boolean full=false;
        for (var entry:active.entrySet()) {
            var stay=entry.getKey();
            var id=stay.character().value();
            var state=entry.getValue();
            if (state.job!=null || state.revoked || now<state.retry || now-state.since<INTERVAL
                    || !stay.equals(visits.get(id)) || worlds.dying(id)) continue;
            var snapshot=worlds.capture(id,state.revision,++state.motion,now);
            try {
                state.job=submit(positions,writes,snapshot);
                state.snapshot=snapshot;
                state.captured=now;
            } catch (IllegalStateException busy) {
                full=true;
                break;
            }
        }
        paused=full || active.values().stream().anyMatch(state->state.revoked || state.retry!=0
                || now-state.since>=30_000);
        if (!paused) stalled=-1;
        else if (stalled<0) stalled=now;
    }

    /** Identify unfinished submissions before the synchronous final capture.
     * @return whether the stop must retry after receiving an earlier result */
    public boolean pending() { return active.values().stream().anyMatch(state->state.job!=null || state.revoked); }

    /**
     * Keep all simulation and actor references out of the asynchronous task.
     * @param positions storage target
     * @param writes bounded scheduler
     * @param snapshot immutable payload
     * @return reserved result
     * @throws IllegalStateException on overload or shutdown
     */
    private static WriteQueue.Job<Positions.Outcome> submit(Positions positions,WriteQueue writes,Positions.Snapshot snapshot) {
        return writes.submit(snapshot.actor(),()->positions.persist(snapshot));
    }

    /**
     * Collect every settled result, even if an earlier job failed or its original owner departed.
     * @param worlds current authority
     * @param now delivery time
     */
    public void collect(Worlds worlds,long now) {
        for (var iterator=active.entrySet().iterator();iterator.hasNext();) {
            var entry=iterator.next();
            var stay=entry.getKey();
            var state=entry.getValue();
            boolean current=worlds.controls(stay.character().value(),stay);
            if (state.job!=null) {
                if (!state.job.ready()) continue;
                writes.received(state.job);
                try {
                    if (current) acknowledge(worlds,state,now);
                } finally {
                    writes.delivered(state.job);
                    state.job=null;
                    state.snapshot=null;
                }
            }
            if (!current) iterator.remove();
        }
    }

    /**
     * Distinguish stale revision, revoked authority and transient storage failure.
     * @param worlds live owner
     * @param state completed work
     * @param now delivery time
     */
    private void acknowledge(Worlds worlds,Pending state,long now) {
        Positions.Outcome outcome;
        try { outcome=state.job.await(); }
        catch (IllegalStateException unavailable) {
            state.retry=now+1000;
            paused=true;
            return;
        }
        if (outcome.current()<0) {
            state.revoked=true;
            paused=true;
            return;
        }
        state.revision=outcome.current();
        if (!outcome.applied()) return;
        worlds.acknowledge(state.snapshot);
        saved++;
        age.record(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(Math.max(0,now-state.since)));
        state.since=state.captured;
        state.retry=0;
    }

    /** Inspect saving intervals without personal information.
     * @return aggregate capture age and outstanding failures */
    public String report() {
        return "Sicherung pausiert "+paused+" Schreibrecht verloren "+active.values().stream().filter(p->p.revoked).count()
                +" Wiederanlauf "+active.values().stream().filter(p->p.retry!=0).count()+"\n"+age.report("Sicherungsalter");
    }
}
