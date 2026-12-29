package org.jadv.server.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Higher priority decisions for a turn, owned by the session lifecycle coordinator. */
@lombok.NoArgsConstructor
public final class Movements {
    /**
     * Reservation on a particular level grid.
     * @param loop origin
     * @param target logical step
     * @param travel quiet legacy crossing before an intervention
     * @param decision operation and transport completion
     */
    private record Entry(LevelLoop loop,long target,boolean travel,FutureTask<?> decision) {}
    /** Decision whose source turn may run before the lifecycle coordinator. */
    private record Crossing(LevelLoop loop,LevelLoop.Ticket marker,FutureTask<?> decision) {}
    /** Fixed budget across levels, with admission order within each rank. */
    private final ArrayList<Entry> pending=new ArrayList<>();
    private final ArrayList<Crossing> crossings=new ArrayList<>();

    /**
     * Hold a lifecycle decision for the same cutoff as ordinary movement.
     * @param loop controlling visit
     * @param travel quiet legacy crossing before local intervention
     * @param work verified action
     * @param <T> individual response type
     * @return transport result
     * @throws IllegalStateException if admission fails
     */
    public <T> FutureTask<T> submit(LevelLoop loop,boolean travel,Supplier<T> work) {
        requireCapacity();
        var task=new FutureTask<T>(work::get);
        pending.add(new Entry(loop,loop.hold(),travel,task));
        return task;
    }

    /** Reserve a physical crossing after the selected source turn has settled.
     * @param loop controlling visit
     * @param connection original session
     * @param work verified lifecycle operation
     * @param <T> individual response type
     * @return transport result */
    public <T> FutureTask<T> submitCrossing(LevelLoop loop,java.util.UUID connection,Supplier<T> work) {
        requireCapacity();
        var marker=loop.acceptCrossing(connection);
        var task=new FutureTask<T>(()->{
            try { marker.result().join(); }
            catch (java.util.concurrent.CompletionException failure) {
                throw new IllegalStateException("Übergang nicht bestätigt.",failure.getCause());
            }
            return work.get();
        });
        crossings.add(new Crossing(loop,marker,task));
        return task;
    }

    /** Share the existing bounded queue budget across both movement phases. */
    private void requireCapacity() {
        if (size()>=256) throw new IllegalStateException("Übergänge ausgelastet.");
    }

    /** Settle local interventions before the ordinary input batch. */
    public void apply() {
        var due=pending.stream().filter(entry->entry.loop.ready(entry.target))
                .sorted(java.util.Comparator.comparing(Entry::travel).reversed()).toList();
        for (var entry:due) {
            pending.remove(entry);
            try { entry.decision.run(); }
            finally { entry.loop.release(entry.target); }
        }
    }

    /** Apply crossings after the source turns and their rewards have published.
     * @param durable whether storage can presently settle new decisions */
    public void applyCrossings(boolean durable) {
        for (var entry:List.copyOf(crossings)) {
            if (!entry.decision.isCancelled() && !entry.marker.result().isCompletedExceptionally()
                    && (!durable || !entry.marker.result().isDone())) continue;
            crossings.remove(entry);
            try { entry.decision.run(); }
            finally { entry.loop.releaseCrossing(entry.marker); }
        }
    }

    /** Reject unstarted operations during shutdown. */
    public void close() {
        for (var entry:pending) {
            entry.decision.cancel(false);
            entry.loop.release(entry.target);
        }
        pending.clear();
        for (var entry:crossings) {
            entry.decision.cancel(false);
            entry.loop.releaseCrossing(entry.marker);
        }
        crossings.clear();
    }

    /** Inspect admitted work under the session monitor.
     * @return pending decisions */
    public int size() { return pending.size()+crossings.size(); }

    /**
     * Wait without the session monitor or any execution lock.
     * @param task reserved completion
     * @param <T> individual response type
     * @return confirmed result
     * @throws IllegalStateException on timeout, shutdown or interruption
     * @throws RuntimeException for a rejected request
     */
    public static <T> T await(FutureTask<T> task) {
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
