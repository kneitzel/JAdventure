package org.jadv.server.simulation;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Process resources for local simulations with a separate budget for personal receipt reads. */
public final class SimulationWorkers implements AutoCloseable {
    /** One queued or running task per activation, scheduled at the tail. */
    @lombok.Getter
    private final ThreadPoolExecutor turns;
    /** Only the process owner can close the shared turn executor. */
    private final boolean owner;
    /** Blocking reads run on virtual threads after reserving a completion. */
    private final ExecutorService blocking=Executors.newVirtualThreadPerTaskExecutor();
    /** Global budget for optional receipt lookups, independent of lifecycle cleanup. */
    private final Semaphore slots;
    /** Optional reads can be cancelled at shutdown. Accepted storage writes never use this path. */
    private final java.util.Map<String,java.util.concurrent.Future<?>> active=new java.util.HashMap<>();
    /** Limit shared maintenance to a single pending pass. */
    private final AtomicBoolean maintaining=new AtomicBoolean();
    /** Previous maintenance reservation, owned by the timer. */
    private long previous=System.nanoTime()-LevelLoop.PERIOD;
    /** Disallow resubmission before shutdown starts. */
    private volatile boolean stopped;

    /**
     * Allocate the bounded platform pool.
     * @param workers configured maximum number of concurrent activation turns
     * @param connections JDBC pool size, leaving at least one connection for other work
     */
    public SimulationWorkers(int workers,int connections) {
        owner=true;
        slots=new Semaphore(Math.min(4,connections-1),true);
        turns=new ThreadPoolExecutor(workers,workers,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(256),
                Thread.ofPlatform().name("level-",0).factory());
    }

    /** Give a co-located activation independent housekeeping, sharing both process budgets.
     * @param process owner of the bounded turn executor and receipt slots */
    public SimulationWorkers(SimulationWorkers process) {
        owner=false;
        turns=process.turns;
        slots=process.slots;
    }

    /**
     * Coalesces missed housekeeping intervals without delaying the shared clock.
     * @param task independent lifecycle and checkpoint coordination
     */
    public void maintain(Runnable task) {
        long now=System.nanoTime();
        if (stopped || now-previous<LevelLoop.PERIOD || !maintaining.compareAndSet(false,true)) return;
        previous=now;
        try {
            blocking.execute(()->{
                try { task.run(); }
                finally { maintaining.set(false); }
            });
        } catch (java.util.concurrent.RejectedExecutionException shutdown) {
            maintaining.set(false);
            if (!stopped) throw shutdown;
        }
    }

    /**
     * Reserves a result before starting work. Only the requesting transport waits here.
     * @param token controlling connection, used only for cancellation
     * @param read read-only operation using immutable identifiers
     * @param <T> result type
     * @return completed value
     * @throws IllegalStateException on overload, cancellation, interruption or an eight-second timeout
     */
    public <T> T lookup(String token,Supplier<T> read) {
        return dispatch(token,read,false);
    }

    /** A cold frame can wait briefly in its existing request slot before starting a reader.
     * @param token controlling connection
     * @param read revalidated counter lookup
     * @return detached result to publish on the owning writer
     * @throws IllegalStateException on overload, interruption or cancellation */
    public Runnable prepare(String token,Supplier<Runnable> read) {
        return dispatch(token,read,true);
    }

    /** Never start a reader until it has reserved the shared database budget.
     * @param token controlling connection
     * @param read checked read
     * @param wait allow bounded admission for mandatory frame counters
     * @param <T> result type
     * @return detached answer
     * @throws IllegalStateException on saturation, interruption, cancellation or expiry */
    private <T> T dispatch(String token,Supplier<T> read,boolean wait) {
        var job=new java.util.concurrent.FutureTask<T>(read::get);
        try {
            if (!slots.tryAcquire(wait?2:0,TimeUnit.SECONDS)) throw new IllegalStateException("Belegsuche ausgelastet.");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Belegsuche unterbrochen.",stopped);
        }
        synchronized (active) {
            if (stopped || active.containsKey(token)) {
                slots.release();
                throw new IllegalStateException("Belegsuche ausgelastet.");
            }
            active.put(token,job);
            try {
                blocking.execute(()->{
                    try { job.run(); }
                    finally { slots.release(); }
                });
            } catch (RuntimeException rejected) {
                active.remove(token);
                slots.release();
                throw rejected;
            }
        }
        try {
            return job.get(8,TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException late) {
            job.cancel(true);
            throw new IllegalStateException("Belegsuche abgelaufen.",late);
        } catch (InterruptedException stopped) {
            job.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Belegsuche unterbrochen.",stopped);
        } catch (java.util.concurrent.ExecutionException failed) {
            if (failed.getCause() instanceof RuntimeException cause) throw cause;
            if (failed.getCause() instanceof Error error) throw error;
            throw new IllegalStateException("Belegsuche fehlgeschlagen.",failed);
        } catch (java.util.concurrent.CancellationException stopped) {
            throw new IllegalStateException("Belegsuche beendet.",stopped);
        } finally {
            synchronized (active) { active.remove(token,job); }
        }
    }

    /**
     * Interrupt only the optional read of a revoked transport.
     * @param token disconnected credential
     */
    public void cancel(String token) {
        synchronized (active) {
            var job=active.get(token);
            if (job!=null) job.cancel(true);
        }
    }

    /** Drain accepted work before the caller releases storage. */
    @Override public void close() {
        synchronized (active) {
            stopped=true;
            active.values().forEach(result->result.cancel(true));
        }
        if (owner) turns.close();
        blocking.close();
    }
}
