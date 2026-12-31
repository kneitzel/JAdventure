package de.jadventure.data.world;

import de.jadventure.application.cluster.ClusterAccess;
import de.jadventure.application.world.Store;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.model.world.AttributeMap;
import io.agroal.api.AgroalDataSource;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Persist complete attribute snapshots and atomic batches in H2 or PostgreSQL.
 *
 * <p>Open a migrated database with the intended profile and acquire the matching runtime authority. The schema stores
 * addressed snapshots, snapshot versions and retirements. Atomic changes validate their versions and apply updates and
 * retirements in one transaction according to {@link de.jadventure.application.world.Store}.</p>
 *
 * <p>For clustered operation, the store checks the selected area's authority before accepting writes that require it.
 * {@link JdbcClusterDirectory} owns the durable assignment and activation records.</p>
 */
public final class JdbcAttributeStore implements Store, AutoCloseable {
    /** Format version of the SQL database, independent of domain object snapshots. */
    private static final int SCHEMA = 1;
    /** The same immutable fallbacks as the file profile, without any directory fallback. */
    private final JsonAttributeStore bundled = new JsonAttributeStore(Optional.empty());
    /** Dedicated pool for this database profile. */
    private final AgroalDataSource pool;
    /** First PostgreSQL advisory key shared by all runtime profiles of this database. */
    private static final int RUNTIME_LOCK_CLASS = 1_245_791_318;
    /** Second PostgreSQL advisory key for exclusion of mixed runtime profiles. */
    private static final int RUNTIME_LOCK_OBJECT = 2;

    /** Backend determines which runtime exclusion is available. */
    private final DatabaseProfile.Engine engine;
    /** Reuse one checked distinction between operator profiles and disposable test worlds. */
    private final boolean temporary;
    /** PostgreSQL session reserved for the running single server. */
    private volatile Connection runtimeLock;
    /** Shared cluster runtime session, using the same advisory identity as standalone. */
    private boolean sharedRuntime;
    /** Assignment service enabled only by the explicit cluster operating mode. */
    private JdbcClusterDirectory clusterDirectory;

    /**
     * Connect to a separately migrated database and check its version and profile.
     * @param profile exact operator storage profile
     * @return checked connected store
     * @throws IOException if the database cannot be opened, is empty, or belongs to a different profile
     */
    public static JdbcAttributeStore open(DatabaseProfile profile) throws IOException {
        var store = new JdbcAttributeStore(profile, false);
        try {
            store.transaction(connection -> store.metadata(connection, false));
            return store;
        } catch (IOException | RuntimeException failure) {
            store.close();
            throw failure;
        }
    }

    /**
     * Install the versioned schema on an explicitly selected database before account setup.
     * @param profile exact operator storage profile
     * @throws IOException if migration cannot be confirmed or there is an unexpected existing schema
     */
    public static void migrate(DatabaseProfile profile) throws IOException {
        try (var store = new JdbcAttributeStore(profile, true)) {
            store.transaction(connection -> {
                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS jadv_metadata (
                                singleton INTEGER PRIMARY KEY CHECK (singleton = 1),
                                schema_version INTEGER NOT NULL,
                                temporary_world BOOLEAN NOT NULL,
                                world_fingerprint VARCHAR(128))
                            """);
                    statement.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS jadv_snapshots (
                                address VARCHAR(512) PRIMARY KEY,
                                document TEXT,
                                enrolled BOOLEAN NOT NULL,
                                retired BOOLEAN NOT NULL,
                                CHECK ((retired AND document IS NULL) OR (NOT retired AND document IS NOT NULL)))
                            """);
                }
                try (var statement = connection.createStatement();
                     var rows = statement.executeQuery("SELECT COUNT(*) FROM jadv_metadata")) {
                    rows.next();
                    if (rows.getInt(1) == 0) {
                        store.requireEmpty(connection);
                        try (var create = connection.prepareStatement(
                                "INSERT INTO jadv_metadata(singleton, schema_version, temporary_world) VALUES (1, ?, ?)")) {
                            create.setInt(1, SCHEMA);
                            create.setBoolean(2, store.temporary);
                            create.executeUpdate();
                        }
                    }
                }
                return store.metadata(connection, false);
            });
        }
    }

    /**
     * Connect without a schema check so that an explicit migration can prepare an empty database.
     * @param profile exact operator configuration
     * @param create whether a new H2 file may be created
     * @throws IOException if the pool cannot open
     */
    private JdbcAttributeStore(DatabaseProfile profile, boolean create) throws IOException {
        engine = profile.engine();
        temporary = profile.temporary();
        pool = profile.open(create);
    }

    /**
     * Keep exclusive standalone runtime authority for the entire database session.
     * @throws IOException if a different runtime or prepared cluster excludes standalone startup
     */
    public void acquireSingleServer() throws IOException {
        if (engine == DatabaseProfile.Engine.POSTGRESQL) {
            lockRuntime(false);
            if (writeTransaction(connection -> readClusterValue(connection, JdbcClusterDirectory.PROFILE)).isPresent()) {
                throw new IOException("Prepared cluster databases require cluster mode");
            }
        }
    }

    /**
     * Explicitly prepare a populated PostgreSQL database for cluster use while excluding runtimes.
     * @throws IOException if the database is unavailable, has no verified world, or is active
     */
    public void prepareCluster() throws IOException {
        lockRuntime(false);
        writeTransaction(connection -> {
            if (metadata(connection, true) == null) {
                throw new IOException("Import a verified world before preparing cluster operation");
            }
            if (readClusterValue(connection, JdbcClusterDirectory.PROFILE).isEmpty()) {
                writeClusterValue(connection, JdbcClusterDirectory.PROFILE, new AttributeMap(Map.of("mode", "cluster")));
            }
            if (readClusterValue(connection, JdbcClusterTransfer.IDENTITY).isEmpty()) {
                writeClusterValue(connection, JdbcClusterTransfer.IDENTITY, JdbcClusterTransfer.independentIdentity());
            }
            return null;
        });
    }

    /**
     * Acquire shared cluster runtime access without acquiring any individual area.
     * @param node stable configured server identity
     * @throws IOException if this engine or prepared profile cannot join the cluster
     */
    public void acquireCluster(String node) throws IOException {
        lockRuntime(true);
        writeTransaction(connection -> {
            JdbcClusterDirectory.requirePrepared(connection, this);
            return null;
        });
        clusterDirectory = new JdbcClusterDirectory(this, node);
    }

    /**
     * Publish one operator-confirmed assignment only for the exact expected revision.
     * @param area authored zone or previously saved instance
     * @param node new stable node identity
     * @param revision expected current result, or zero when assigning for the first time
     * @return new confirmed inactive assignment
     * @throws IOException if the prerequisite snapshot or expected assignment is missing
     */
    public ClusterAccess.Assignment assignClusterArea(AreaId area, String node, long revision) throws IOException {
        return JdbcClusterDirectory.assign(this, area, node, revision);
    }

    /**
     * Capture a fully stopped cluster together with its original assignments and settled receipts.
     * @return ordinary portable backup including the reserved coordination roots
     * @throws IOException if a process or unsettled booking still owns authority
     */
    public AttributeMap backupCluster() throws IOException {
        lockRuntime(false);
        writeTransaction(connection -> {
            metadata(connection, true);
            JdbcClusterDirectory.requirePrepared(connection, this);
            if (clusterValues(connection, "assignment/").stream().anyMatch(value -> !value.require("activation", String.class).isEmpty())
                    || clusterValues(connection, "cluster-journey/").stream()
                    .anyMatch(value -> value.require("state", String.class).equals("PENDING"))) {
                throw new IOException("Resolve active assignments and open cluster journeys before backup");
            }
            return null;
        });
        return backup();
    }

    /**
     * Restore a stopped-cluster backup only to the same explicitly prepared empty SQL profile.
     * @param snapshot portable profile data with full cluster metadata
     * @throws IOException if the target or source does not satisfy the cluster boundary
     */
    public void restoreCluster(AttributeMap snapshot) throws IOException {
        lockRuntime(false);
        var roots = snapshot.requireList("snapshots", AttributeMap.class);
        if (roots.stream().noneMatch(entry -> entry.require("address", String.class).equals(JdbcClusterDirectory.PROFILE)
                && !entry.require("retired", Boolean.class))) {
            throw new IOException("Expected a complete stopped-cluster backup");
        }
        for (var entry : roots) {
            if (entry.require("retired", Boolean.class)) {
                continue;
            }
            String address = entry.require("address", String.class);
            var attributes = entry.require("attributes", AttributeMap.class);
            if ((address.startsWith("assignment/") && !attributes.require("activation", String.class).isEmpty())
                    || (address.startsWith("cluster-journey/") && attributes.require("state", String.class).equals("PENDING"))) {
                throw new IOException("Cluster backup contains an active assignment or unresolved journey");
            }
        }
        restore(snapshot);
    }

    /** @return whether the operator explicitly prepared this database for cluster use */
    public boolean clusterPrepared() throws IOException {
        return transaction(connection -> readClusterValue(connection, JdbcClusterDirectory.PROFILE)).isPresent();
    }

    /**
     * Read the durable assignment through the ordinary operational database connection.
     * @param area exact saved area address
     * @return original assignment if it exists
     * @throws IOException if the registry could not be read
     */
    public Optional<ClusterAccess.Assignment> clusterAssignment(AreaId area) throws IOException {
        return new JdbcClusterDirectory(this, "operator").assignment(area);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<ClusterAccess> cluster() {
        return Optional.ofNullable(clusterDirectory);
    }

    /**
     * Exclude mixed-mode processes with shared or exclusive locks on one database identity.
     * @param shared whether starting one of several configured cluster nodes
     * @throws IOException if another operating mode holds this database or the session cannot open
     */
    private void lockRuntime(boolean shared) throws IOException {
        if (engine != DatabaseProfile.Engine.POSTGRESQL || runtimeLock != null) {
            throw new IOException("Cluster operations require a fresh PostgreSQL session");
        }
        try {
            Connection candidate = pool.getConnection();
            String sql = (shared ? "SELECT pg_try_advisory_lock_shared(%d, %d)"
                    : "SELECT pg_try_advisory_lock(%d, %d)").formatted(RUNTIME_LOCK_CLASS, RUNTIME_LOCK_OBJECT);
            try (var query = candidate.createStatement(); var row = query.executeQuery(sql)) {
                if (!row.next() || !row.getBoolean(1)) {
                    throw new IOException("Database has an incompatible active runtime");
                }
                sharedRuntime = shared;
                runtimeLock = candidate;
            } finally {
                if (runtimeLock != candidate) {
                    candidate.close();
                }
            }
        } catch (SQLException failure) {
            throw new IOException("Database server lock could not be established");
        }
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        if (clusterDirectory != null) {
            try {
                clusterDirectory.stop();
            } catch (IOException unavailable) {
                System.getLogger(JdbcAttributeStore.class.getName()).log(System.Logger.Level.WARNING,
                        "Cluster assignments could not be confirmed as stopped");
            }
        }
        if (runtimeLock != null) {
            synchronized (runtimeLock) {
                try (var connection = runtimeLock; var statement = connection.createStatement()) {
                    statement.execute((sharedRuntime ? "SELECT pg_advisory_unlock_shared(%d, %d)"
                            : "SELECT pg_advisory_unlock(%d, %d)").formatted(RUNTIME_LOCK_CLASS, RUNTIME_LOCK_OBJECT));
                } catch (SQLException unavailable) {
                    // Closing the dedicated pool also terminates this database session.
                }
            }
        }
        pool.close();
    }

    /** {@inheritDoc} */
    @Override
    public AttributeMap load(String id) throws IOException {
        validateAddress(id);
        var snapshot = transaction(connection -> read(connection, id));
        if (snapshot == null) {
            return bundled.load(id);
        }
        if (snapshot.retired()) {
            throw new NoSuchFileException(id);
        }
        return JsonAttributeStore.decode(snapshot.document(), id);
    }

    /** {@inheritDoc} */
    @Override
    public Set<String> savedAddresses(String type) throws IOException {
        validateAddress(type + "/listing");
        String prefix = type + "/";
        return transaction(connection -> {
            var addresses = new LinkedHashSet<String>();
            try (var query = connection.prepareStatement("""
                    SELECT address FROM jadv_snapshots WHERE retired = FALSE AND LEFT(address, ?) = ? ORDER BY address
                    """)) {
                query.setInt(1, prefix.length());
                query.setString(2, prefix);
                try (var results = query.executeQuery()) {
                    while (results.next()) {
                        addresses.add(results.getString(1));
                    }
                }
            }
            return Set.copyOf(addresses);
        });
    }

    /** {@inheritDoc} */
    @Override
    public void save(String id, AttributeMap attributes) throws IOException {
        validateAddress(id);
        writeTransaction(connection -> {
            metadata(connection, true);
            if (clusterDirectory != null) {
                clusterDirectory.verifyWrite(connection, Map.of(id, attributes), Set.of());
            }
            var old = read(connection, id);
            saveOne(connection, id, attributes, old, false);
            return null;
        });
    }

    /** {@inheritDoc} */
    @Override
    public void saveAll(Map<String, AttributeMap> snapshots) throws IOException {
        saveAll(snapshots, Set.of());
    }

    /** {@inheritDoc} */
    @Override
    public void saveCommerce(Map<String, AttributeMap> snapshots) throws IOException {
        saveBatch(snapshots, Set.of(), Set.of(), true);
    }

    /** {@inheritDoc} */
    @Override
    public void saveAll(Map<String, AttributeMap> snapshots, Set<String> retired) throws IOException {
        saveBatch(snapshots, retired, Set.of(), false);
    }

    /** {@inheritDoc} */
    @Override
    public void saveForOwners(Map<String, AttributeMap> snapshots, Set<String> required) throws IOException {
        if (required.isEmpty()) {
            saveAll(snapshots);
        } else {
            saveBatch(snapshots, Set.of(), required, false);
        }
    }

    /**
     * Apply version, existence and retirement checks to the same committed image.
     * @param snapshots changes to save together
     * @param retired exact addresses becoming permanently unavailable
     * @param required player snapshot addresses that must still exist
     * @param commerce whether this batch starts a new merchant, swap or restitution commitment
     * @throws IOException if a required snapshot or write basis no longer exists
     * @throws ClusterAccess.BookingClosed if the current cutoff has already closed commerce
     */
    private void saveBatch(Map<String, AttributeMap> snapshots, Set<String> retired, Set<String> required,
                           boolean commerce) throws IOException {
        if (snapshots.isEmpty() && retired.isEmpty()) {
            return;
        }
        for (String id : retired) {
            validateAddress(id);
            if (snapshots.containsKey(id)) {
                throw new IOException("Cannot update and retire the same snapshot: " + id);
            }
        }
        writeTransaction(connection -> {
            metadata(connection, true);
            if (clusterDirectory != null) {
                clusterDirectory.verifyWrite(connection, snapshots, retired);
                if (commerce) {
                    JdbcClusterMaintenance.requireBooking(this, connection);
                }
            }
            for (String id : required) {
                validateAddress(id);
                var existence = read(connection, id);
                if (existence == null || existence.retired()) {
                    throw new java.nio.file.NoSuchFileException(id);
                }
            }
            for (var entry : snapshots.entrySet()) {
                String id = entry.getKey();
                validateAddress(id);
                saveOne(connection, id, entry.getValue(), read(connection, id), true);
            }
            for (String id : retired) {
                write(connection, id, new Snapshot(null, true, true), read(connection, id) != null);
            }
            return null;
        });
    }

    /**
     * Record one validated authored world and its definition roots with a single transaction.
     * @param fingerprint exact ordered attributes of the authored world
     * @param definitions validated game objects at their normal persistence addresses
     * @throws IOException if the currency of this world cannot be established or the batch fails
     */
    public void importWorld(String fingerprint, Map<String, AttributeMap> definitions) throws IOException {
        requireFingerprint(fingerprint);
        writeTransaction(connection -> {
            String installed = metadata(connection, true);
            if (fingerprint.equals(installed)) {
                return null;
            }
            if (installed != null) {
                throw new IOException("A different authored world is already installed");
            }
            for (var entry : definitions.entrySet()) {
                String id = entry.getKey();
                validateAddress(id);
                if (read(connection, id) != null) {
                    throw new IOException("Authored address is already present: " + id);
                }
                write(connection, id, new Snapshot(JsonAttributeStore.encode(entry.getValue()), false, false), false);
            }
            storeFingerprint(connection, fingerprint);
            return null;
        });
    }

    /**
     * Read the active world identity without affecting the database.
     * @return installed fingerprint, empty before the first import
     * @throws IOException if the schema or database is unavailable
     */
    public Optional<String> installedWorld() throws IOException {
        return Optional.ofNullable(transaction(connection -> metadata(connection, false)));
    }

    /**
     * Capture every stored root, including tombstones, in one coherent database snapshot.
     * @return versioned backup with active content identity and original attributes
     * @throws IOException if the database cannot be read consistently
     */
    public AttributeMap backup() throws IOException {
        return writeTransaction(connection -> {
            String fingerprint = metadata(connection, true);
            var snapshots = new ArrayList<AttributeMap>();
            try (var query = connection.createStatement();
                 var rows = query.executeQuery("SELECT address, document, enrolled, retired FROM jadv_snapshots ORDER BY address")) {
                while (rows.next()) {
                    var address = rows.getString(1);
                    boolean retired = rows.getBoolean(4);
                    var entry = new java.util.LinkedHashMap<String, Object>();
                    entry.put("address", address);
                    entry.put("enrolled", rows.getBoolean(3));
                    entry.put("retired", retired);
                    if (!retired) {
                        entry.put("attributes", JsonAttributeStore.decode(rows.getString(2), address));
                    }
                    snapshots.add(new AttributeMap(entry));
                }
            }
            return new AttributeMap(Map.of("schema", SCHEMA, "temporary", temporary,
                    "fingerprint", fingerprint == null ? "" : fingerprint, "snapshots", List.copyOf(snapshots)));
        });
    }

    /**
     * Restore a compatible backup to an empty, already migrated database.
     * @param backup portable data and world identity from a trusted local file
     * @throws IOException if the target already contains state or restoration cannot be confirmed
     */
    public void restore(AttributeMap backup) throws IOException {
        if (!java.math.BigInteger.valueOf(SCHEMA).equals(backup.require("schema", java.math.BigInteger.class))
                || temporary != backup.require("temporary", Boolean.class)) {
            throw new IOException("Backup schema or profile does not match the empty target");
        }
        String fingerprint = backup.require("fingerprint", String.class);
        if (!fingerprint.isEmpty()) {
            requireFingerprint(fingerprint);
        }
        var snapshots = backup.requireList("snapshots", AttributeMap.class);
        writeTransaction(connection -> {
            if (metadata(connection, true) != null) {
                throw new IOException("Restore requires an empty, migrated database");
            }
            requireEmpty(connection);
            for (var entry : snapshots) {
                String address = entry.require("address", String.class);
                validateAddress(address);
                boolean retired = entry.require("retired", Boolean.class);
                boolean enrolled = entry.require("enrolled", Boolean.class);
                String attributes = retired ? null : JsonAttributeStore.encode(address.equals(JdbcClusterTransfer.IDENTITY)
                        ? JdbcClusterTransfer.independentIdentity() : entry.require("attributes", AttributeMap.class));
                write(connection, address, new Snapshot(attributes, enrolled, retired), false);
            }
            if (!fingerprint.isEmpty()) {
                storeFingerprint(connection, fingerprint);
            }
            return null;
        });
    }

    /**
     * Check the persisted metadata and optionally exclude other writers until a transaction finishes.
     * @param connection current transaction connection
     * @param lock whether to hold the metadata write lock
     * @return installed fingerprint, or null until import
     * @throws IOException if metadata has an incompatible format or profile
     * @throws SQLException if the query fails
     */
    String metadata(Connection connection, boolean lock) throws SQLException, IOException {
        String query = "SELECT schema_version, temporary_world, world_fingerprint FROM jadv_metadata WHERE singleton = 1";
        try (var statement = connection.createStatement(); var row = statement.executeQuery(lock ? query + " FOR UPDATE" : query)) {
            if (!row.next() || row.getInt(1) != SCHEMA || row.getBoolean(2) != temporary) {
                throw new IOException("Database schema or profile does not match");
            }
            return row.getString(3);
        }
    }

    /** Require the target to contain no enrolled, standalone or retired roots. */
    private void requireEmpty(Connection connection) throws SQLException, IOException {
        try (var statement = connection.createStatement(); var row = statement.executeQuery("SELECT 1 FROM jadv_snapshots FETCH FIRST 1 ROWS ONLY")) {
            if (row.next()) {
                throw new IOException("Operation requires a database with no saved snapshots");
            }
        }
    }

    /** Limit world identity to the portable format accepted by its operator tools. */
    private static void requireFingerprint(String fingerprint) throws IOException {
        if (!fingerprint.matches("[a-f0-9]{64}")) {
            throw new IOException("Invalid authored world fingerprint");
        }
    }

    /** Bind the new content identity only inside the same transaction as its definition roots. */
    private void storeFingerprint(Connection connection, String fingerprint) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE jadv_metadata SET world_fingerprint = ? WHERE singleton = 1")) {
            statement.setString(1, fingerprint);
            statement.executeUpdate();
        }
    }

    /** Check the shared storage syntax and the maximum length supported by the schema. */
    private static void validateAddress(String id) {
        JsonAttributeStore.validateId(id);
        if (id.length() > 512) {
            throw new IllegalArgumentException("Snapshot address is too long");
        }
    }

    /** Read one row inside the caller's transaction, including retired rows. */
    private Snapshot read(Connection connection, String id) throws SQLException {
        try (var query = connection.prepareStatement("SELECT document, enrolled, retired FROM jadv_snapshots WHERE address = ?")) {
            query.setString(1, id);
            try (var row = query.executeQuery()) {
                return row.next() ? new Snapshot(row.getString(1), row.getBoolean(2), row.getBoolean(3)) : null;
            }
        }
    }

    /**
     * Capture one exact transferable root with its storage enrollment state.
     * @param connection current metadata transaction
     * @param address opened world's area or local merchant root
     * @return existing checked root, empty if the area has never been saved
     * @throws IOException if the root is retired or cannot be decoded
     * @throws SQLException if access fails
     */
    Optional<AttributeMap> transferRoot(Connection connection, String address) throws IOException, SQLException {
        var snapshot = read(connection, address);
        if (snapshot == null) {
            return Optional.empty();
        }
        if (snapshot.retired()) {
            throw new IOException("Area transfer cannot reopen a retired snapshot");
        }
        return Optional.of(new AttributeMap(Map.of("address", address, "enrolled", snapshot.enrolled(),
                "attributes", JsonAttributeStore.decode(snapshot.document(), address))));
    }

    /**
     * Install one already authorized root or preserve an identical copy; a divergent live snapshot cannot be replaced.
     * @param connection current metadata transaction
     * @param root sealed original area or market attributes and enrollment
     * @throws IOException if existing destination data differs or the root cannot be written
     * @throws SQLException if access fails
     */
    void installTransferRoot(Connection connection, AttributeMap root) throws IOException, SQLException {
        String address = root.require("address", String.class);
        validateAddress(address);
        var current = transferRoot(connection, address);
        if (current.filter(root::equals).isPresent()) {
            return;
        }
        if (current.filter(old -> !address.startsWith("market/") || old.require("enrolled", Boolean.class)
                || old.require("attributes", AttributeMap.class).snapshotVersion() != 0).isPresent()) {
            throw new IOException("Destination contains divergent confirmed area state");
        }
        var attributes = root.require("attributes", AttributeMap.class);
        write(connection, address, new Snapshot(JsonAttributeStore.encode(attributes), root.require("enrolled", Boolean.class),
                false), current.isPresent());
    }

    /**
     * Apply normal snapshot version checks to a batch already authorized by the private run directory.
     * @param connection transaction holding the metadata lock
     * @param snapshots exact attributes authorized by the caller
     * @throws IOException if any snapshot is obsolete or cannot be encoded
     * @throws SQLException if PostgreSQL cannot save the batch
     */
    void saveRunSnapshots(Connection connection, Map<String, AttributeMap> snapshots) throws IOException, SQLException {
        for (var entry : snapshots.entrySet()) {
            validateAddress(entry.getKey());
            saveOne(connection, entry.getKey(), entry.getValue(), read(connection, entry.getKey()), true);
        }
    }

    /** Apply the same existing-version and first-enrollment rules as the JSON adapter. */
    private void saveOne(Connection connection, String id, AttributeMap attributes, Snapshot old, boolean batch)
            throws SQLException, IOException {
        long version = attributes.snapshotVersion();
        if (old != null && old.retired()) {
            throw new IOException("Snapshot address is retired: " + id);
        }
        boolean enrolled = old != null && old.enrolled();
        if (enrolled && version - (batch ? 1 : 0) != JsonAttributeStore.decode(old.document(), id).snapshotVersion()) {
            throw new IOException("Snapshot changed since it was loaded: " + id);
        }
        if (!enrolled && batch && version > 1) {
            throw new IOException("Missing earlier committed snapshot: " + id);
        }
        write(connection, id, new Snapshot(JsonAttributeStore.encode(attributes), enrolled || batch, false), old != null);
    }

    /** Insert or replace a row under the current metadata lock using bound values. */
    private void write(Connection connection, String id, Snapshot value, boolean exists) throws SQLException {
        String sql = exists ? "UPDATE jadv_snapshots SET document = ?, enrolled = ?, retired = ? WHERE address = ?"
                : "INSERT INTO jadv_snapshots(document, enrolled, retired, address) VALUES (?, ?, ?, ?)";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, value.document());
            statement.setBoolean(2, value.enrolled());
            statement.setBoolean(3, value.retired());
            statement.setString(4, id);
            statement.executeUpdate();
        }
    }

    /**
     * Keep runtime writes on the PostgreSQL session that owns the shared or exclusive lock.
     * The old runtime stays fenced if that exact session disconnects.
     */
    <T> T writeTransaction(SqlWork<T> work) throws IOException {
        Connection owner = runtimeLock;
        if (owner == null) {
            return transaction(work);
        }
        synchronized (owner) {
            try {
                return commit(owner, work);
            } catch (SQLException failure) {
                throw transactionFailure(failure);
            }
        }
    }

    /** Isolate failure and preserve a commit acknowledged before the driver releases the connection. */
    <T> T transaction(SqlWork<T> work) throws IOException {
        boolean committed = false;
        T result = null;
        try (var connection = pool.getConnection()) {
            result = commit(connection, work);
            committed = true;
            return result;
        } catch (SQLException failure) {
            if (!committed) {
                throw transactionFailure(failure);
            }
        }
        return result;
    }

    /** Execute and acknowledge one JDBC transaction on the already selected session. */
    private <T> T commit(Connection connection, SqlWork<T> work) throws SQLException, IOException {
        connection.setAutoCommit(false);
        try {
            T result = work.run(connection);
            connection.commit();
            return result;
        } catch (IOException | SQLException | RuntimeException failure) {
            try {
                connection.rollback();
            } catch (SQLException ignored) {
                // Preserve the original outcome and its booking uncertainty.
            }
            throw failure;
        }
    }

    /** Report only the bounded JDBC state without leaking the operator's configuration. */
    private IOException transactionFailure(SQLException failure) {
        return new IOException("Database transaction failed (SQL state " + failure.getSQLState() + ")");
    }

    /**
     * Load one reserved control root in the caller's existing SQL transaction.
     * @param connection current JDBC connection
     * @param id reserved root address
     * @return original persisted attributes
     * @throws IOException if the saved value cannot be decoded
     * @throws SQLException if access fails
     */
    Optional<AttributeMap> readClusterValue(Connection connection, String id) throws IOException, SQLException {
        var existing = read(connection, id);
        return existing == null || existing.retired() ? Optional.empty()
                : Optional.of(JsonAttributeStore.decode(existing.document(), id));
    }

    /**
     * Read persisted roots of one reserved type in the current write transaction.
     * @param connection current JDBC connection
     * @param prefix reserved snapshot address prefix
     * @return detached snapshot values
     * @throws IOException if a saved root cannot be decoded
     * @throws SQLException if access fails
     */
    List<AttributeMap> clusterValues(Connection connection, String prefix) throws IOException, SQLException {
        var values = new ArrayList<AttributeMap>();
        try (var query = connection.prepareStatement(
                "SELECT document, address FROM jadv_snapshots WHERE retired = FALSE AND LEFT(address, ?) = ?")) {
            query.setInt(1, prefix.length());
            query.setString(2, prefix);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    values.add(JsonAttributeStore.decode(rows.getString(1), rows.getString(2)));
                }
            }
        }
        return values;
    }

    /**
     * Check for another still-reserved exact arrival cell in the same booking transaction.
     * @param connection current JDBC connection
     * @param arrival proposed destination cell
     * @param except the order itself, when settling an existing journey
     * @return whether a different pending order owns the cell before its exclusive deadline
     * @throws SQLException if the reservation check fails
     * @throws IOException if the position cannot be encoded
     */
    boolean hasReservation(Connection connection, PlayerLocation arrival, String except) throws SQLException, IOException {
        String sql = """
                SELECT 1 FROM jadv_snapshots
                WHERE retired = FALSE AND address LIKE 'cluster-journey/%' AND address <> ?
                  AND CAST(document AS JSONB)->>'state' = 'PENDING'
                  AND CAST(document AS JSONB)->'arrival' = CAST(? AS JSONB)
                  AND CAST(CAST(document AS JSONB)->>'departedAt' AS TIMESTAMPTZ) + INTERVAL '30 seconds' > clock_timestamp()
                FETCH FIRST 1 ROWS ONLY
                """;
        try (var query = connection.prepareStatement(sql)) {
            query.setString(1, except);
            query.setString(2, JsonAttributeStore.encode(arrival.attributes()));
            try (var rows = query.executeQuery()) {
                return rows.next();
            }
        }
    }

    /**
     * Check whether the exact original PostgreSQL backend still owns the shared runtime lock.
     * @param connection current PostgreSQL transaction
     * @param pid original backend address
     * @param started original backend start to distinguish PID reuse
     * @return whether the same backend remains a live owner in this database
     * @throws SQLException if the lock state cannot be verified
     */
    boolean ownsClusterRuntime(Connection connection, int pid, Instant started) throws SQLException {
        String sql = """
                SELECT 1
                FROM pg_locks AS locks JOIN pg_stat_activity AS activity
                  ON locks.pid = activity.pid AND locks.database = activity.datid
                WHERE locks.pid = ? AND activity.backend_start = ? AND activity.datname = current_database()
                  AND locks.locktype = 'advisory' AND locks.classid = ? AND locks.objid = ?
                  AND locks.objsubid = 2 AND locks.mode = 'ShareLock' AND locks.granted
                """;
        try (var query = connection.prepareStatement(sql)) {
            query.setInt(1, pid);
            query.setObject(2, started.atOffset(java.time.ZoneOffset.UTC));
            query.setInt(3, RUNTIME_LOCK_CLASS);
            query.setInt(4, RUNTIME_LOCK_OBJECT);
            try (var result = query.executeQuery()) {
                return result.next();
            }
        }
    }

    /**
     * Count original cluster runtime sessions even when they have yet to publish an assignment.
     * @param connection current PostgreSQL transaction
     * @return count of currently granted shared runtime locks in this database
     * @throws SQLException if the lock catalogue cannot be queried
     */
    int clusterRuntimeSessions(Connection connection) throws SQLException {
        String sql = """
                SELECT COUNT(*) FROM pg_locks
                WHERE database = (SELECT oid FROM pg_database WHERE datname = current_database())
                  AND locktype = 'advisory' AND classid = ? AND objid = ?
                  AND objsubid = 2 AND mode = 'ShareLock' AND granted
                """;
        try (var query = connection.prepareStatement(sql)) {
            query.setInt(1, RUNTIME_LOCK_CLASS);
            query.setInt(2, RUNTIME_LOCK_OBJECT);
            try (var rows = query.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }

    /**
     * Use the shared database wall clock at the transaction's actual decision point.
     * @param connection current JDBC connection
     * @return current PostgreSQL wall time
     * @throws SQLException if the database clock cannot be read
     */
    Instant decisionTime(Connection connection) throws SQLException {
        try (var query = connection.createStatement(); var row = query.executeQuery("SELECT clock_timestamp()")) {
            row.next();
            return row.getTimestamp(1).toInstant();
        }
    }

    /**
     * Write one reserved control root while holding the ordinary metadata write lock.
     * @param connection current JDBC transaction
     * @param id reserved root address
     * @param value complete updated attributes
     * @throws IOException if the attributes cannot be encoded
     * @throws SQLException if the saved root cannot be written
     */
    void writeClusterValue(Connection connection, String id, AttributeMap value) throws IOException, SQLException {
        write(connection, id, new Snapshot(JsonAttributeStore.encode(value), true, false), read(connection, id) != null);
    }

    /** Internal SQL row representation; payloads are ordinary AttributeMaps encoded as JSON. */
    private record Snapshot(String document, boolean enrolled, boolean retired) { }

    /** One isolated database operation. */
    @FunctionalInterface
    interface SqlWork<T> {
        /**
         * Execute work on the connection owned by this transaction.
         * @param connection current JDBC connection
         * @return result returned to the transaction caller
         * @throws IOException if application work cannot be confirmed
         * @throws SQLException if a database operation fails
         */
        T run(Connection connection) throws IOException, SQLException;
    }
}
