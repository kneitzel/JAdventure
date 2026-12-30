package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;

/** Owns active objects and their lookup addresses within one server. */
@Singleton
public final class ObjectManagement {
    /** Existing snapshot loader. */
    private final Persistence persistence;
    /** Requested and derived addresses share an entry while the object is loaded. */
    private final java.util.Map<String, Entry> entries = new HashMap<>();
    /** Temporary address fences while a private run's durable end is established. */
    private final java.util.Map<AreaId, Ending> endings = new HashMap<>();

    /**
     * Use the persistence service for object snapshots.
     * @param persistence snapshot loader
     */
    public ObjectManagement(Persistence persistence) {
        this.persistence = Objects.requireNonNull(persistence, "persistence");
    }

    /**
     * Create a typed link without reading a snapshot.
     * @param address object address
     * @param type expected game object type
     * @param <T> expected game object type
     * @return unresolved ID
     */
    public <T extends GameObject> Id<T> id(String address, Class<T> type) {
        return new Id<>(Id.normalize(address), type, this);
    }

    /**
     * Resolve an address and return a link with the loaded object's own ID.
     * @param address snapshot or active object address
     * @param type expected game object type
     * @param <T> expected game object type
     * @return resolved ID with the shared handle
     * @throws IOException if the snapshot cannot be read or restored
     * @throws ClassCastException if the resolved object has an incompatible type
     */
    public synchronized <T extends GameObject> Id<T> load(String address, Class<T> type) throws IOException {
        Entry entry = findOrLoad(id(address, type));
        var result = new Id<>(entry.id(), type, this);
        result.remember(entry.referenceFor(type), entry.id(), entry.source());
        return result;
    }

    /**
     * Restore an existing area or publish an initial object when no snapshot exists.
     * @param address expected address of a new object
     * @param type expected type of the object
     * @param initial factory for an object which has never been saved
     * @param <T> expected game object type
     * @return the shared active object
     * @throws IOException if a snapshot cannot be restored or the initial object cannot be prepared
     */
    synchronized <T extends GameObject> T loadOrCreate(String address, Class<T> type, InitialObject<T> initial)
            throws IOException {
        Id<T> link = id(address, type);
        try {
            return link.get();
        } catch (NoSuchFileException missing) {
            T object = initial.get();
            if (!link.id().equals(Id.normalize(PersistenceId.getId(object)))) {
                throw new IllegalArgumentException("Initial object does not match " + address);
            }
            return manage(object);
        }
    }

    /**
     * Creates an object whose initial attributes may need stored definitions.
     * @param <T> object type published in the directory
     */
    @FunctionalInterface
    interface InitialObject<T extends GameObject> {
        /**
         * Prepare the object before it can enter the directory.
         * @return initialized object
         * @throws IOException if a required definition cannot be loaded
         */
        T get() throws IOException;
    }

    /**
     * Publish a new, independently addressed runtime object.
     * @param object freshly initialized object
     * @param <T> object type
     * @return the published object
     * @throws IllegalStateException if its address is already active
     * @throws IOException if a private run is ended or its terminal marker is unreadable
     */
    synchronized <T extends GameObject> T manage(T object) throws IOException {
        String address = Id.normalize(PersistenceId.getId(object));
        requireNotEnding(address);
        var validation = object.validate();
        if (!validation.isValid()) {
            throw new IllegalArgumentException("Invalid object at " + address + ": " + validation.problems());
        }
        persistence.requireActive(object);
        if (entries.putIfAbsent(address, new Entry(address, address, new ManagedObjectReference<>(object))) != null) {
            throw new IllegalStateException("Object ID is already active: " + address);
        }
        return object;
    }

    /**
     * Inspect the exact in-memory instance without loading a snapshot.
     * @param address any active address
     * @param type expected type of the current object
     * @param <T> expected game object type
     * @return the currently loaded instance, when present
     */
    synchronized <T extends GameObject> Optional<T> active(String address, Class<T> type) {
        return Optional.ofNullable(entries.get(Id.normalize(address)))
                .flatMap(entry -> entry.reference().reference()).map(type::cast);
    }

    /**
     * Fence the address and its original live instance while committing a terminal marker.
     * @param id exact private run address
     */
    synchronized void beginEnding(AreaId id) {
        endings.computeIfAbsent(id, key -> {
            Instance instance = active(key.value(), Instance.class).orElse(null);
            return new Ending(instance, instance == null ? null : instance.beginDeletion());
        });
    }

    /**
     * Release the fence after the durable result is known.
     * @param id exact private run address
     * @param confirmed whether the terminal marker was stored
     */
    synchronized void resolveEnding(AreaId id, boolean confirmed) {
        Ending ending = endings.remove(id);
        if (ending != null && ending.instance() != null) {
            if (confirmed) {
                ending.instance().confirmDeletion();
            } else {
                ending.instance().cancelDeletion(ending.previous());
            }
        }
    }

    /** @return exact private addresses whose terminal write is unresolved */
    synchronized Set<AreaId> pendingEndings() {
        return Set.copyOf(endings.keySet());
    }

    /** @return detached list of current private loads without any snapshot reads */
    synchronized List<Instance> activeInstances() {
        return entries.values().stream().distinct().flatMap(entry -> entry.reference().reference().stream())
                .filter(Instance.class::isInstance).map(Instance.class::cast).toList();
    }

    /**
     * Refuse a fresh resolution before the durable decision is available.
     * @param address normalized directory address
     * @throws IOException if a private end marker is being written or recovered
     */
    private void requireNotEnding(String address) throws IOException {
        if (address.startsWith("instance:") && endings.keySet().stream().anyMatch(id -> id.value().equals(address))) {
            throw new IOException("Private run is ending: " + address);
        }
    }

    /**
     * Clear an entry only if it still refers to the same terminated instance.
     * @param object confirmed ended area
     */
    void unloadEnded(Area object) {
        String address = Id.normalize(PersistenceId.getId(object));
        synchronized (object) {
            synchronized (this) {
                var entry = entries.get(address);
                if (entry != null && entry.reference().reference().orElse(null) == object) {
                    evict(address, entry);
                }
            }
        }
    }

    /**
     * Clear the shared reference and evict every address for this object.
     * @param address any active address of the object
     */
    public void unload(String address) {
        String normalized = Id.normalize(address);
        Entry entry;
        Area liveArea;
        synchronized (this) {
            entry = entries.get(normalized);
            if (entry == null) {
                return;
            }
            if (!(entry.reference().reference().orElseThrow() instanceof Area area)) {
                evict(normalized, entry);
                return;
            }
            liveArea = area;
        }
        synchronized (liveArea) {
            synchronized (this) {
                evict(normalized, entry);
            }
        }
    }

    /**
     * Evict the observed entry if it still owns the address, while holding the directory monitor.
     * @param address normalized lookup address
     * @param entry original entry from the unload request
     */
    private void evict(String address, Entry entry) {
        if (entries.get(address) == entry) {
            entry.reference().clear();
            entries.values().removeIf(candidate -> candidate == entry);
        }
    }

    /**
     * Fill the caller's handle and obtain the object before it can be unloaded again.
     * @param id caller's link
     * @param <T> expected game object type
     * @return resolved object
     * @throws IOException if loading fails
     */
    synchronized <T extends GameObject> T resolve(Id<T> id) throws IOException {
        Entry entry = findOrLoad(id);
        ManagedObjectReference<T> reference = entry.referenceFor(id.type());
        id.remember(reference, entry.id(), entry.source());
        return reference.reference().orElseThrow();
    }

    /**
     * Find the shared entry or restore and publish it while holding the manager's monitor.
     * @param id requested link
     * @return entry for the live object
     * @throws IOException if restoration fails or a source resolves to a different object
     */
    private Entry findOrLoad(Id<?> id) throws IOException {
        requireNotEnding(id.id());
        Entry entry = entries.get(id.id());
        if (entry != null) {
            requireIdentity(id, entry.id());
            return entry;
        }
        entry = entries.get(id.source());
        if (entry != null && id.id().equals(entry.id())) {
            return entry;
        }

        String source = id.id();
        GameObject object;
        try {
            object = load(source);
        } catch (NoSuchFileException missing) {
            if (source.equals(id.source())) {
                throw missing;
            }
            source = id.source();
            object = load(source);
        }
        id.type().cast(object);
        String canonical = PersistenceId.findId(object).map(Id::normalize).orElse(source);
        requireIdentity(id, canonical);
        entry = entries.get(canonical);
        if (entry == null) {
            entry = new Entry(canonical, source, new ManagedObjectReference<>(object));
        } else if (!entry.id().equals(canonical)) {
            throw new IOException("Object ID is already in use as a lookup address: " + canonical);
        }
        entry.referenceFor(id.type());
        entries.put(canonical, entry);
        entries.put(source, entry);
        return entry;
    }

    /**
     * Load a snapshot or reuse the immutable map of an active area after its map handle was cleared.
     * @param source normalized snapshot address with no reusable directory entry
     * @return definition retained by an active area or newly restored object
     * @throws IOException if the snapshot cannot be read or restored
     */
    private GameObject load(String source) throws IOException {
        if (source.startsWith("map:")) {
            Optional<Map> activeMap = entries.values().stream()
                    .map(entry -> entry.reference().reference().orElseThrow())
                    .filter(Area.class::isInstance)
                    .map(Area.class::cast)
                    .map(Area::map)
                    .filter(map -> map.id().equals(source))
                    .findFirst();
            if (activeMap.isPresent()) {
                return activeMap.orElseThrow();
            }
        }
        return persistence.loadManaged(source.replace(':', '/'), this);
    }

    /**
     * Prevent a saved source address from changing the identity of a previously resolved ID.
     * @param id link with its original source address
     * @param canonical resolved identity
     * @throws IOException if the source now resolves to a different object
     */
    private static void requireIdentity(Id<?> id, String canonical) throws IOException {
        if (id.resolvedOwnIdentity() && !id.id().equals(canonical)) {
            throw new IOException("Snapshot at " + id.source() + " no longer represents " + id.id());
        }
    }

    /**
     * Exact load observed when fencing a private run address.
     * @param instance original in-memory object, absent when the run was unloaded
     * @param previous status to restore if confirmation failed
     */
    private record Ending(Instance instance, GameObject.Status previous) {}

    /**
     * Directory entry for a fully loaded object.
     * @param id object's own address
     * @param source address of the snapshot originally used for loading
     * @param reference shared handle for all lookup addresses
     */
    private record Entry(String id, String source, ManagedObjectReference<GameObject> reference) {
        /**
         * Return the same handle with the caller's checked type.
         * @param type expected game object type
         * @param <T> expected game object type
         * @return shared handle with the requested type
         */
        @SuppressWarnings("unchecked")
        private <T extends GameObject> ManagedObjectReference<T> referenceFor(Class<T> type) {
            type.cast(reference.reference().orElseThrow());
            // The object in a handle can only be cleared, never replaced with a different type.
            return (ManagedObjectReference<T>) (ManagedObjectReference<?>) reference;
        }
    }
}
