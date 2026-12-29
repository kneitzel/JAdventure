package org.jadv.server.booking;

import de.jadventure.world.movement.Timings;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Bounded work and completion slots for one local account database. */
public final class WriteQueue implements AutoCloseable {
    /** One slot covers queueing, execution and delivery. */
    private final int limit;
    /** Maximum simultaneous virtual workers. */
    private final int parallelism;
    /** Stable order among eligible actors. */
    private final ArrayDeque<Job<?>> waiting=new ArrayDeque<>();
    /** Never lend a connection while a previous command for this actor is executing. */
    private final Set<UUID> running=new HashSet<>();
    /** Undelivered slots including active and queued work. */
    private final Set<Job<?>> admitted=new HashSet<>();
    /** Time before starting a worker. */
    private final Timings queue=new Timings();
    /** Time between worker completion and delivery at the owner. */
    private final Timings delivery=new Timings();
    /** Final admission barrier. */
    private boolean stopped;
    /** Number refused before reservation. */
    private long rejected;

    /**
     * Reserve a bounded number of tasks independently of the connection pool.
     * @param limit queued, active or undelivered results
     * @param parallelism maximum number of workers
     * @throws IllegalArgumentException on nonpositive limits
     */
    public WriteQueue(int limit,int parallelism) {
        if (limit<1 || parallelism<1) throw new IllegalArgumentException("Schreibgrenze");
        this.limit=limit;
        this.parallelism=parallelism;
    }

    /**
     * Owns one reserved completion. No caller can replace its operation after admission.
     * @param <T> detached response
     */
    @lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    public static final class Job<T> {
        /** Serialisation key. */
        private final UUID actor;
        /** Immutable command or snapshot bound before admission. */
        private final Supplier<T> work;
        /** Submission time for backlog reports. */
        private final long since=System.nanoTime();
        /** Earliest admission in this slot, preserved through receipt recovery. */
        private long original=since;
        /** True at first owner consumption, independent of slot release. */
        private boolean received;
        /** Single result, held until explicit delivery. */
        private final CompletableFuture<T> result=new CompletableFuture<>();
        /** Completion time published with the result. */
        private long finished;

        /** Check without blocking the owner.
         * @return true when the outcome can be consumed */
        boolean ready() { return result.isDone(); }

        /**
         * Wait outside gameplay locks, or consume an already settled result under owner access.
         * @return materialised value
         * @throws IllegalArgumentException for a rejected request
         * @throws RuntimeException for a propagated worker exception, including revoked access
         * @throws IllegalStateException on interruption, timeout or technical failure
         */
        public T await() {
            try { return result.get(8,TimeUnit.SECONDS); }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Ausgang prüfen.",stopped);
            } catch (java.util.concurrent.TimeoutException late) {
                throw new IllegalStateException("Ausgang prüfen.",late);
            } catch (java.util.concurrent.ExecutionException failure) {
                if (failure.getCause() instanceof RuntimeException cause) throw cause;
                if (failure.getCause() instanceof Error error) throw error;
                throw new IllegalStateException("Auftrag fehlgeschlagen.",failure);
            }
        }

        /** Execute exactly once on the selected worker. */
        private void execute() {
            try {
                var value=work.get();
                finished=System.nanoTime();
                result.complete(value);
            } catch (Throwable failure) {
                finished=System.nanoTime();
                result.completeExceptionally(failure);
            }
        }
    }

    /**
     * Bind one result before queueing. Older eligible snapshots cannot be overtaken by purchases.
     * @param actor controlling character
     * @param work detached database operation
     * @param <T> result type
     * @return reserved completion
     * @throws IllegalStateException on saturation or shutdown
     */
    synchronized <T> Job<T> submit(UUID actor,Supplier<T> work) {
        if (stopped || admitted.size()>=limit) {
            rejected++;
            throw new IllegalStateException("Schreibaufträge ausgelastet.");
        }
        var job=new Job<>(actor,work);
        admitted.add(job);
        waiting.addLast(job);
        start();
        return job;
    }

    /**
     * Transfer the existing result slot to its receipt check before other work can claim it.
     * @param previous failed confirmation or unavailable lookup
     * @param lookup authoritative receipt check
     * @param <T> materialised outcome
     * @return replacement reserved for the same actor
     * @throws IllegalStateException after shutdown or for a missing reservation
     */
    synchronized <T> Job<T> follow(Job<T> previous,Supplier<T> lookup) {
        if (stopped || !admitted.contains(previous)) throw new IllegalStateException("Reservierung fehlt.");
        delivered(previous);
        var next=submit(previous.actor,lookup);
        next.original=previous.original;
        return next;
    }

    /** Dispatch the oldest eligible tasks without allocating waiting threads. */
    private void start() {
        for (var iterator=waiting.iterator();iterator.hasNext() && running.size()<parallelism;) {
            var job=iterator.next();
            if (!running.add(job.actor)) continue;
            iterator.remove();
            Thread.startVirtualThread(()->{
                try {
                    queue.record(System.nanoTime()-job.since);
                    job.execute();
                } finally {
                    synchronized (WriteQueue.this) {
                        running.remove(job.actor);
                        start();
                        WriteQueue.this.notifyAll();
                    }
                }
            });
        }
    }

    /**
     * End delivery timing at first consumption, even if a pending lookup needs the same slot.
     * @param job completed worker result
     * @throws IllegalStateException when the job has not settled
     */
    synchronized void received(Job<?> job) {
        if (!job.ready()) throw new IllegalStateException("Noch nicht abgeschlossen.");
        if (admitted.contains(job) && !job.received) {
            job.received=true;
            delivery.record(System.nanoTime()-job.finished);
        }
    }

    /**
     * Release a slot only after the outcome has reached its owner.
     * @param job completion to account for
     * @throws IllegalStateException when the job has not settled
     */
    synchronized void delivered(Job<?> job) {
        received(job);
        admitted.remove(job);
    }

    /** Drain every admitted write before allowing the database to close.
     * @throws IllegalStateException on a timeout or interrupted stop */
    @Override public void close() { drain(); }

    /** Close admission under the same monitor as a receipt handoff. */
    synchronized void seal() { stopped=true; }

    /**
     * Drain admitted writes without cancelling a possibly committed operation.
     * @throws IllegalStateException when the stop cannot be confirmed
     */
    synchronized void drain() {
        seal();
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while (!running.isEmpty() || !waiting.isEmpty()) {
            long remaining=until-System.nanoTime();
            if (remaining<=0) throw new IllegalStateException("Schreibaufträge noch offen.");
            try { TimeUnit.NANOSECONDS.timedWait(this,remaining); }
            catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Abschluss unterbrochen.",failure);
            }
        }
    }

    /** Check whether even follow-up admission has ended.
     * @return true once shutdown has started waiting for outstanding writes */
    synchronized boolean stopped() { return stopped; }

    /** Count active, queued and undelivered jobs.
     * @return all occupied slots */
    synchronized int occupied() { return admitted.size(); }

    /** Inspect process-local work without actor identities.
     * @return queue length, oldest age, failures and timings */
    public synchronized String report() {
        long now=System.nanoTime();
        long age=admitted.stream().mapToLong(job->now-job.original).max().orElse(0);
        return "Schreibaufträge "+admitted.size()+" Maximum "+limit+" Aktiv "+running.size()
                +" Ältester ms "+age/1_000_000+" Abgelehnt "+rejected+"\n"
                +queue.report("Aufnahme")+delivery.report("Rückmeldung");
    }
}
