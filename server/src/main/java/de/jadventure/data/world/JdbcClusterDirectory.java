package de.jadventure.data.world;

import de.jadventure.application.cluster.ClusterAccess;
import de.jadventure.application.cluster.ClusterRuns;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Record assigned areas and fenced activations in the shared PostgreSQL store.
 *
 * <p>A changed assignment has a new revision. A process activates its expected areas and may act on them while it owns
 * the recorded fences. Use {@link #during(AreaId, Operation)} to carry that authority into a checked world operation.
 * The implementation uses database time for shared deadlines.</p>
 */
final class JdbcClusterDirectory implements ClusterAccess {
    /** Persisted profile marker prevents starting the standalone runtime on a prepared cluster database. */
    static final String PROFILE = "cluster/profile";
    /** Area ownership records in the same SQL transaction as ordinary snapshot changes. */
    private static final String PREFIX = "assignment/";
    /** Operational acknowledgments written only with both original fences checked. */
    private static final String ACKNOWLEDGMENTS = "node-reservation/";
    /** Maximum area rows in an operator's unfiltered private status. */
    private static final int STATUS_LIMIT = 40;
    /** Database adapter and its atomic metadata lock. */
    private final JdbcAttributeStore database;
    /** Exact configured node identity. */
    private final String node;
    /** Unique incarnation of this server process. */
    private final UUID process = UUID.randomUUID();
    /** Locally initialized authority, accepted only while the matching durable fence is present. */
    private final Map<AreaId, Assignment> active = new ConcurrentHashMap<>();
    /** Application operations run synchronously in their own scoped worker. */
    private final ThreadLocal<Assignment> fence = new ThreadLocal<>();
    /** Private placement on the same connection and assignments. */
    private final JdbcRunDirectory runs;
    /** First locally assigned public area, selected by the ordered startup configuration. */
    private volatile Optional<AreaId> start = Optional.empty();
    /** Activation is reserved before load and usable only after all definitions were checked. */
    private volatile boolean ready;

    /**
     * Construct the adapter after excluding standalone writers.
     * @param database the checked PostgreSQL database
     * @param node stable assigned node identity
     */
    JdbcClusterDirectory(JdbcAttributeStore database, String node) {
        if (!node.matches("[a-z][a-z0-9-]{0,62}")) {
            throw new IllegalArgumentException("Invalid cluster node");
        }
        this.database = database;
        this.node = node;
        this.runs = new JdbcRunDirectory(this, database, node, process);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Assignment> assignment(AreaId area) throws IOException {
        return database.transaction(connection -> read(connection, area));
    }

    /**
     * Assign a route at the exact administrative revision and permanently fence its old process.
     * @param database selected prepared database
     * @param area original area
     * @param node newly selected stable node
     * @param expected known revision, zero for an unassigned area
     * @return committed inactive assignment ready for verified local startup
     * @throws IOException if the registry rejects an obsolete decision
     */
    static Assignment assign(JdbcAttributeStore database, AreaId area, String node, long expected) throws IOException {
        return database.transaction(connection -> {
            database.metadata(connection, true);
            requirePrepared(connection, database);
            JdbcClusterTransfer.requireWritable(database, connection, area);
            String source = area.zoneMapId().orElseGet(area::value).replace(':', '/');
            if (database.readClusterValue(connection, source).isEmpty()) {
                throw new IOException("Assignment requires an imported map or saved instance: " + area.value());
            }
            var prior = database.readClusterValue(connection, address(area)).map(value -> decode(area, value));
            if (prior.map(Assignment::revision).orElse(0L) != expected) {
                throw new IOException("Assignment revision changed");
            }
            var next = new Assignment(area, node, Math.incrementExact(expected), Optional.empty(), false);
            database.writeClusterValue(connection, address(area), encode(next));
            return next;
        });
    }

    /** {@inheritDoc} */
    @Override
    public Instant now() throws IOException {
        return database.writeTransaction(database::decisionTime);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<AreaId> startArea() {
        return start;
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void activate(List<AreaId> areas, Operation<Void> initialize) throws IOException {
        if (areas.isEmpty() || areas.stream().distinct().count() != areas.size()) {
            throw new IllegalArgumentException("Choose distinct assigned areas before cluster startup");
        }
        var assigned = database.writeTransaction(connection -> {
            database.metadata(connection, true);
            var initialized = new ArrayList<Assignment>();
            var session = SessionStamp.current(connection);
            for (AreaId area : areas) {
                JdbcClusterTransfer.requireWritable(database, connection, area);
                var old = read(connection, area).filter(value -> value.node().equals(node) && value.activation().isEmpty())
                        .orElseThrow(() -> new IOException("Area is already active or assigned to another node: " + area.value()));
                var current = new Assignment(area, node, Math.incrementExact(old.revision()), Optional.of(process), false);
                database.writeClusterValue(connection, address(area), encode(current, session));
                initialized.add(current);
            }
            return List.copyOf(initialized);
        });
        assigned.forEach(value -> active.put(value.area(), value));
        try {
            initialize.run();
            var initialized = database.writeTransaction(connection -> {
                database.metadata(connection, true);
                var published = new ArrayList<Assignment>();
                var session = SessionStamp.current(connection);
                for (Assignment assignment : assigned) {
                    if (read(connection, assignment.area()).filter(assignment::equals).isEmpty()) {
                        throw new IOException("Area initialization was fenced by a newer activation");
                    }
                    var current = new Assignment(assignment.area(), node, assignment.revision(), assignment.activation(), true);
                    database.writeClusterValue(connection, address(current.area()), encode(current, session));
                    published.add(current);
                }
                return List.copyOf(published);
            });
            initialized.forEach(value -> active.put(value.area(), value));
            start = areas.stream().filter(area -> area.zoneMapId().isPresent()).findFirst();
            ready = true;
        } catch (IOException | RuntimeException failure) {
            try {
                stop();
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /** {@inheritDoc} */
    @Override
    public <T> T during(AreaId area, Operation<T> operation) throws IOException {
        Assignment current = active.get(area);
        if (!ready || current == null) {
            throw new IOException("Area is not authorized by this activation");
        }
        verify(current);
        Assignment previous = fence.get();
        if (previous != null && !previous.equals(current)) {
            throw new IOException("Operation crosses an assigned area without a confirmed handoff");
        }
        fence.set(current);
        try {
            T result = operation.run();
            verify(current);
            return result;
        } finally {
            if (previous == null) {
                fence.remove();
            } else {
                fence.set(previous);
            }
        }
    }

    /**
     * Confirm this scope on the same locked SQL transaction as the original write.
     * @param connection current JDBC write transaction
     * @param snapshots complete changed root attributes
     * @param retired roots requested to be permanently removed
     * @throws IOException if an activation was revoked or the write crosses its scope
     * @throws SQLException if the exact committed assignment cannot be read
     */
    void verifyWrite(Connection connection, Map<String, AttributeMap> snapshots, Set<String> retired) throws IOException, SQLException {
        Assignment expected = fence.get();
        var changed = new ArrayList<>(snapshots.keySet());
        changed.addAll(retired);
        for (String id : changed) {
            if (id.startsWith(PREFIX) || id.startsWith(ACKNOWLEDGMENTS) || JdbcRunDirectory.controlRoot(id) || JdbcClusterTransfer.controlRoot(id)
                    || id.equals(JdbcClusterMaintenance.ADDRESS) || id.equals(PROFILE)) {
                throw new IOException("Cluster registry changes require the operator route");
            }
            if (id.startsWith("accounts/") && expected == null) {
                continue;
            }
            if (expected == null || (id.startsWith("zone/") || id.startsWith("instance/"))
                    && !id.equals(expected.area().value().replace(':', '/'))) {
                throw new IOException("Cluster write has no matching area authorization");
            }
        }
        if (expected == null) {
            return;
        }
        if (read(connection, expected.area()).filter(expected::equals).isEmpty()) {
            throw new IOException("Cluster write was fenced by a newer activation");
        }
        for (var entry : snapshots.entrySet()) {
            if (entry.getKey().startsWith("cluster-journey/")) {
                verifyJourney(connection, expected, entry.getKey(), entry.getValue(), snapshots);
            }
            if (entry.getKey().startsWith("player/")) {
                verifyPlayer(connection, expected, entry.getKey(), entry.getValue(), snapshots);
            }
        }
    }

    /**
     * Check the destination reservation or the single terminal disposition against the same committed scope.
     * @param connection current locked SQL transaction
     * @param permit confirmed writing activation
     * @param address original journey address
     * @param journey proposed disposition
     * @param snapshots original complete atomic batch
     * @throws IOException if the target or exact booking is no longer authorized
     * @throws SQLException if a coordination root cannot be read
     */
    private void verifyJourney(Connection connection, Assignment permit, String address, AttributeMap journey,
                               Map<String, AttributeMap> snapshots) throws IOException, SQLException {
        String character = journey.require("character", String.class);
        var source = location(journey, "source");
        var arrival = location(journey, "arrival");
        var player = snapshots.get("player/" + character);
        var saved = database.readClusterValue(connection, address);
        if (player == null) {
            throw new IOException("A journey requires its original player in the same booking");
        }
        String state = journey.require("state", String.class);
        if (state.equals("PENDING")) {
            JdbcClusterMaintenance.requireBooking(database, connection);
            if (!permit.area().equals(source.areaId()) || !location(player, "location").equals(arrival) || saved.isPresent()
                    || snapshots.get("wallet/" + character) == null) {
                throw new IOException("Invalid cluster departure booking");
            }
            long revision = journey.require("targetRevision", BigInteger.class).longValueExact();
            if (read(connection, arrival.areaId()).filter(value -> value.revision() == revision && value.ready()).isEmpty()) {
                throw new IOException("Destination assignment changed before departure");
            }
            Instant bookedAt = Instant.parse(journey.require("departedAt", String.class));
            Instant current = database.decisionTime(connection);
            if (current.isBefore(bookedAt) || !current.isBefore(bookedAt.plusSeconds(30))) {
                throw new IOException("Cluster departure authorization expired before booking");
            }
            if (database.hasReservation(connection, arrival, address)) {
                throw new IOException("The destination cell has another active reservation");
            }
            return;
        }
        var original = saved.orElseThrow(() -> new IOException("No original in-transit booking"));
        var actual = location(player, "location");
        if (!original.require("state", String.class).equals("PENDING") || !original.require("character", String.class).equals(character)
                || !location(original, "source").equals(source) || !location(original, "arrival").equals(arrival)
                || !original.require("cost", BigInteger.class).equals(journey.require("cost", BigInteger.class))
                || !original.require("departedAt", String.class).equals(journey.require("departedAt", String.class))
                || !original.require("targetRevision", BigInteger.class).equals(journey.require("targetRevision", BigInteger.class))
                || !actual.equals(location(journey, "settledAt"))) {
            throw new IOException("Journey disposition does not match the original checkout");
        }
        Instant recoverAt = Instant.parse(original.require("departedAt", String.class)).plusSeconds(60);
        boolean refund = !database.decisionTime(connection).isBefore(recoverAt);
        if (!refund && state.equals("ARRIVED") && permit.area().equals(arrival.areaId()) && actual.areaId().equals(arrival.areaId())
                && !database.hasReservation(connection, actual, address)) {
            return;
        }
        if (!refund || !state.equals("REFUNDED") || !permit.area().equals(source.areaId()) || !actual.areaId().equals(source.areaId())
                || snapshots.get("wallet/" + character) == null) {
            throw new IOException("Invalid cluster journey settlement");
        }
    }

    /**
     * Keep each character in the area that currently has its saved authority unless the same batch contains a handoff.
     * @param connection current write transaction
     * @param permit confirmed writing activation
     * @param address authorized character snapshot
     * @param value staged player attributes
     * @param snapshots original complete atomic batch
     * @throws IOException if the player's current authority belongs elsewhere
     * @throws SQLException if the saved authority cannot be read
     */
    private void verifyPlayer(Connection connection, Assignment permit, String address, AttributeMap value,
                              Map<String, AttributeMap> snapshots) throws IOException, SQLException {
        var saved = database.readClusterValue(connection, address);
        var destination = location(value, "location").areaId();
        AreaId previous = saved.filter(data -> data.values().containsKey("location"))
                .map(data -> location(data, "location").areaId()).orElse(permit.area());
        if (permit.area().equals(previous) && permit.area().equals(destination)) {
            return;
        }
        String character = address.substring("player/".length());
        boolean matchingJourney = snapshots.entrySet().stream().filter(entry -> entry.getKey().startsWith("cluster-journey/"))
                .map(Map.Entry::getValue).anyMatch(journey -> journey.require("character", String.class).equals(character));
        if (!matchingJourney) {
            throw new IOException("Saved character is assigned to another area");
        }
    }

    /** Read the typed position embedded in the player or journey snapshot. */
    private static PlayerLocation location(AttributeMap attributes, String field) {
        return PlayerLocation.read(attributes.require(field, AttributeMap.class));
    }

    /** {@inheritDoc} */
    @Override
    public ControlStatus controlStatus(Optional<AreaId> area) {
        var scope = active.values().stream().filter(assignment -> area.map(assignment.area()::equals).orElse(true))
                .sorted(java.util.Comparator.comparing(value -> value.area().value())).limit(STATUS_LIMIT + 1).toList();
        boolean truncated = scope.size() > STATUS_LIMIT;
        var selected = scope.stream().limit(STATUS_LIMIT).toList();
        try {
            return database.writeTransaction(connection -> {
                var session = SessionStamp.current(connection);
                boolean owning = ready && database.ownsClusterRuntime(connection, session.pid(), session.started());
                var status = new ArrayList<Assignment>();
                for (Assignment expected : selected) {
                    boolean current = owning && read(connection, expected.area()).filter(expected::equals).isPresent();
                    status.add(current ? expected : unavailable(expected));
                }
                var window = JdbcClusterMaintenance.read(database, connection, database.decisionTime(connection));
                return new ControlStatus(node, process, status.stream().anyMatch(Assignment::ready), status, truncated, window);
            });
        } catch (IOException failure) {
            var rows = selected.stream().map(JdbcClusterDirectory::unavailable).toList();
            return new ControlStatus(node, process, false, rows, truncated, Optional.empty());
        }
    }

    /** {@inheritDoc} */
    @Override
    public Reservation acknowledge(String peer, ReservationOrder request) throws IOException {
        Assignment local = active.get(request.destination().area());
        if (!ready || local == null || !request.destination().matches(local)) {
            throw new ControlRejection(Refusal.STALE_ASSIGNMENT);
        }
        return database.writeTransaction(connection -> {
            database.metadata(connection, true);
            requireControlFence(connection, peer, request.source());
            requireControlFence(connection, node, request.destination());
            String key = ACKNOWLEDGMENTS + request.order();
            var existing = database.readClusterValue(connection, key);
            if (existing.isPresent()) {
                return originalAcknowledgment(request, existing.orElseThrow());
            }
            var journey = database.readClusterValue(connection, "cluster-journey/" + request.order())
                    .orElseThrow(() -> new ControlRejection(Refusal.RESERVATION_UNAVAILABLE));
            var source = location(journey, "source");
            var arrival = location(journey, "arrival");
            Instant until = Instant.parse(journey.require("departedAt", String.class)).plusSeconds(30);
            if (!journey.require("state", String.class).equals("PENDING") || !source.areaId().equals(request.source().area())
                    || !arrival.areaId().equals(request.destination().area())
                    || journey.require("targetRevision", BigInteger.class).longValueExact() != request.destination().revision()
                    || !database.decisionTime(connection).isBefore(until)) {
                throw new ControlRejection(Refusal.RESERVATION_UNAVAILABLE);
            }
            UUID receipt = UUID.randomUUID();
            database.writeClusterValue(connection, key, new AttributeMap(Map.of(
                    "source", fenceAttributes(request.source()), "destination", fenceAttributes(request.destination()),
                    "receipt", receipt.toString(), "cell", arrival.cell().attributes(), "until", until.toString())));
            return new Reservation(request.order(), receipt, request.destination(), arrival.cell(), until);
        });
    }

    /**
     * Check an assignment and its exact original owning database session under the metadata write lock.
     * @param connection current locked coordination transaction
     * @param expectedNode trusted peer name or local node name
     * @param fence requested revision and process
     * @throws IOException if the stored row or its authority is unavailable
     * @throws SQLException if the runtime session cannot be checked
     */
    private void requireControlFence(Connection connection, String expectedNode, ControlFence fence)
            throws IOException, SQLException {
        var attributes = database.readClusterValue(connection, address(fence.area()))
                .orElseThrow(() -> new ControlRejection(Refusal.STALE_ASSIGNMENT));
        var assignment = decode(fence.area(), attributes);
        var session = SessionStamp.read(attributes);
        if (!assignment.node().equals(expectedNode) || !fence.matches(assignment) || session.isEmpty()
                || !database.ownsClusterRuntime(connection, session.orElseThrow().pid(), session.orElseThrow().started())) {
            throw new ControlRejection(Refusal.STALE_ASSIGNMENT);
        }
    }

    /**
     * Recover the first confirmation without changing its identity, position or deadline.
     * @param request exact original order and expected activations
     * @param saved durable acknowledgment
     * @return existing confirmation, including after a lost response
     * @throws ControlRejection if the original order used different bindings
     */
    private static Reservation originalAcknowledgment(ReservationOrder request, AttributeMap saved)
            throws ControlRejection {
        if (!saved.require("source", AttributeMap.class).equals(fenceAttributes(request.source()))
                || !saved.require("destination", AttributeMap.class).equals(fenceAttributes(request.destination()))) {
            throw new ControlRejection(Refusal.ORDER_CONFLICT);
        }
        return new Reservation(request.order(), UUID.fromString(saved.require("receipt", String.class)), request.destination(),
                de.jadventure.business.world.area.Map.Cell.read(saved.require("cell", AttributeMap.class)),
                Instant.parse(saved.require("until", String.class)));
    }

    /**
     * Persist the expected original scope without using a gameplay snapshot or wire object as the database format.
     * @param fence original checked authority
     * @return exact detached attributes
     */
    private static AttributeMap fenceAttributes(ControlFence fence) {
        return new AttributeMap(Map.of("area", fence.area().value(), "revision", fence.revision(),
                "activation", fence.activation().toString()));
    }

    /**
     * Retain the informational address but remove any claim of readiness.
     * @param assignment last locally initialized identity
     * @return original identity marked unavailable
     */
    private static Assignment unavailable(Assignment assignment) {
        return new Assignment(assignment.area(), assignment.node(), assignment.revision(), assignment.activation(), false);
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void stop() throws IOException {
        ready = false;
        start = Optional.empty();
        database.writeTransaction(connection -> {
            database.metadata(connection, true);
            runs.withdraw(connection);
            for (var expected : active.values()) {
                if (read(connection, expected.area()).filter(expected::equals).isPresent()) {
                    var next = new Assignment(expected.area(), node, Math.incrementExact(expected.revision()), Optional.empty(), false);
                    database.writeClusterValue(connection, address(expected.area()), encode(next));
                }
            }
            return null;
        });
        active.clear();
    }

    /** {@inheritDoc} */
    @Override
    public ClusterRuns privateRuns() {
        return runs;
    }

    /**
     * Validate the calling thread's original active area in the locked booking transaction.
     * @param connection current PostgreSQL transaction
     * @param area exact source area
     * @throws IOException if the current visit has no matching authority
     * @throws SQLException if the authority cannot be read
     */
    void requireSource(Connection connection, AreaId area) throws IOException, SQLException {
        var expected = fence.get();
        if (!ready || expected == null || !expected.area().equals(area)
                || read(connection, area).filter(expected::equals).isEmpty()) {
            throw new IOException("Run source no longer has current area authority");
        }
    }

    /**
     * Confirm whether the exact persisted assignment is ready and its original backend still holds authority.
     * @param connection locked decision transaction
     * @param area exact requested area
     * @return the live assignment, if any
     * @throws IOException if the assignment cannot be read
     * @throws SQLException if its backend cannot be inspected
     */
    Optional<Assignment> readyAssignment(Connection connection, AreaId area) throws IOException, SQLException {
        var raw = database.readClusterValue(connection, address(area));
        if (raw.isPresent()) {
            var snapshot = raw.orElseThrow();
            var assignment = decode(area, snapshot);
            var session = SessionStamp.read(snapshot);
            if (assignment.ready() && session.isPresent() && session.orElseThrow().alive(connection, database)) {
                return Optional.of(assignment);
            }
        }
        return Optional.empty();
    }

    /**
     * Save an exact dynamic assignment in the existing registry format.
     * @param connection current transaction with the metadata lock
     * @param value new placement, initialization or ready scope
     * @param session exact owning backend, absent for an initiating assignment
     * @throws IOException if the assignment cannot be saved
     * @throws SQLException if PostgreSQL rejects the update
     */
    void writeRunAssignment(Connection connection, Assignment value, Optional<SessionStamp> session)
            throws IOException, SQLException {
        JdbcClusterTransfer.requireWritable(database, connection, value.area());
        database.writeClusterValue(connection, address(value.area()),
                session.map(owner -> encode(value, owner)).orElseGet(() -> encode(value)));
    }

    /**
     * Publish a previously checked and initialized private assignment in the current local process.
     * @param assignment exact committed ready scope
     */
    void adoptRun(Assignment assignment) {
        active.put(assignment.area(), assignment);
    }

    /** Recheck this area's exact durable activation before releasing a result. */
    private void verify(Assignment current) throws IOException {
        if (database.writeTransaction(connection -> read(connection, current.area())).filter(current::equals).isEmpty()) {
            throw new IOException("Area is not authorized by this activation");
        }
    }

    /** Require the explicit database marker before changing any registry values. */
    static void requirePrepared(Connection connection, JdbcAttributeStore database) throws IOException, SQLException {
        if (database.readClusterValue(connection, PROFILE).isEmpty()) {
            throw new IOException("The database has not been prepared for cluster operation");
        }
    }

    /** Restore one exact area assignment in the caller's transaction. */
    Optional<Assignment> read(Connection connection, AreaId area) throws IOException, SQLException {
        return database.readClusterValue(connection, address(area)).map(value -> decode(area, value));
    }

    /** Use an independent namespace for registry values rather than changing the area's GameObject identity. */
    static String address(AreaId area) {
        String key = area.value().replace(':', '-');
        if (!key.matches("(zone|instance)-[a-z0-9][a-z0-9_-]*")) {
            throw new IllegalArgumentException("Invalid cluster area");
        }
        return PREFIX + key;
    }

    /** Read one immutable assignment from its ordinary attribute data. */
    static Assignment decode(AreaId area, AttributeMap value) {
        String activation = value.require("activation", String.class);
        return new Assignment(area, value.require("node", String.class), value.snapshotVersion(),
                activation.isEmpty() ? Optional.empty() : Optional.of(UUID.fromString(activation)), value.require("ready", Boolean.class));
    }

    /**
     * Serialize the activation and its exact live-session witness.
     * @param value durable ready or starting assignment
     * @param session original owner from the locked PostgreSQL transaction
     * @return detached control row
     */
    private static AttributeMap encode(Assignment value, SessionStamp session) {
        var fields = new java.util.LinkedHashMap<>(encode(value).values());
        fields.put("backendPid", session.pid());
        fields.put("backendStarted", session.started().toString());
        return new AttributeMap(fields);
    }

    /** Serialize the complete assignment and administrative epoch. */
    static AttributeMap encode(Assignment value) {
        return new AttributeMap(Map.of("node", value.node(), AttributeMap.SNAPSHOT_VERSION, value.revision(),
                "activation", value.activation().map(UUID::toString).orElse(""), "ready", value.ready()));
    }

    /**
     * Internal PostgreSQL session witness excluded from the generated responses.
     * @param pid backend address
     * @param started original backend start instant
     */
    record SessionStamp(int pid, Instant started) {
        /**
         * Capture the actual connected backend, tagging its PID with a nonreusable session start.
         * @param connection original runtime write transaction
         * @return owner witness for the newly published activation
         * @throws SQLException if the current backend cannot be read
         */
        static SessionStamp current(Connection connection) throws SQLException {
            try (var query = connection.createStatement();
                 var result = query.executeQuery("SELECT pid, backend_start FROM pg_stat_activity WHERE pid = pg_backend_pid()")) {
                if (!result.next()) {
                    throw new SQLException("Current PostgreSQL backend unavailable");
                }
                return new SessionStamp(result.getInt(1), result.getTimestamp(2).toInstant());
            }
        }

        /**
         * Read the witness when present. Legacy inactive assignments contain no backend details.
         * @param attributes original assignment row
         * @return exact original backend or empty for a pre-control activation
         */
        static Optional<SessionStamp> read(AttributeMap attributes) {
            if (!attributes.values().containsKey("backendPid")) {
                return Optional.empty();
            }
            return Optional.of(new SessionStamp(attributes.require("backendPid", BigInteger.class).intValueExact(),
                    Instant.parse(attributes.require("backendStarted", String.class))));
        }

        /**
         * Check the same backend against the shared runtime lock.
         * @param connection current decision transaction
         * @param database store that holds the lock convention
         * @return whether the original backend remains live
         * @throws SQLException if lock visibility cannot be checked
         */
        boolean alive(Connection connection, JdbcAttributeStore database) throws SQLException {
            return database.ownsClusterRuntime(connection, pid, started);
        }

    }
}
