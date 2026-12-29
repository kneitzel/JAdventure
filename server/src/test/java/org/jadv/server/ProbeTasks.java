package org.jadv.server;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import org.jadv.protocol.connection.AccountConnection;

/** Shared result deadline and bounded cleanup for competing test workers. */
public final class ProbeTasks implements AutoCloseable {
    /** Virtual workers never keep the test process alive. */
    private final ExecutorService pool=Executors.newVirtualThreadPerTaskExecutor();
    /** All workers, including outstanding requests after a failure. */
    private final List<Future<?>> work=new ArrayList<>();
    /** Transports to abort only on incomplete work. */
    private final List<AccountConnection> clients;
    /** One deadline across submission, gates and all replies. */
    private final long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);

    /**
     * Allow three seconds for admission or persistence to reach the expected state.
     * @param condition observable queue or checkpoint state
     * @throws AssertionError on timeout without the expected state
     * @throws InterruptedException on cancelled coordination
     */
    public static void until(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while (!condition.getAsBoolean() && end-System.nanoTime()>0) Thread.sleep(1);
        if (!condition.getAsBoolean()) throw new AssertionError("Missing admission");
    }

    /** @param clients optional clients to interrupt on failure */
    public ProbeTasks(AccountConnection... clients) { this.clients=List.of(clients); }

    /** @param action race operation
     * @param <T> result type
     * @return tracked operation */
    public <T> Future<T> submit(Callable<T> action) {
        Future<T> next=pool.submit(()->{
            var value=action.call();
            if (System.nanoTime()-deadline>0) throw new TimeoutException("Probe completion");
            return value;
        });
        work.add(next);
        return next;
    }

    /** @param result tracked operation
     * @param <T> result type
     * @return result within the remaining interval
     * @throws Exception on timeout or worker failure */
    public <T> T read(Future<T> result) throws Exception {
        try {
            return result.get(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof TimeoutException late) throw late;
            throw failed;
        }
    }

    /** Cancel unfinished work before waiting at most two more seconds. */
    @Override public void close() {
        boolean stalled=work.stream().anyMatch(f->!f.isDone());
        work.forEach(f->f.cancel(true));
        pool.shutdownNow();
        if (stalled) clients.forEach(AccountConnection::close);
        try {
            if (!pool.awaitTermination(2,TimeUnit.SECONDS)) throw new AssertionError("Worker shutdown");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new AssertionError(stopped);
        }
    }
}
