package de.jadventure.data.world;

import io.agroal.api.AgroalDataSource;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import io.agroal.api.security.NamePrincipal;
import io.agroal.api.security.SimplePassword;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Describe an explicit portable database connection without retaining a password in the URL.
 *
 * <p>Construct the profile with the engine, location, user, password file and temporary-world setting. Connection setup
 * reads a bounded nonempty password file and gives the result to the pool. Used by {@link JdbcAttributeStore} to open
 * or initialize the selected database.</p>
 *
 * @param engine supported database engine
 * @param location database host and name for PostgreSQL, or the database location for H2
 * @param user database principal
 * @param passwordFile operator-supplied path to the password file
 * @param temporary whether the database serves the temporary-world profile
 */
public record DatabaseProfile(Engine engine, String location, String user, Path passwordFile, boolean temporary) {
    /** Supported JDBC network address or file path is supplied independently of the account service. */
    public enum Engine {
        /** Store the world in an explicitly selected local H2 database. */
        H2,
        /** Store the world in an explicitly selected PostgreSQL database. */
        POSTGRESQL
    }

    /** Exact authority and database name. Managed connection options are supplied separately. */
    private static final Pattern POSTGRES = Pattern.compile("[A-Za-z0-9._-]+(?::[0-9]{1,5})?/[A-Za-z0-9_-]+");
    /** Restrict the address to one database, separate from the filesystem profile. */
    public DatabaseProfile {
        if (user.isBlank() || passwordFile == null) {
            throw new IllegalArgumentException("Database user and password file are required");
        }
        if (engine == Engine.POSTGRESQL && !POSTGRES.matcher(location).matches()
                || engine == Engine.H2 && (!Path.of(location).isAbsolute() || location.indexOf(';') >= 0)) {
            throw new IllegalArgumentException("Invalid database location");
        }
    }

    /**
     * Build the bounded pool using standard JDBC drivers.
     * @param create whether the operator explicitly wants a new H2 file
     * @return bounded pool owned by the caller
     * @throws IOException if the supplied credential is unavailable or the pool cannot open
     */
    AgroalDataSource open(boolean create) throws IOException {
        if (!Files.isRegularFile(passwordFile, LinkOption.NOFOLLOW_LINKS) || Files.size(passwordFile) > 1024) {
            throw new IOException("Database password file must be a small regular file");
        }
        String password = Files.readString(passwordFile).strip();
        if (password.isEmpty()) {
            throw new IOException("Database password file is empty");
        }
        var configuration = new AgroalDataSourceConfigurationSupplier();
        var pool = configuration.connectionPoolConfiguration();
        pool.initialSize(1).minSize(1).maxSize(8).acquisitionTimeout(Duration.ofSeconds(3));
        var factory = pool.connectionFactoryConfiguration().jdbcUrl(url(create)).principal(new NamePrincipal(user))
                .credential(new SimplePassword(password)).loginTimeout(Duration.ofSeconds(3))
                .jdbcTransactionIsolation(java.sql.Connection.TRANSACTION_READ_COMMITTED)
                .connectionProviderClass(engine == Engine.H2 ? org.h2.Driver.class : org.postgresql.Driver.class);
        if (engine == Engine.POSTGRESQL) {
            factory.jdbcProperty("connectTimeout", "3").jdbcProperty("socketTimeout", "10");
        }
        try {
            return AgroalDataSource.from(configuration);
        } catch (SQLException failure) {
            throw new IOException("Database connection pool could not start");
        }
    }

    /**
     * Construct the JDBC address after validating the exact operator-supplied location.
     * @param create whether an H2 database may be created
     * @return connection location with fixed options
     */
    private String url(boolean create) {
        return switch (engine) {
            case H2 -> "jdbc:h2:file:" + location + ";LOCK_TIMEOUT=3000" + (create ? "" : ";IFEXISTS=TRUE");
            case POSTGRESQL -> "jdbc:postgresql://" + location;
        };
    }
}
