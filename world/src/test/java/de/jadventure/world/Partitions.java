package de.jadventure.world;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** One disposable experiment, with the same admission bound for either type of worker. */
public final class Partitions implements AutoCloseable {
    /** Test worker strategy. */
    public enum Mode {
        /** Run on the caller. */
        SERIAL,
        /** Bounded fixed pool. */
        PLATFORM,
        /** One virtual thread per admitted partition. */
        VIRTUAL
    }

    /** No waiting backlog behind unresponsive tasks. */
    private final Semaphore permits;
    /** Number of partitions per wave. */
    private final int limit;
    /** Null for the serial reference. */
    private final ExecutorService pool;
    /** Running partitions. */
    private final AtomicInteger active=new AtomicInteger();
    /** Greatest number of concurrent workers. */
    private final AtomicInteger peak=new AtomicInteger();
    /** Largest number of slots occupied before a wave, including overdue workers. */
    private int backlog;
    /** Partitions replaced on the caller due to exhaustion or failure. */
    private int replaced;

    /** Allocate only the pool under test.
     * @param mode worker strategy
     * @param limit positive maximum number of workers
     * @throws IllegalArgumentException on invalid capacity */
    public Partitions(Mode mode,int limit) {
        if (limit<1 || limit>16) throw new IllegalArgumentException();
        this.limit=mode==Mode.SERIAL?1:limit;
        permits=new Semaphore(this.limit);
        pool=switch (mode) {
            case SERIAL -> null;
            case PLATFORM -> Executors.newFixedThreadPool(limit);
            case VIRTUAL -> Executors.newVirtualThreadPerTaskExecutor();
        };
    }

    /** Return a slot before delivery, or after a cancelled worker actually exits.
     * @param <T> input type
     * @param <R> output type */
    private final class Slot<T,R> implements Runnable {
        /** Only the executing thread touches the release flag. */
        private boolean released;
        /** Caller cancellation can happen before the executor starts the wrapper. */
        private final FutureTask<List<R>> result;

        /** Partition work does not retain the caller.
         * @param chunk immutable consecutive admissions
         * @param compute independent calculation */
        Slot(List<T> chunk,Function<T,R> compute) {
            result=new FutureTask<>(()->{
                peak.accumulateAndGet(active.incrementAndGet(),Math::max);
                try { return chunk.stream().map(compute).toList(); }
                finally {
                    active.decrementAndGet();
                    permits.release();
                    released=true;
                }
            });
        }

        @Override public void run() {
            result.run();
            if (!released) permits.release();
        }
    }

    /** Run partitions with no live references. The caller collects them in original order.
     * @param input immutable or privately owned list of inputs
     * @param compute independent calculation
     * @param deadline common monotonic deadline in nanoseconds
     * @param <T> immutable input
     * @param <R> immutable result
     * @return all results in admission order
     * @throws InterruptedException on shutdown */
    public <T,R> List<R> apply(List<T> input,Function<T,R> compute,long deadline) throws InterruptedException {
        if (pool==null) return input.stream().map(compute).toList();
        var chunks=new ArrayList<List<T>>();
        var tasks=new ArrayList<Future<List<R>>>();
        backlog=Math.max(backlog,limit-permits.availablePermits());
        int width=Math.max(1,Math.ceilDiv(input.size(),limit));
        for (int i=0;i<input.size();i+=width) {
            var chunk=List.copyOf(input.subList(i,Math.min(input.size(),i+width)));
            chunks.add(chunk);
            if (deadline-System.nanoTime()<=0 || !permits.tryAcquire()) tasks.add(null);
            else {
                var job=new Slot<>(chunk,compute);
                try {
                    pool.execute(job);
                    tasks.add(job.result);
                } catch (RuntimeException rejected) {
                    permits.release();
                    throw rejected;
                }
            }
        }
        var result=new ArrayList<R>(input.size());
        for (int i=0;i<tasks.size();i++) {
            var task=tasks.get(i);
            long remaining=deadline-System.nanoTime();
            if (task!=null) {
                try {
                    var answer=task.get(Math.max(0,remaining),TimeUnit.NANOSECONDS);
                    if (deadline-System.nanoTime()>0) {
                        result.addAll(answer);
                        continue;
                    }
                } catch (java.util.concurrent.ExecutionException failed) {
                    if (failed.getCause() instanceof Error error) throw error;
                } catch (java.util.concurrent.TimeoutException unavailable) {
                    // The writer uses the same bounded rule. No task can publish on its own.
                }
            }
            if (task!=null && !task.cancel(true) && task.state()==Future.State.FAILED
                    && task.exceptionNow() instanceof Error error) throw error;
            replaced++;
            for (var entry:chunks.get(i)) result.add(compute.apply(entry));
        }
        return List.copyOf(result);
    }

    /** Separate warm-up counters from the timed waves.
     * @throws IllegalStateException if a worker outlived warm-up */
    void reset() {
        if (permits.availablePermits()!=limit) throw new IllegalStateException("Late warm-up");
        peak.set(0);
        backlog=replaced=0;
    }

    /** Report the experiment without private input.
     * @return peak workers, backlog and number of caller replacements as CSV columns */
    public String counters() { return (pool==null?1:peak.get())+","+backlog+","+replaced; }

    /** Stop only the disposable workers. */
    @Override public void close() {
        if (pool!=null) {
            pool.shutdownNow();
            pool.close();
        }
    }
}
