package de.jadventure.application.world;

import de.jadventure.application.cluster.ClusterAccess;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Storage port for snapshots addressed by ID.
 */
public interface Store {
    /** @return explicitly configured cluster authority, when this store owns one */
    default Optional<ClusterAccess> cluster() {
        return Optional.empty();
    }

    /**
     * Write a snapshot under an ID.
     *
     * @param id         snapshot address
     * @param attributes complete saved object
     * @throws IOException if writing fails
     */
    void save(String id, AttributeMap attributes) throws IOException;

    /**
     * Publish all supplied snapshots as one durable change or publish none of them on a write failure.
     * An already enrolled address must advance its snapshot version by one.
     * @param snapshots complete snapshots by their ordinary save addresses
     * @throws IOException if the store cannot perform an atomic commit or a snapshot has changed
     */
    default void saveAll(Map<String, AttributeMap> snapshots) throws IOException {
        throw new IOException("This store does not support atomic snapshot batches");
    }

    /**
     * Atomically publish complete snapshots and permanently retire the supplied addresses.
     * @param snapshots complete versioned updates by address
     * @param retired exact addresses whose previous contents must never become visible again
     * @throws IOException if the store cannot perform the operation or a snapshot has changed
     */
    default void saveAll(Map<String, AttributeMap> snapshots, Set<String> retired) throws IOException {
        if (!retired.isEmpty()) {
            throw new IOException("This store does not support retired snapshot addresses");
        }
        saveAll(snapshots);
    }

    /**
     * Enumerate currently readable saved addresses of one type in local storage.
     * @param type first address segment
     * @return detached saved addresses, excluding bundled definitions and retired entries
     * @throws IOException if saved addresses cannot be enumerated
     */
    default Set<String> savedAddresses(String type) throws IOException {
        throw new IOException("This store does not support saved address enumeration");
    }

    /**
     * Read the snapshot at an ID.
     *
     * @param id snapshot address
     * @return decoded attribute map
     * @throws IOException if loading or decoding fails
     */
    AttributeMap load(String id) throws IOException;
}
