package org.jadv.server.simulation;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.jadv.server.cluster.Registry;

/** Local single-flight loading and retirement. Only immutable addresses cross this boundary. */
public final class InstanceDirectory {
    /**
     * A released level definition independent of any particular run.
     * @param key stable level key
     * @param version definition version
     */
    public record LevelId(String key,int version) {}

    /**
     * A local entry route. The public route is shared, private routes can run the same definition.
     * @param level selected definition
     * @param route admission key
     */
    public record Destination(LevelId level,String route) {}

    /**
     * A single playthrough.
     * @param value durable identifier independent of the level
     */
    public record InstanceId(UUID value) {}

    /**
     * The only address accepted for a loaded run.
     * @param destination routing key
     * @param instance playthrough
     * @param generation process-local activation number
     */
    public record Activation(Destination destination,InstanceId instance,long generation) {}

    /**
     * A temporary right to use one actor in the given simulation.
     * @param activation controlling activation
     * @param character durable player identity
     * @param visit unique stay, renewed even on re-entry into the same active level
     */
    public record Stay(Activation activation,de.jadventure.world.simulation.model.CharacterId character,UUID visit) {}

    /** Lifecycle independent of activity within a map. */
    enum Phase {
        /** No local activation. */
        UNLOADED,
        /** Route reserved, no simulation yet. */
        LOADING,
        /** Reading and validating authoritative data. */
        INITIALIZING,
        /** Ready for current residents. */
        ACTIVE,
        /** Eligible to expire once the entire grace period has elapsed. */
        IDLE,
        /** Final release under the admission lock. */
        UNLOADING,
        /** Cleanup has not yet been confirmed. */
        FAILED
    }

    /** One shared outcome for all callers that arrived during loading. */
    @lombok.RequiredArgsConstructor
    private static final class Slot {
        /** Immutable admission address. */
        final Activation activation;
        /** Completed only after all initialization steps. */
        final CompletableFuture<Activation> ready=new CompletableFuture<>();
        /** Current lifecycle boundary. */
        Phase phase=Phase.LOADING;
        /** First observed empty instant in milliseconds. */
        long idleAt;
    }

    /** No historical slot survives a completed unload. */
    private final Map<Destination,Slot> slots=new HashMap<>();
    /** Callers waiting for an existing initializer, excluding already active lookups. */
    private int waiting;
    /** Monotonic across eviction and failure. */
    private long generation;
    /** Grace period in milliseconds. */
    private final long grace;

    /**
     * Uses one grace period for all local entry routes.
     * @param seconds configured idle interval
     * @throws IllegalArgumentException on nonpositive intervals
     */
    public InstanceDirectory(int seconds) {
        if (seconds<1) throw new IllegalArgumentException("Leerlauffrist");
        grace=seconds*1000L;
    }

    /**
     * Runs exactly one initializer. It owns private staging data until it returns.
     * @param target admission route
     * @param initialize load, verify and install the simulation as the last action
     * @return the fully initialized address
     * @throws RuntimeException on failed initialization or unresolved retirement
     */
    public Activation acquire(Destination target,Consumer<Activation> initialize) {
        return acquire(target,null,initialize);
    }

    /** Bind a fixed activation to its persistent instance and monotonically increasing term.
     * @param target selected destination
     * @param fixed current owner or null for standalone
     * @param initialize initializer called only for a newly created slot
     * @return ready activation
     * @throws RuntimeException on failed initialization or unresolved retirement */
    Activation acquire(Destination target,Registry.Owner fixed,Consumer<Activation> initialize) {
        return acquire(target,fixed,null,initialize);
    }

    /** @param target selected route
     * @param fixed optional clustered owner
     * @param run durable private identity when the target is a private map
     * @param initialize sandboxed activation construction
     * @return ready activation */
    Activation acquire(Destination target,Registry.Owner fixed,UUID run,Consumer<Activation> initialize) {
        Slot slot;
        boolean owner;
        synchronized (this) {
            slot=slots.get(target);
            owner=slot==null;
            if (owner) {
                slot=new Slot(fixed==null?new Activation(target,new InstanceId(run==null?UUID.randomUUID():run),++generation)
                        :new Activation(target,new InstanceId(fixed.instance()),fixed.term()));
                slots.put(target,slot);
                slot.phase=Phase.INITIALIZING;
            } else if (slot.phase==Phase.FAILED || slot.phase==Phase.UNLOADING) {
                throw new IllegalStateException("Instanz nicht freigegeben.");
            } else if (slot.ready.isDone()) {
                return slot.activation;
            } else waiting++;
        }
        // Never block a competing caller while holding the admission lock.
        if (!owner) {
            try { return slot.ready.join(); }
            finally { synchronized (this) { waiting--; } }
        }
        try {
            initialize.accept(slot.activation);
            synchronized (this) {
                slot.phase=Phase.ACTIVE;
                slot.ready.complete(slot.activation);
            }
            return slot.activation;
        } catch (RuntimeException | Error failure) {
            synchronized (this) {
                slot.phase=Phase.FAILED;
                slot.ready.completeExceptionally(failure);
                slots.remove(target,slot);
            }
            throw failure;
        }
    }

    /**
     * Observes a departure, renewed visit or outstanding obligation.
     * @param address controlling activation
     * @param eligible whether all obligations are settled
     * @param now observed clock in milliseconds
     */
    synchronized void observe(Activation address,boolean eligible,long now) {
        var slot=slots.get(address.destination());
        if (slot==null || !slot.activation.equals(address) ||
                slot.phase!=Phase.ACTIVE && slot.phase!=Phase.IDLE) return;
        if (eligible && slot.phase==Phase.ACTIVE) slot.idleAt=now;
        slot.phase=eligible?Phase.IDLE:Phase.ACTIVE;
    }

    /**
     * Rechecks all obligations inside the final admission barrier.
     * @param address candidate activation
     * @param now milliseconds on the owning clock
     * @param eligible latest state of reservations, visitors and writes
     * @param release remove all local execution references
     * @return whether the run was unloaded
     * @throws RuntimeException on unresolved cleanup, keeping the route quarantined
     */
    synchronized boolean retire(Activation address,long now,BooleanSupplier eligible,Runnable release) {
        var slot=slots.get(address.destination());
        if (slot==null || !slot.activation.equals(address) || slot.phase!=Phase.IDLE || now-slot.idleAt<grace) return false;
        if (!eligible.getAsBoolean()) {
            slot.phase=Phase.ACTIVE;
            return false;
        }
        return unload(address,slot,release);
    }

    /** Discard an unused preparation whose entry transaction did not commit.
     * @param address staged candidate
     * @param eligible whether no live activity uses it
     * @param release remove all prepared references */
    synchronized void discard(Activation address,BooleanSupplier eligible,Runnable release) {
        var slot=slots.get(address.destination());
        if (slot!=null && slot.activation.equals(address) && slot.phase==Phase.IDLE && eligible.getAsBoolean())
            unload(address,slot,release);
    }

    /** @param address matching activation in this directory
     * @param slot authoritative entry
     * @param release remove all execution references
     * @return successful retirement */
    private boolean unload(Activation address,Slot slot,Runnable release) {
        slot.phase=Phase.UNLOADING;
        try {
            release.run();
            slots.remove(address.destination(),slot);
            return true;
        } catch (RuntimeException | Error failure) {
            slot.phase=Phase.FAILED;
            throw failure;
        }
    }

    /**
     * Checks an address without opening the level.
     * @param target lookup key
     * @return current lifecycle phase
     */
    synchronized Phase phase(Destination target) {
        var slot=slots.get(target);
        return slot==null?Phase.UNLOADED:slot.phase;
    }

    /**
     * Counts in-flight builds without requiring access to staged simulations.
     * @return initializing owners and callers waiting for their result
     */
    synchronized String work() {
        return "Aufbau "+slots.values().stream().filter(slot->slot.phase==Phase.INITIALIZING).count()
                +" Wartende "+waiting;
    }

    /**
     * Reports bounded occupancy for operations and repeated unload probes.
     * @return occupied local entry routes
     */
    synchronized int size() { return slots.size(); }
}
