package de.jadventure.data.world;

import de.jadventure.application.cluster.ClusterAccess.BookingClosed;
import de.jadventure.application.cluster.ClusterAccess.MaintenanceWindow;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Announce and enforce the cluster's maintenance deadline on the PostgreSQL decision clock.
 *
 * <p>The existing metadata write lock serializes changes to the window and every new affected booking.
 * A deadline prevents new paid travel, commerce and private admission commitments. Existing receipts and
 * resolution of a previously paid journey remain available. Database backup uses the existing runtime
 * exclusion and requires clean stopped assignments and completed journeys.</p>
 */
final class JdbcClusterMaintenance {
    /** Reserved control root for the exact announced window. */
    static final String ADDRESS = "maintenance/world";
    /** Committed travel root whose pending state represents the outstanding original booking. */
    private static final String JOURNEYS = "cluster-journey/";
    /** Every persisted authority slot, including sessions no longer present in PostgreSQL. */
    private static final String ASSIGNMENTS = "assignment/";

    /** Access this operation only through the existing PostgreSQL store. */
    private JdbcClusterMaintenance() { }

    /**
     * Store one announced window or return the original when the same announcement is retried.
     * @param database explicitly selected prepared store
     * @param requested absolute cutoff or empty to close new bookings immediately
     * @return the exact currently announced cutoff and version
     * @throws IOException if a different existing window must first be cleared or the store cannot confirm the write
     */
    static MaintenanceWindow announce(JdbcAttributeStore database, Optional<Instant> requested) throws IOException {
        return database.writeTransaction(connection -> {
            database.metadata(connection, true);
            JdbcClusterDirectory.requirePrepared(connection, database);
            Instant now = database.decisionTime(connection);
            var current = read(database, connection, now);
            if (current.isPresent()) {
                var original = current.orElseThrow();
                if (requested.isEmpty() || requested.filter(original.cutoff()::equals).isPresent()) {
                    return original;
                }
                throw new IOException("A different maintenance window is already announced");
            }
            Instant cutoff = requested.orElse(now);
            if (cutoff.isBefore(now)) {
                throw new IOException("Maintenance cutoff must be in the future or use now");
            }
            var announced = new MaintenanceWindow(UUID.randomUUID(), cutoff, !now.isBefore(cutoff));
            database.writeClusterValue(connection, ADDRESS, new AttributeMap(Map.of("id", announced.id().toString(),
                    "cutoff", announced.cutoff().toString(), "announced", now.toString(), "enabled", true)));
            return announced;
        });
    }

    /**
     * Resume new bookings after the operator reviews the original announced window.
     * @param database explicitly selected prepared store
     * @param id original maintenance identity to clear
     * @throws IOException if the expected window is absent or the database refuses the operation
     */
    static void clear(JdbcAttributeStore database, UUID id) throws IOException {
        database.writeTransaction(connection -> {
            database.metadata(connection, true);
            JdbcClusterDirectory.requirePrepared(connection, database);
            var prior = database.readClusterValue(connection, ADDRESS).orElseThrow(() -> new IOException("No maintenance window"));
            if (!id.toString().equals(prior.require("id", String.class))) {
                throw new IOException("Maintenance identity changed");
            }
            var attributes = new java.util.LinkedHashMap<>(prior.values());
            attributes.put("enabled", false);
            database.writeClusterValue(connection, ADDRESS, new AttributeMap(attributes));
            return null;
        });
    }

    /**
     * Read the current announced cutoff inside the caller's PostgreSQL transaction.
     * @param database existing runtime store
     * @param connection same connection used for the enclosing check
     * @param now PostgreSQL time for this decision
     * @return announced or closed window, if enabled
     * @throws IOException if the control root cannot be read
     * @throws SQLException if access fails
     */
    static Optional<MaintenanceWindow> read(JdbcAttributeStore database, Connection connection, Instant now)
            throws IOException, SQLException {
        return database.readClusterValue(connection, ADDRESS).filter(data -> data.require("enabled", Boolean.class)).map(data -> {
            Instant cutoff = Instant.parse(data.require("cutoff", String.class));
            return new MaintenanceWindow(UUID.fromString(data.require("id", String.class)), cutoff, !now.isBefore(cutoff));
        });
    }

    /**
     * Check the deadline under the same metadata lock as a new booking.
     * @param database current store
     * @param connection exact transaction about to create an original booking
     * @throws BookingClosed if the maintenance cutoff has closed new commitments
     * @throws IOException if the control root cannot be read
     * @throws SQLException if the database cannot check the current time or state
     */
    static void requireBooking(JdbcAttributeStore database, Connection connection) throws IOException, SQLException {
        if (read(database, connection, database.decisionTime(connection)).filter(MaintenanceWindow::closed).isPresent()) {
            throw new BookingClosed();
        }
    }

    /**
     * Report both live and orphaned assignment scopes and unsettled original journeys for a clean stop.
     * @param database explicitly selected prepared store
     * @return bounded operator view of the current window and cleanup still required
     * @throws IOException if the snapshot or live-session evidence cannot be confirmed
     */
    static Status status(JdbcAttributeStore database) throws IOException {
        return database.writeTransaction(connection -> {
            database.metadata(connection, true);
            JdbcClusterDirectory.requirePrepared(connection, database);
            var window = read(database, connection, database.decisionTime(connection));
            int live = 0;
            int obsolete = 0;
            for (var assignment : database.clusterValues(connection, ASSIGNMENTS)) {
                if (!assignment.require("activation", String.class).isEmpty()) {
                    var original = JdbcClusterDirectory.SessionStamp.read(assignment);
                    if (original.isPresent() && original.orElseThrow().alive(connection, database)) {
                        live++;
                    } else {
                        obsolete++;
                    }
                }
            }
            long journeys = database.clusterValues(connection, JOURNEYS).stream()
                    .filter(value -> value.require("state", String.class).equals("PENDING")).count();
            return new Status(window, database.clusterRuntimeSessions(connection), live, obsolete, journeys);
        });
    }

    /**
     * Current operator view of the shutdown prerequisites.
     * @param window original durable announcement, when configured
     * @param runtimeSessions shared runtime leases, including a process which has yet to activate an area
     * @param active assignments whose original PostgreSQL session still holds authority
     * @param obsolete assignments whose original owning session is gone
     * @param pendingPaidJourneys still-unresolved durable travel orders
     */
    record Status(Optional<MaintenanceWindow> window, int runtimeSessions, int active, int obsolete, long pendingPaidJourneys) {
        /** @return whether the reported assignments and bookings are all settled */
        boolean clearForBackup() {
            return runtimeSessions == 0 && active == 0 && obsolete == 0 && pendingPaidJourneys == 0;
        }
    }
}
