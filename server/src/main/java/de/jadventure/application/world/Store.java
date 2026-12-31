package de.jadventure.application.world;

import de.jadventure.application.cluster.ClusterAccess;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Reads and writes complete attribute snapshots at storage addresses.
 *
 * <p>The caller supplies the address in the storage form, such as {@code player/robin}, and
 * the entire {@link AttributeMap}. {@link Persistence} handles restoration and validation.
 * Adapters handle encoding, lookup and durability. Report an absent snapshot using
 * {@link java.nio.file.NoSuchFileException} so callers can distinguish initial creation from
 * a failed read of existing data.</p>
 *
 * <h2>Atomic changes and retirement</h2>
 * <p>Use {@link #save(String, AttributeMap)} for a single snapshot. A store that supports
 * {@link #saveAll(Map, Set)} commits all updates and retirements as one change. A version
 * conflict rejects the whole batch. An address already enrolled in atomic updates must
 * advance its saved {@linkplain AttributeMap#snapshotVersion() version} by one on each batch
 * update. A communication failure may leave the caller uncertain whether the batch committed.</p>
 *
 * <p>Retirement permanently hides an exact address, including any earlier contents that would
 * otherwise be readable. {@link #savedAddresses(String)} lists saved data for one type without
 * bundled definitions or retired addresses. Adapters without support for one of these optional
 * operations report it through {@link IOException}.</p>
 *
 * @see Persistence
 */
public interface Store {
    /**
     * Expose the cluster authority associated with this store.
     * @return explicitly configured cluster authority, when this store owns one
     */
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
     * Commit a batch of snapshots atomically with the version checks described above.
     * @param snapshots complete snapshots by their ordinary save addresses
     * @throws IOException if the store cannot perform an atomic commit or a snapshot has changed
     */
    default void saveAll(Map<String, AttributeMap> snapshots) throws IOException {
        throw new IOException("This store does not support atomic snapshot batches");
    }

    /**
     * Atomically commit a new merchant sale, swap or restitution payment.
     * A cluster adapter enforces its current booking cutoff in the same transaction. Callers must
     * resolve an original receipt before requesting a new commit. Standalone stores use the normal batch semantics.
     * @param snapshots complete versioned ownership, stock, wallet or receipt snapshots
     * @throws IOException if the store cannot confirm the batch
     * @throws ClusterAccess.BookingClosed if the cluster no longer accepts new commitments
     */
    default void saveCommerce(Map<String, AttributeMap> snapshots) throws IOException {
        saveAll(snapshots);
    }

    /**
     * Atomically publish complete snapshots and permanently retire the supplied addresses.
     * @param snapshots complete versioned updates by address
     * @param retired exact addresses whose previous contents must never become visible again
     *                and which must be disjoint from the updated addresses
     * @throws IOException if the store cannot perform the operation or a snapshot has changed
     */
    default void saveAll(Map<String, AttributeMap> snapshots, Set<String> retired) throws IOException {
        if (!retired.isEmpty()) {
            throw new IOException("This store does not support retired snapshot addresses");
        }
        saveAll(snapshots);
    }

    /**
     * Publish a batch only while all listed owner addresses still exist in the same store transaction.
     * @param snapshots complete changed snapshots
     * @param required exact still-live owner snapshot addresses
     * @throws IOException if a required owner retired or the batch cannot be committed atomically
     */
    default void saveForOwners(Map<String, AttributeMap> snapshots, Set<String> required) throws IOException {
        if (!required.isEmpty()) {
            throw new IOException("This store does not support atomically checking reward owners");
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
     * @throws java.nio.file.NoSuchFileException if no snapshot is available at the address
     * @throws IOException if loading or decoding fails
     */
    AttributeMap load(String id) throws IOException;
}
