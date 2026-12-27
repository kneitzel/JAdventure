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
    <T> Future<T> submit(Callable<T> task) {
        return pool.submit(()->{
            var value=task.call();
            if (System.nanoTime()-deadline>0) throw new TimeoutException("Load completion");
            return value;
        });
    }

    /** Collect the first failure immediately, even when an earlier task is still asleep.
     * @param tasks concurrent operations with no result
     * @throws Exception on a failed task or expiry of the group's deadline */
    void run(java.util.List<Callable<Void>> tasks) throws Exception {
        var completions=new ExecutorCompletionService<Void>(pool);
        for (var task:tasks) completions.submit(task);
        for (int i=0;i<tasks.size();i++) {
            var next=completions.poll(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
            if (next==null || System.nanoTime()-deadline>0) throw new TimeoutException("Load completion");
            next.get();
        }
    }

    /** Wait for the other participants.
     * @param gate participant rendezvous
     * @throws InterruptedException on shutdown
     * @throws TimeoutException if any participant is missing */
    void await(CountDownLatch gate) throws InterruptedException,TimeoutException {
        long remaining=deadline-System.nanoTime();
        if (remaining<=0 || !gate.await(remaining,TimeUnit.NANOSECONDS) || deadline-System.nanoTime()<=0)
            throw new TimeoutException("Load gate");
    }

    /** Retrieve a result before the shared deadline.
     * @param result participant reply
     * @param <T> reply type
     * @return reply within the phase budget
     * @throws Exception on participant failure or timeout */
    <T> T read(Future<T> result) throws Exception {
        try {
            return result.get(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof TimeoutException late) throw late;
            throw failed;
        }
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
