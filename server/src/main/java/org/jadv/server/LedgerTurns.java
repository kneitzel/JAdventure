package org.jadv.server;

import java.util.concurrent.TimeUnit;

/** Reserve combat costs under the booking monitor. Gaps between deliveries are not free turns. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class LedgerTurns {
    /** One source of mandatory writes, either an activation or the shared death pass. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
    static final class Demand {
        /** True if at least one cost was deferred during this pass. */
        private boolean deferred;
    }

    /** Only writers with an actual deferral retain a deadline across turns. */
    private final java.util.Map<Demand,Long> waiting=new java.util.IdentityHashMap<>();
    /** Admission deadline after sustained contention. */
    private long resume;
    /** Number of active levels between cost approval and the end of settlement. */
    private int costs;

    /** Observe a due effect and give every overdue writer the same protected opportunity.
     * @param source writer performing this pass
     * @param now monotonic time
     * @param busy a worker may hold the global stock row
     * @return true for an available ledger */
    boolean due(Demand source,long now,boolean busy) {
        if (busy) {
            source.deferred=true;
            waiting.putIfAbsent(source,now);
        } else protect(now);
        return !busy;
    }

    /** Forget a settled or cancelled request at the end of its writer's next pass.
     * @param source writer that just finished */
    void finish(Demand source) {
        if (!source.deferred) waiting.remove(source);
        source.deferred=false;
    }

    /** Cancel even an unresolved demand on retirement.
     * @param source retired writer */
    void retire(Demand source) { waiting.remove(source); }

    /** Check whether any mandatory effect has been deferred long enough for priority.
     * @param now monotonic time
     * @return whether the oldest still pending writer has waited a second */
    private boolean overdue(long now) {
        for (long first:waiting.values()) if (now-first>=TimeUnit.SECONDS.toNanos(1)) return true;
        return false;
    }

    /** Start protection on the first free access, including a different writer's replenishment.
     * @param now monotonic time */
    private void protect(long now) {
        if (overdue(now)) {
            resume=now+2*LevelLoop.PERIOD;
            waiting.clear();
        }
    }

    /** Hold off additional transactions for two periods if earlier admissions kept overtaking due costs.
     * @param now monotonic time
     * @param busy an older transaction is outstanding
     * @throws IllegalStateException if an earlier operation must get priority */
    void admit(long now,boolean busy) {
        if (!busy) protect(now);
        if (costs!=0 || resume!=0 && now-resume<0 || busy && overdue(now))
            throw new IllegalStateException("Bestandsbuchung läuft.");
    }

    /** One active level has approved a physical attack with possible inventory cost. */
    void reserve() { costs++; }

    /** Return the turn's reservation after combat settlement. */
    void release() { costs--; }
}
