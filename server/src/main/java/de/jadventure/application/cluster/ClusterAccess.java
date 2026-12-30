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
     * Inspect this activation for a private node report.
     * @param area optional exact locally configured area to inspect
     * @return bounded status based on the original owning database session
     */
    ControlStatus controlStatus(Optional<AreaId> area);

    /**
     * Confirm the destination place already booked by the existing paid-journey transaction.
     * @param peer authenticated stable source node name selected by TLS
     * @param request original paid journey and the exact expected source and destination activations
     * @return the first durable acknowledgment of the original place
     * @throws ControlRejection if the assignment or booking cannot authorize the acknowledgment
     * @throws IOException if the owning database session cannot complete the operation
     */
    Reservation acknowledge(String peer, ReservationOrder request) throws IOException;

    /** @return private-run routing on the same PostgreSQL assignments and runtime session */
    ClusterRuns privateRuns();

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

    /**
     * Current status for a stable node and its original process.
     * @param node configured stable identity
     * @param activation process incarnation
     * @param ready whether the report contains current ready area authority
     * @param areas private bounded area status rows
     * @param truncated whether some local areas are outside the bounded summary
     * @param maintenance separately announced booking window, when configured
     */
    record ControlStatus(String node, UUID activation, boolean ready, List<Assignment> areas, boolean truncated,
                         Optional<MaintenanceWindow> maintenance) {
        /** Snapshot the detached status rows. */
        public ControlStatus {
            areas = List.copyOf(areas);
        }
    }

    /**
     * Announced database-wide cutoff for new cluster bookings.
     * @param id original operator announcement identity
     * @param cutoff absolute deadline using PostgreSQL time
     * @param closed whether the observed database time reached the deadline
     */
    record MaintenanceWindow(UUID id, Instant cutoff, boolean closed) { }

    /** A new booking reached the confirmed PostgreSQL maintenance deadline. */
    final class BookingClosed extends IllegalArgumentException {
        /** Create the safe rejection carried by ordinary account commands. */
        public BookingClosed() {
            super("CLUSTER_MAINTENANCE");
        }
    }

    /**
     * Exact expected assignment in a private request.
     * @param area current authorized area
     * @param revision positive administrative epoch
     * @param activation exact process requested
     */
    record ControlFence(AreaId area, long revision, UUID activation) {
        /**
         * Validate values before the adapter compares them with durable authority.
         * @throws IllegalArgumentException if the administrative epoch is invalid
         * @throws NullPointerException if area or activation is missing
         */
        public ControlFence {
            java.util.Objects.requireNonNull(area);
            java.util.Objects.requireNonNull(activation);
            if (revision < 1) {
                throw new IllegalArgumentException("Invalid control revision");
            }
        }

        /**
         * Compare the exact scope with a ready database assignment.
         * @param assignment current authoritative assignment
         * @return whether the assignment can authorize this scope
         */
        public boolean matches(Assignment assignment) {
            return assignment.ready() && area.equals(assignment.area()) && revision == assignment.revision()
                    && assignment.activation().filter(activation::equals).isPresent();
        }
    }

    /**
     * Original independent room reservation request between two exact activations.
     * @param order previously committed paid journey
     * @param source expected current source assignment
     * @param destination expected exact destination exclusive authority
     */
    record ReservationOrder(UUID order, ControlFence source, ControlFence destination) {
        /**
         * Require a complete request across distinct areas.
         * @throws IllegalArgumentException if both scopes describe the same area
         * @throws NullPointerException if the request has an absent identity or scope
         */
        public ReservationOrder {
            java.util.Objects.requireNonNull(order);
            java.util.Objects.requireNonNull(source);
            java.util.Objects.requireNonNull(destination);
            if (source.area().equals(destination.area())) {
                throw new IllegalArgumentException("A node acknowledgment must describe a journey");
            }
        }
    }

    /**
     * Durable acknowledgment tied to the original source and destination.
     * @param order original exact travel order
     * @param receipt stable acknowledgment identity
     * @param destination initial assigned destination
     * @param cell committed original destination cell
     * @param until original exclusive reservation deadline
     */
    record Reservation(UUID order, UUID receipt, ControlFence destination,
                       de.jadventure.business.world.area.Map.Cell cell, Instant until) { }

    /** Stable rejections that contain no data from the private database or credentials. */
    enum Refusal {
        /** One of the requested activations no longer holds the exact original area. */
        STALE_ASSIGNMENT,
        /** No matching paid and pending reservation is available. */
        RESERVATION_UNAVAILABLE,
        /** A previously acknowledged original order has a different binding. */
        ORDER_CONFLICT
    }

    /** A private coordination request rejected without making a change. */
    final class ControlRejection extends IOException {
        /** Stable serialization identity for the I/O type. */
        private static final long serialVersionUID = 1L;
        /** Public outcome for a validated private peer. */
        private final Refusal refusal;

        /**
         * Store an explicit safe result without copying database exceptions or input.
         * @param refusal reason for the denial
         */
        public ControlRejection(Refusal refusal) {
            super(refusal.name());
            this.refusal = refusal;
        }

        /** {@return safe outcome suitable for the authenticated response} */
        public Refusal refusal() {
            return refusal;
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
