package de.jadventure.application.world;

import java.util.Optional;

/**
 * Shared handle to one loaded Java object, which can be cleared once that load is released.
 *
 * <p>Read {@link #reference()} to observe this load without I/O. Use {@link Id#get()} to resolve
 * again after the handle has been cleared.</p>
 *
 * @param <T> type of the loaded object
 * @see ObjectManagement
 */
public final class ManagedObjectReference<T> {
    /** Currently loaded object, cleared by its manager on unload. */
    private volatile Optional<T> reference;

    /**
     * Create a handle for a fully restored object.
     * @param object active object
     */
    ManagedObjectReference(T object) {
        reference = Optional.of(object);
    }

    /**
     * Inspect the current object without loading anything.
     * @return the object at the time of the read, or empty once this handle has been cleared
     */
    public Optional<T> reference() {
        return reference;
    }

    /** Release the active object after operations synchronized on this handle finish. */
    synchronized void clear() {
        reference = Optional.empty();
    }
}
