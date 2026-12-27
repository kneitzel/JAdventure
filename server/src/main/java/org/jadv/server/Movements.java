package org.jadv.server;

import java.util.ArrayList;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Higher priority decisions for a turn, owned by the session lifecycle coordinator. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Movements {
    /**
     * Reservation on a particular level grid.
     * @param loop origin
     * @param target logical step
     * @param travel true for inter-level transfer
     * @param decision operation and transport completion
     */
    private record Entry(LevelLoop loop,long target,boolean travel,FutureTask<?> decision) {}
    /** Fixed budget across levels, with admission order within each rank. */
    private final ArrayList<Entry> pending=new ArrayList<>();

    /**
     * Hold a lifecycle decision for the same cutoff as ordinary movement.
     * @param loop controlling visit
     * @param travel crossing before local intervention
     * @param work verified action
     * @param <T> individual response type
     * @return transport result
     * @throws IllegalStateException if admission fails
     */
    <T> FutureTask<T> submit(LevelLoop loop,boolean travel,Supplier<T> work) {
        if (pending.size()>=256) throw new IllegalStateException("Übergänge ausgelastet.");
        var task=new FutureTask<T>(work::get);
        pending.add(new Entry(loop,loop.hold(),travel,task));
        return task;
    }

    /** Settle valid crossings first. A rejection leaves the original visit eligible for local movement. */
    void apply() {
        var due=pending.stream().filter(entry->entry.loop.ready(entry.target))
                .sorted(java.util.Comparator.comparing(Entry::travel).reversed()).toList();
        for (var entry:due) {
            pending.remove(entry);
            try { entry.decision.run(); }
            finally { entry.loop.release(entry.target); }
        }
    }

    /** Reject unstarted operations during shutdown. */
    void close() {
        for (var entry:pending) {
            entry.decision.cancel(false);
            entry.loop.release(entry.target);
        }
        pending.clear();
    }

    /** Inspect admitted work under the session monitor.
     * @return pending decisions */
    int size() { return pending.size(); }

    /**
     * Wait without the session monitor or any execution lock.
     * @param task reserved completion
     * @param <T> individual response type
     * @return confirmed result
     * @throws IllegalStateException on timeout, shutdown or interruption
     * @throws RuntimeException for a rejected request
     */
    static <T> T await(FutureTask<T> task) {
        try { return task.get(8,TimeUnit.SECONDS); }
        catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Übergang unterbrochen.",stopped);
        } catch (java.util.concurrent.ExecutionException failure) {
            if (failure.getCause() instanceof RuntimeException cause) throw cause;
            if (failure.getCause() instanceof Error error) throw error;
            throw new IllegalStateException("Übergang fehlgeschlagen.",failure);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.CancellationException stopped) {
            throw new IllegalStateException("Übergang nicht bestätigt.",stopped);
        } finally { task.cancel(false); }
    }
}
