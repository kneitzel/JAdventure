package org.jadv.server.adapter.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import org.jadv.server.account.Accounts;
import org.jadv.server.cluster.Registry;
import org.jadv.server.adapter.jdbc.schema.ZoneSchema;
import org.jadv.server.cluster.ZoneFence;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.Releases;
import org.jadv.server.inventory.StockReads;
import org.jadv.server.operations.Maintenance;
import org.jadv.server.port.Transactions;
import org.jboss.logging.Logger;

/** One explicitly selected JDBC store. No credentials enter the game protocol. */
@Singleton
public final class Database implements Transactions.Paged, org.jadv.server.cluster.ZoneTransactions,
        org.jadv.server.inventory.Possessions.Store {
    @Override public int pageSize() { return settings.getGameplay().pages(); }

    @Override public void recordLock(long nanos) { locks.record(nanos); }

    /** Null only for the isolated legacy meadow. */
    private final String url;
    /** Driver options kept separate from connection addresses and diagnostics. */
    private final Properties options = new Properties();

    /** Optional shared pool for a second activation in this process. */
    private Database parent;

    /** Isolate the activation fence while retaining the exact booking pool.
     * @return scoped database view without a pool of its own
     * @throws IllegalStateException outside a running service */
    public Database scope() {
        if (!pooled() || parent!=null) throw new IllegalStateException("Kein aktiver Buchungspool.");
        var view=new Database(settings,false);
        view.parent=this;
        return view;
    }

    /** Count stock reads in this logical store, also when a scoped view borrows the parent pool. */
    @lombok.Getter
    private final StockReads stockReads=new StockReads();

    /** Published before a cluster service can use any gameplay repository. */
    volatile ZoneFence fence;

    /** @return published before a cluster service can use any gameplay repository */
    public ZoneFence fence() { return fence; }

    /** @param value published before a cluster service can use any gameplay repository */
    public void bindFence(ZoneFence value) { fence=value; }

    /** Maximum simultaneous working connections, independent of the standalone guard. */
    @lombok.Getter
    private final int capacity;
    /** Published only after pool startup succeeds. Null during migration. */
    private volatile HikariDataSource pool;
    /** Pool shutdown waits for borrowers, including queued acquisitions and commit. */
    private final java.util.concurrent.locks.ReentrantReadWriteLock lifecycle=
            new java.util.concurrent.locks.ReentrantReadWriteLock(true);
    /** A released store must never fall back to opening direct connections. */
    private volatile boolean closed;

    /** Explicit selection for a new account store. */
    @lombok.Getter
    private final String level;

    /** Validated deployment options shared by account repositories. */
    @lombok.Getter
    private final ServerSettings settings;

    /** Reads deployment settings once, without expanding expressions in passwords. */
    Database() {
        this(ServerSettings.deployment(),ServerSettings.deployment().isLocal());
    }

    /**
     * Selects exactly one profile. A partial database configuration must not start the meadow.
     * @param environment deployment variables or isolated integration test settings
     * @throws IllegalArgumentException for missing or inconsistent settings
     */
    public Database(Map<String, String> environment) {
        this(environment,true);
    }

    /**
     * Prevents service and inspection connections from creating a missing H2 store.
     * @param environment deployment snapshot
     * @param create whether migration may create a file
     * @throws IllegalArgumentException on missing or incompatible settings
     */
    public Database(Map<String,String> environment,boolean create) {
        this(new ServerSettings(environment),create);
    }

    /**
     * Maps a validated deployment to exactly one driver profile.
     * @param settings shared startup snapshot
     * @param create whether migration may create a file
     * @throws IllegalArgumentException on invalid database settings
     */
    public Database(ServerSettings settings,boolean create) {
        this.settings=settings;
        var environment=settings.getValues();
        String profile = environment.get("JADV_DB_PROFILE");
        String size=environment.getOrDefault("JADV_DB_POOL_SIZE","6");
        if (!size.matches("[2-9]|[12][0-9]|3[0-2]"))
            throw new IllegalArgumentException("JADV_DB_POOL_SIZE muss zwischen 2 und 32 liegen.");
        capacity=Integer.parseInt(size);
        level=environment.getOrDefault("JADV_ACCOUNT_LEVEL","drachenwiese");
        boolean imported=ServerSettings.AUTHORED_WORLD.equals(level);
        if (!"drachenwiese".equals(level) && !ServerSettings.FRONTIER.equals(level) && !imported
                || profile==null && environment.containsKey("JADV_ACCOUNT_LEVEL")
                || imported && (settings.getMode()!=ServerSettings.Mode.STANDALONE || settings.isLocal())) {
            throw new IllegalArgumentException("JADV_ACCOUNT_LEVEL und JADV_DB_PROFILE prüfen.");
        }
        if (profile == null && environment.keySet().stream().noneMatch(key -> key.startsWith("JADV_DB_"))) {
            url = null;
        } else if ("h2".equals(profile)) {
            for (String key:java.util.List.of("JADV_DB_URL","JADV_DB_USER","JADV_DB_PASSWORD"))
                if (environment.containsKey(key)) throw new IllegalArgumentException("JADV_DB_PROFILE=h2 widerspricht "+key);
            String path;
            try {
                path=Path.of(required(environment,"JADV_DB_PATH")).toAbsolutePath().normalize().toString();
            } catch (java.nio.file.InvalidPathException failure) {
                throw new IllegalArgumentException("JADV_DB_PATH prüfen.");
            }
            if (path.contains(";")) throw new IllegalArgumentException("JADV_DB_PATH · Ungültiger H2-Pfad");
            url = "jdbc:h2:file:" + path + (create?"":";IFEXISTS=TRUE");
        } else if ("postgresql".equals(profile)) {
            url = required(environment, "JADV_DB_URL");
            if (environment.containsKey("JADV_DB_PATH"))
                throw new IllegalArgumentException("PostgreSQL erwartet JADV_DB_URL statt JADV_DB_PATH");
            options.setProperty("user", required(environment, "JADV_DB_USER"));
            options.setProperty("password", required(environment, "JADV_DB_PASSWORD"));
            options.setProperty("connectTimeout", "5");
            if (settings.getMode()==ServerSettings.Mode.CLUSTER) options.setProperty("socketTimeout","4");
        } else {
            throw new IllegalArgumentException("JADV_DB_PROFILE muss h2 oder postgresql sein");
        }
    }

    /**
     * Reads a nonempty setting without exposing its contents on failure.
     * @param environment deployment settings
     * @param name required variable
     * @return original value
     * @throws IllegalArgumentException if missing or blank
     */
    private static String required(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " fehlt");
        return value;
    }

    /**
     * Checks the configured operating mode.
     * @return true in database mode, false for the meadow
     */
    public boolean configured() { return url != null; }

    /**
     * Applies database migrations before opening the account listeners.
     * @return whether the store is prepared
     * @throws IllegalStateException on failed initialisation
     */
    public boolean initialize() {
        if (url == null) return false;
        migrate();
        return true;
    }

    /**
     * Installs missing schema versions without creating any accounts.
     * @throws IllegalStateException on failed migration or invalid content
     */
    public void migrate() {
        try {
            int version = transaction(connection -> {
                checkMode(connection);
                int schema=WorldSetup.apply(connection,level);
                Releases.verify(connection);
                return schema;
            });
            Logger.getLogger(Database.class).infof("JAdventure DB · Schema %d", version);
        } catch (SQLException failure) {
            if ("JA015".equals(failure.getSQLState()))
                throw new IllegalStateException("JA015 · H2-Migration unvollständig. Datei sichern und geprüften Stand wiederherstellen.");
            // Driver messages may include deployment settings.
            throw new IllegalStateException("Datenbankstart fehlgeschlagen (SQLState " + failure.getSQLState() + ")");
        }
    }

    /**
     * Inspects an existing deployment without creating or migrating anything.
     * @param requireAdmin false only before the dedicated bootstrap
     * @throws IllegalStateException for an unavailable or incompatible deployment
     */
    public void verify(boolean requireAdmin) { verify(requireAdmin,false); }

    /** Inspect service readiness through the same read-only connection as the schema.
     * @param requireAdmin expect at least one administrator
     * @param ready also require an open local role or, for bootstrap, an open deployment
     * @throws IllegalStateException on incomplete or closed deployment */
    public void verify(boolean requireAdmin,boolean ready) {
        String address=url.startsWith("jdbc:h2:")?url+";ACCESS_MODE_DATA=r;TRACE_LEVEL_FILE=0":url;
        try (var connection=DriverManager.getConnection(address,options)) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            checkMode(connection);
            WorldSetup.verify(connection,level,requireAdmin);
            if (ready) {
                var barrier=Maintenance.read(connection,false);
                if (barrier.plan()!=null) {
                    if (!requireAdmin || settings.getMode()!=ServerSettings.Mode.CLUSTER) throw ZoneSchema.stale();
                    var node=NodeSettings.read(settings).self();
                    if (barrier.covers(node.zone(),node.id())) throw ZoneSchema.stale();
                }
            }
            connection.rollback();
        } catch (SQLException failure) {
            String message=switch (failure.getSQLState()) {
                case "JA001" -> "Schemaversion prüfen.";
                case "JA002" -> "JADV_ACCOUNT_LEVEL prüfen.";
                case "JA003" -> "Katalogfassung prüfen.";
                case "JA005" -> "Bestandskopf fehlt.";
                case "JA016" -> "Aktiver Administrator fehlt.";
                case null, default -> "Verbindung und Migration prüfen.";
            };
            throw new IllegalStateException("Datenbankstart fehlgeschlagen · "+message);
        } catch (RuntimeException failure) {
            throw new IllegalStateException("Datenbankstart fehlgeschlagen · Inhaltsfassung prüfen.");
        }
    }

    /** Forbid unfenced standalone operation on an enrolled booking target.
     * @param c connection before migration or service startup
     * @throws SQLException if cluster membership would be bypassed */
    private void checkMode(Connection c) throws SQLException {
        if (!url.startsWith("jdbc:postgresql:") || settings.getMode()==ServerSettings.Mode.CLUSTER) return;
        try (var q=c.createStatement();var r=q.executeQuery("SELECT to_regnamespace('zone_store')")) {
            if (r.next() && r.getString(1)!=null) throw ZoneSchema.stale();
        }
    }

    /** Keep the H2 file open or hold the exclusive PostgreSQL standalone lock until shutdown. */
    private Connection anchor;
    /** PostgreSQL standalone generation, replaced only by the next exclusive owner. */
    private volatile java.util.UUID standalone;
    /** Never resume a process after losing its standalone connection or generation. */
    @lombok.Getter(value=lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent=true)
    private volatile boolean retired;

    /** Check the long-lived connection independently of pool health.
     * @return whether the process can keep serving */
    public boolean checkService() {
        if (standalone!=null) {
            try { if (!anchor.isValid(2)) retired=true; }
            catch (SQLException failure) { retired=true; }
        }
        return !retired;
    }

    /** Serialize every transaction with a standalone handoff, even after losing the anchor.
     * @param connection current pool transaction
     * @throws SQLException when a replacement has already started */
    private void checkStandalone(Connection connection) throws SQLException {
        if (retired) throw ZoneSchema.stale();
        try (var q=connection.prepareStatement("SELECT id FROM accounts.standalone WHERE id=1 AND boot=? FOR SHARE")) {
            q.setObject(1,standalone);
            try (var row=q.executeQuery()) {
                if (!row.next()) {
                    retired=true;
                    throw ZoneSchema.stale();
                }
            }
        }
    }

    /** Distinguish runtime pool acquisition from offline administration.
     * @return whether the service is running with a pool instead of an offline connection */
    public boolean pooled() { return !closed && (pool!=null || parent!=null && parent.pooled()); }

    /** Bound the independent registry heartbeat, even during a half-open connection. */
    public void boundRegistry() { options.setProperty("socketTimeout","4"); }

    /** Hold one existing pool slot without an open transaction while a boot awaits assignment.
     * @param pool directory connections
     * @param connection session holding the shared maintenance exclusion */
    public record Standby(HikariDataSource pool,Connection connection) implements AutoCloseable {
        /** Refuse another allocation attempt after losing the session.
         * @return whether the exclusion is still held */
        public boolean valid() {
            try { return connection.isValid(2); }
            catch (SQLException failure) { return false; }
        }

        /** Retire the physical connection so a session lock can never return to the pool. */
        @Override public void close() {
            try { pool.evictConnection(connection); }
            finally {
                try { connection.close(); }
                catch (SQLException failure) { System.err.println("Warteschutz nicht bestätigt."); }
            }
        }
    }

    /** Respect offline moves even when the candidate owns no public activation yet.
     * @return guard held through the first exclusive claim
     * @throws SQLException on conflicting maintenance or an unavailable connection */
    public Standby standby() throws SQLException {
        var running=pool;
        if (running==null) throw ZoneSchema.stale();
        var guard=new Standby(running,running.getConnection());
        try {
            var c=guard.connection;
            try (var sql=c.createStatement();var r=sql.executeQuery("SELECT pg_try_advisory_lock_shared(1245996121)")) {
                if (!r.next() || !r.getBoolean(1)) throw ZoneSchema.stale();
            }
            Registry.available(c);
            c.commit();
            return guard;
        } catch (SQLException | RuntimeException failure) {
            guard.close();
            throw failure;
        }
    }

    /** Run a single offline maintenance operation. Hold a session advisory lock without
     * an open SQL transaction while individual targets commit independently.
     * @param action offline operation
     * @throws SQLException on conflicting maintenance or database failure */
    public void maintenance(Offline action) throws SQLException {
        if (closed || pool!=null) throw ZoneSchema.stale();
        if (url.startsWith("jdbc:h2:")) {
            var file=Path.of(settings.getValues().get("JADV_DB_PATH")+".maintenance");
            try (var channel=java.nio.channels.FileChannel.open(file,java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.WRITE);var guard=channel.tryLock()) {
                if (guard==null) throw ZoneSchema.stale();
                action.run();
            } catch (java.io.IOException failure) { throw ZoneSchema.stale(); }
            return;
        }
        try (var connection=DriverManager.getConnection(url,options)) {
            exclusive(connection);
            action.run();
        }
    }

    /** Share one exclusion between offline commands and a PostgreSQL standalone server.
     * @param connection dedicated session held until release
     * @throws SQLException on conflicting ownership or an unavailable server */
    private static void exclusive(Connection connection) throws SQLException {
        try (var sql=connection.createStatement();var rows=sql.executeQuery("SELECT pg_try_advisory_lock(1245996121)")) {
            if (!rows.next() || !rows.getBoolean(1)) throw ZoneSchema.stale();
        }
    }

    /** Administrative work across separately committed targets. */
    @FunctionalInterface
    public interface Offline {
        /** Perform one restartable maintenance step.
         * @throws SQLException when a step could not be confirmed */
        void run() throws SQLException;
    }

    /** Poll without a simulation fence so a waiting boot also observes maintenance.
     * @return authoritative deployment state
     * @throws IllegalStateException on unavailable storage */
    public Maintenance barrier() {
        try { return control(c->Maintenance.read(c,false)); }
        catch (SQLException failure) { throw new IllegalStateException("Wartung nicht geprüft."); }
    }

    /** Bar automatic restart and exclude simultaneous standalone PostgreSQL processes.
     * @throws IllegalStateException on maintenance, a concurrent service or missing storage */
    public void allowStart() {
        try {
            if (settings.getMode()==ServerSettings.Mode.CLUSTER) {
                var node=NodeSettings.read(settings).self();
                control(c->{ Maintenance.permit(c,node.zone(),node.id()); return null; });
            } else if (url.startsWith("jdbc:postgresql:")) {
                startStandalone();
            } else {
                control(c->{ Maintenance.permit(c,"Einzelserver",null); return null; });
            }
        } catch (SQLException failure) { throw new IllegalStateException("Wartung oder laufenden Dienst prüfen."); }
    }

    /** Publish the new generation on the very session that owns the PostgreSQL lock.
     * Losing that session while waiting for permission must abort the pending change.
     * @throws SQLException when the lock, permission or generation cannot be confirmed */
    private void startStandalone() throws SQLException {
        var connection=DriverManager.getConnection(url,options);
        try {
            exclusive(connection);
            connection.setAutoCommit(false);
            Maintenance.permit(connection,"Einzelserver",null);
            var boot=java.util.UUID.randomUUID();
            try (var q=connection.prepareStatement("""
                    INSERT INTO accounts.standalone VALUES(1,?)
                    ON CONFLICT(id) DO UPDATE SET boot=excluded.boot
                    """)) {
                q.setObject(1,boot);
                q.executeUpdate();
            }
            connection.commit();
            connection.setAutoCommit(true);
            anchor=connection;
            standalone=boot;
        } catch (SQLException | RuntimeException | Error failure) {
            try { connection.close(); }
            catch (SQLException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    /** Start pooling after migration and retain H2 even when no worker is connected. */
    public synchronized void retain() {
        if (closed || parent!=null) throw new IllegalStateException("Kein eigener Datenbankpool.");
        if (url==null || pool!=null) return;
        try {
            if (url.startsWith("jdbc:h2:")) anchor=DriverManager.getConnection(url+";WRITE_DELAY=0",options);
            var config=new HikariConfig();
            config.setPoolName("JAdventure");
            config.setJdbcUrl(url);
            config.setDataSourceProperties(options);
            config.setMaximumPoolSize(capacity);
            config.setMinimumIdle(1);
            config.setConnectionTimeout(2000);
            config.setValidationTimeout(1000);
            config.setAutoCommit(false);
            // The local socket timeout cannot release a row lock while the entire JVM is suspended.
            if (options.containsKey("socketTimeout")) {
                config.setIsolateInternalQueries(true);
                config.setConnectionInitSql("SET idle_in_transaction_session_timeout='2s'");
            }
            pool=new HikariDataSource(config);
        } catch (SQLException | RuntimeException failure) {
            shutdown();
            // Driver exceptions may include credentials, hosts or database paths.
            throw new IllegalStateException("Datenbankpool nicht verfügbar.");
        }
    }

    /** Wait for all borrowers before closing the pool and releasing the file or PostgreSQL guard.
     * @throws IllegalStateException on a recursive close or failure to release the service connection */
    public void release() {
        if (lifecycle.getReadHoldCount()!=0) throw new IllegalStateException("Transaktion aktiv.");
        lifecycle.writeLock().lock();
        try { shutdown(); }
        finally { lifecycle.writeLock().unlock(); }
    }

    /** Serialize final closure with the first pool opening. */
    private synchronized void shutdown() {
        if (closed) return;
        closed=true;
        try {
            if (pool!=null) pool.close();
        } finally {
            if (anchor!=null) {
                try {
                    anchor.close();
                } catch (SQLException failure) {
                    throw new IllegalStateException("Abschluss der Dienstverbindung fehlgeschlagen (SQLState "+failure.getSQLState()+")");
                } finally {
                    anchor=null;
                }
            }
        }
    }

    /**
     * @return short-lived logical connection, or a direct one during offline setup
     * @throws SQLException when closing, unavailable or all slots remain busy
     */
    private Connection borrow() throws SQLException {
        var running=pool;
        if (closed) throw new SQLException("Datenbank geschlossen.","08003");
        return running==null ? DriverManager.getConnection(Objects.requireNonNull(url),options)
                : running.getConnection();
    }

    /**
     * Runs one unit of work on an exclusive connection. Only this method owns commit and close.
     * @param work caller's queries and writes
     * @param <T> materialised result type
     * @return result after commit
     * @throws SQLException on connection, operation or commit failure
     */
    @Override
    public <T> T transaction(Work<T> work) throws SQLException {
        var guard=fence;
        if (settings.getMode()==ServerSettings.Mode.CLUSTER && (parent!=null || pool!=null) && guard==null) throw ZoneSchema.stale();
        try { return ScopedValue.where(StockReads.STORE,stockReads).call(()->execute(work,guard)); }
        catch (SQLException failure) {
            if (guard!=null && (failure instanceof java.sql.SQLTransientConnectionException ||
                    failure.getSQLState()!=null && failure.getSQLState().startsWith("08"))) guard.getClock().stop();
            throw failure;
        }
    }

    /** Separate lifecycle transaction for offline enrollment and changing the fence itself.
     * @param work ownership operation
     * @param <T> result type
     * @return committed result
     * @throws SQLException on ownership or storage failure */
    public <T> T control(Work<T> work) throws SQLException { return execute(work,null); }

    /** Hold any writer fence across the full unit of work.
     * @param work database operation
     * @param guard mandatory authority for clustered gameplay
     * @param <T> result type
     * @return committed result
     * @throws SQLException on storage failure or expired ownership */
    public <T> T execute(Work<T> work,ZoneFence guard) throws SQLException {
        if (parent!=null) {
            if (closed) throw ZoneSchema.stale();
            return parent.execute(work,guard);
        }
        lifecycle.readLock().lock();
        try { return complete(work,guard); }
        finally { lifecycle.readLock().unlock(); }
    }

    /** Complete on the original connection before releasing the pool lease.
     * @param work caller's transaction
     * @param guard optional authority in this database
     * @param <T> materialised result type
     * @return result after commit
     * @throws SQLException on transaction failure */
    private <T> T complete(Work<T> work,ZoneFence guard) throws SQLException {
        long started=System.nanoTime();
        T result=null;
        boolean committed=false;
        try (Connection connection = borrow()) {
            loan.record(System.nanoTime()-started);
            connection.setAutoCommit(false);
            try {
                long at=System.nanoTime();
                try {
                    if (guard!=null) guard.check(connection);
                    if (standalone!=null) checkStandalone(connection);
                    result = work.run(connection);
                    Accounts.validate(connection);
                    if (guard!=null) guard.check(connection);
                }
                finally { statements.record(System.nanoTime()-at); }
                at=System.nanoTime();
                try { connection.commit(); }
                finally { commitTime.record(System.nanoTime()-at); }
                committed=true;
                return result;
            } catch (SQLException | RuntimeException | Error failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    failure.addSuppressed(rollback);
                }
                throw failure;
            }
        } catch (SQLException | RuntimeException | Error failure) {
            if (committed && !(failure instanceof Error)) {
                Logger.getLogger(Database.class).warn("Verbindung nach bestätigter Transaktion nicht sauber geschlossen.");
                return result;
            }
            failures.incrementAndGet();
            throw failure;
        } finally {
            timings.record(System.nanoTime()-started);
        }
    }

    /** Successful connection acquisition. */
    private final de.jadventure.world.movement.Timings loan=new de.jadventure.world.movement.Timings();
    /** Transaction body including statement execution, locking and mapping. */
    private final de.jadventure.world.movement.Timings statements=new de.jadventure.world.movement.Timings();
    /** Commit attempt including lost responses. */
    private final de.jadventure.world.movement.Timings commitTime=new de.jadventure.world.movement.Timings();
    /** Explicit checkpoint and ledger lock acquisition, a subset of transaction body time. */
    private final de.jadventure.world.movement.Timings locks=new de.jadventure.world.movement.Timings();
    /** Transaction costs including connection acquisition. */
    private final de.jadventure.world.movement.Timings timings=new de.jadventure.world.movement.Timings();
    /** Unsuccessful transactions including rejected writes. */
    private final java.util.concurrent.atomic.AtomicLong failures=new java.util.concurrent.atomic.AtomicLong();

    /** @return aggregate store health without credentials or addresses */
    public String report() {
        if (parent!=null) return parent.report();
        if (url==null) return "Datenbank nicht eingerichtet\n";
        var running=pool;
        var state=running==null ? null : running.getHikariPoolMXBean();
        String usage=state==null ? "" : "Pool "+state.getActiveConnections()+" frei "+state.getIdleConnections()
                +" Maximum "+capacity+" Wartende "+state.getThreadsAwaitingConnection()+"\n";
        return usage+"Datenbank "+(url.startsWith("jdbc:h2:")?"H2":"PostgreSQL")+" Fehler "+failures.get()+"\n"
                +loan.report("Ausleihe")+locks.report("Sperrzeit")+statements.report("SQL")
                +commitTime.report("Commit")+timings.report("Transaktionen");
    }
}
