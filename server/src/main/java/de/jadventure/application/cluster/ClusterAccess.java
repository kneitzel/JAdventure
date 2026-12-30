package de.jadventure.application.cluster;

import de.jadventure.business.world.area.AreaId;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Define the server's port for durable area assignments and ownership fences.
 *
 * <p>Find the active assignment and coordinate time-sensitive work using the cluster clock. During activation,
 * initialize the configured area set before permitting gameplay. Perform work through {@link #during(AreaId,
 * Operation)} to tie it to the authority of this activation. Stop the activation when the server relinquishes the
 * areas.</p>
 */
public interface ClusterAccess {
    /**
     * Load the operator's confirmed assignment without granting simulation authority.
     * @param area exact persistent zone or instance address
     * @return existing ordered assignment if the operator configured it
     * @throws IOException if the registry could not be read
     */
    Optional<Assignment> assignment(AreaId area) throws IOException;

    /**
     * Read the shared time used to authorize the same journey on either node.
     * @return the PostgreSQL decision clock
     * @throws IOException if the runtime session cannot confirm the time
     */
    Instant now() throws IOException;

    /** @return default local public entry, if the operator assigned one to this node */
    Optional<AreaId> startArea();

    /**
     * Reserve every selected area, initialize its confirmed state, and then admit operations.
     * @param areas exactly configured routes on this process
     * @param initialize loaders for those approved routes
     * @throws IOException if any route cannot be assigned or initialized
     */
    void activate(List<AreaId> areas, Operation<Void> initialize) throws IOException;

    /**
     * Check the current authority and use its original fence for every following write.
     * @param area current authorized area
     * @param operation current in-process action
     * @param <T> normal action result
     * @return that action's result
     * @throws IOException if this activation no longer owns the area or the action cannot complete
     */
    <T> T during(AreaId area, Operation<T> operation) throws IOException;

    /**
     * Release active assignments still belonging to this exact process.
     * @throws IOException if the releases could not be confirmed
     */
    void stop() throws IOException;

    /**
     * One durable route assignment. A revision and activation must match before publishing changes.
     * @param area exact saved area
     * @param node stable operator-provided server name
     * @param revision positive administrative epoch
     * @param activation process instance which reserved the assignment
     * @param ready whether the reserving process confirmed the loaded area
     */
    record Assignment(AreaId area, String node, long revision, Optional<UUID> activation, boolean ready) {
        /**
         * Validate the persisted route identity and epoch on all entry points.
         * @throws IllegalArgumentException if the node or revision is invalid
         */
        public Assignment {
            if (!node.matches("[a-z][a-z0-9-]{0,62}") || revision < 1 || ready && activation.isEmpty()) {
                throw new IllegalArgumentException("Invalid cluster node or assignment revision");
            }
        }
    }

    /** Existing application operation executed with one checked PostgreSQL write fence. */
    @FunctionalInterface
    interface Operation<T> {
        /**
         * Perform the authorized operation.
         * @return normal operation result
         * @throws IOException if execution fails
         */
        T run() throws IOException;
    }
}
