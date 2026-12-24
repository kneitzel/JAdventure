package org.jadv.server;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import org.jadv.protocol.AccountConnection;

/** Shared result deadline and bounded cleanup for a pair of competing test workers. */
final class ProbeTasks implements AutoCloseable {
    /** Virtual workers never keep the test process alive. */
    private final ExecutorService pool=Executors.newVirtualThreadPerTaskExecutor();
    /** All workers, including the second request when the first one fails. */
    private final List<Future<?>> work=new ArrayList<>();
    /** Transports to abort only on incomplete work. */
    private final List<AccountConnection> clients;
    /** One deadline across submission, gates and both replies. */
    private final long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);

    /** @param clients optional clients to interrupt on failure */
    ProbeTasks(AccountConnection... clients) { this.clients=List.of(clients); }

    /** @param action race operation
     * @param <T> result type
     * @return tracked operation */
    <T> Future<T> submit(Callable<T> action) {
        var next=pool.submit(action);
        work.add(next);
        return next;
    }

    /** @param result tracked operation
     * @param <T> result type
     * @return result within the remaining interval
     * @throws Exception on timeout or worker failure */
    <T> T read(Future<T> result) throws Exception {
        return result.get(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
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
