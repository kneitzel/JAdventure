package de.jadventure.application.world;

import java.util.Optional;

/**
 * Shared handle for one loaded object. Unloading clears every holder's handle.
 * @param <T> type of the loaded object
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
     * @return object while this handle is active
     */
    public Optional<T> reference() {
        return reference;
    }

    /** Release the active object after operations synchronized on this handle finish. */
    synchronized void clear() {
        reference = Optional.empty();
    }
}
