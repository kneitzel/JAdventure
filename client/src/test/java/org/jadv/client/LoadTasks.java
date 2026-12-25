package org.jadv.client;

import java.util.concurrent.*;

/** One monotonic budget across a whole simulated group, including start gates. */
final class LoadTasks implements AutoCloseable {
    /** Virtual threads cannot keep the test process alive. */
    private final ExecutorService pool=Executors.newVirtualThreadPerTaskExecutor();
    /** Shared absolute deadline in nanoseconds. */
    private final long deadline;

    /** Start the group clock.
     * @param seconds permitted phase duration including network overhead */
    LoadTasks(long seconds) { deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds); }

    /** Schedule one participant.
     * @param task participant operation
     * @param <T> result type
     * @return scheduled participant */
    <T> Future<T> submit(Callable<T> task) { return pool.submit(task); }

    /** Wait for the other participants.
     * @param gate participant rendezvous
     * @throws InterruptedException on shutdown
     * @throws TimeoutException if any participant is missing */
    void await(CountDownLatch gate) throws InterruptedException,TimeoutException {
        if (!gate.await(deadline-System.nanoTime(),TimeUnit.NANOSECONDS)) throw new TimeoutException("Load gate");
    }

    /** Retrieve a result before the shared deadline.
     * @param result participant reply
     * @param <T> reply type
     * @return reply within the phase budget
     * @throws Exception on participant failure or timeout */
    <T> T read(Future<T> result) throws Exception {
        return result.get(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
    }

    /** Abort siblings after failures without waiting indefinitely for network I/O. */
    @Override public void close() {
        pool.shutdownNow();
        try {
            if (!pool.awaitTermination(3,TimeUnit.SECONDS)) throw new AssertionError("Load worker shutdown");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new AssertionError(stopped);
        }
    }
}
