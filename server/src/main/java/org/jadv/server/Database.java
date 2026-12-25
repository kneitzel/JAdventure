package org.jadv.server;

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
import org.jboss.logging.Logger;

/** One explicitly selected JDBC store. No credentials enter the game protocol. */
@Singleton
final class Database {
    /** Null only for the isolated legacy meadow. */
    private final String url;
    /** Driver options kept separate from connection addresses and diagnostics. */
    private final Properties options = new Properties();

    /** Maximum simultaneous working connections, independent of the H2 anchor. */
    final int capacity;
    /** Published only after pool startup succeeds. Null during migration. */
    private volatile HikariDataSource pool;
    /** A released store must never fall back to opening direct connections. */
    private volatile boolean closed;

    /** Explicit selection for a new account store. */
    final String level;

    /** Reads deployment settings once, without expanding expressions in passwords. */
    Database() {
        this(System.getenv());
    }

    /**
     * Selects exactly one profile. A partial database configuration must not start the meadow.
     * @param environment deployment variables or isolated integration test settings
     * @throws IllegalArgumentException for missing or inconsistent settings
     */
    Database(Map<String, String> environment) {
        String profile = environment.get("JADV_DB_PROFILE");
        String size=environment.getOrDefault("JADV_DB_POOL_SIZE","6");
        if (!size.matches("[2-9]|[12][0-9]|3[0-2]"))
            throw new IllegalArgumentException("JADV_DB_POOL_SIZE muss zwischen 2 und 32 liegen.");
        capacity=Integer.parseInt(size);
        level=environment.getOrDefault("JADV_ACCOUNT_LEVEL","drachenwiese");
        if (!"drachenwiese".equals(level) && !Frontier.ID.equals(level)
                || profile==null && environment.containsKey("JADV_ACCOUNT_LEVEL")) {
            throw new IllegalArgumentException("Kontowelt und Datenbankprofil prüfen.");
        }
        if (profile == null && environment.keySet().stream().noneMatch(key -> key.startsWith("JADV_DB_"))) {
            url = null;
        } else if ("h2".equals(profile)) {
            if (environment.containsKey("JADV_DB_URL") || environment.containsKey("JADV_DB_USER")
                    || environment.containsKey("JADV_DB_PASSWORD")) {
                throw new IllegalArgumentException("H2 erwartet nur JADV_DB_PATH");
            }
            String path = Path.of(required(environment, "JADV_DB_PATH")).toAbsolutePath().normalize().toString();
            if (path.contains(";")) throw new IllegalArgumentException("Ungültiger H2-Pfad");
            url = "jdbc:h2:file:" + path;
        } else if ("postgresql".equals(profile)) {
            url = required(environment, "JADV_DB_URL");
            if (!url.startsWith("jdbc:postgresql://") || environment.containsKey("JADV_DB_PATH")) {
                throw new IllegalArgumentException("PostgreSQL erwartet JADV_DB_URL statt JADV_DB_PATH");
            }
            int query=url.indexOf('?');
            if (query>=0) for (String parameter:url.substring(query+1).split("&")) {
                var name=parameter.split("=",2)[0];
                if (name.equalsIgnoreCase("user") || name.equalsIgnoreCase("password")
                        || name.equalsIgnoreCase("connectTimeout") || name.contains("%"))
                    throw new IllegalArgumentException("Unzulässige PostgreSQL-Option");
            }
            options.setProperty("user", required(environment, "JADV_DB_USER"));
            options.setProperty("password", required(environment, "JADV_DB_PASSWORD"));
            options.setProperty("connectTimeout", "5");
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
    boolean configured() { return url != null; }

    /**
     * Applies database migrations before opening the account listeners.
     * @return whether the store is prepared
     * @throws IllegalStateException on failed initialisation
     */
    boolean initialize() {
        if (url == null) return false;
        try {
            int version = transaction(connection -> {
                int schema=Migrations.apply(connection,level);
                Releases.verify(connection);
                return schema;
            });
            Logger.getLogger(Database.class).infof("JAdventure DB · Schema %d", version);
            return true;
        } catch (SQLException failure) {
            if ("JA015".equals(failure.getSQLState()))
                throw new IllegalStateException("JA015 · H2-Migration unvollständig. Datei sichern und geprüften Stand wiederherstellen.");
            // Driver messages may include deployment settings.
            throw new IllegalStateException("Datenbankstart fehlgeschlagen (SQLState " + failure.getSQLState() + ")");
        }
    }

    /** Unused connection that keeps the embedded file open while the server is running. */
    private Connection anchor;

    /** Start pooling after migration and retain H2 even when no worker is connected. */
    synchronized void retain() {
        if (closed) throw new IllegalStateException("Datenbank geschlossen.");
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
            pool=new HikariDataSource(config);
        } catch (SQLException | RuntimeException failure) {
            release();
            // Driver exceptions may include credentials, hosts or database paths.
            throw new IllegalStateException("Datenbankpool nicht verfügbar.");
        }
    }

    /** Shut down working connections first, then release the embedded file. */
    synchronized void release() {
        if (closed) return;
        closed=true;
        try {
            if (pool!=null) pool.close();
        } finally {
            if (anchor!=null) {
                try {
                    anchor.close();
                } catch (SQLException failure) {
                    throw new IllegalStateException("H2-Abschluss fehlgeschlagen (SQLState "+failure.getSQLState()+")");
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
    <T> T transaction(Work<T> work) throws SQLException {
        long started=System.nanoTime();
        T result=null;
        boolean committed=false;
        try (Connection connection = borrow()) {
            connection.setAutoCommit(false);
            try {
                result = work.run(connection);
                connection.commit();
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

    /**
     * Operation sharing one transaction across repositories.
     * @param <T> value returned after commit
     */
    @FunctionalInterface
    interface Work<T> {
        /**
         * Performs work without closing the connection.
         * @param connection current transaction
         * @return result independent of open cursors
         * @throws SQLException to abort the transaction
         */
        T run(Connection connection) throws SQLException;
    }

    /** Transaction costs including connection acquisition. */
    private final de.jadventure.world.Timings timings=new de.jadventure.world.Timings();
    /** Unsuccessful transactions including rejected writes. */
    private final java.util.concurrent.atomic.AtomicLong failures=new java.util.concurrent.atomic.AtomicLong();

    /** @return aggregate store health without credentials or addresses */
    String report() {
        if (url==null) return "Datenbank nicht eingerichtet\n";
        var running=pool;
        var state=running==null ? null : running.getHikariPoolMXBean();
        String usage=state==null ? "" : "Pool "+state.getActiveConnections()+" frei "+state.getIdleConnections()
                +" Maximum "+capacity+" Wartende "+state.getThreadsAwaitingConnection()+"\n";
        return usage+"Datenbank "+(url.startsWith("jdbc:h2:")?"H2":"PostgreSQL")+" Fehler "+failures.get()+"\n"
                +timings.report("Transaktionen");
    }
}
