package org.jadv.server.preview;

import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import org.jadv.protocol.message.Game;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.TestStore;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.release.WorldContentImport;

/** Explicit preparation and admission guard for disposable local test accounts. */
public final class LocalTestSetup {
    /** Private one-time output of the preparation command. */
    private static final String CREDENTIALS = "access.json";
    /** Permission required for keeping or resuming a saved access file. */
    private static final Set<PosixFilePermission> PRIVATE_ACCESS=Set.copyOf(PosixFilePermissions.fromString("rw-------"));
    /** Exact roles and account order shared by both disposable store profiles. */
    private static final List<String> LOGINS=List.of("test-admin","test-editor","test-player-1","test-player-2",
            "test-player-3","test-player-4","test-player-5","test-player-6");

    /** Utility class. */
    private LocalTestSetup() {}

    /**
     * Test-only credentials kept outside the world package.
     * @param name isolated login
     * @param password randomly chosen local password
     */
    public record Login(String name, String password) {
        /** @return an identifier without the password */
        @Override public String toString() { return name; }
    }

    /**
     * Prepares a disposable account store and writes its credentials to a private, initially empty directory.
     * @param database explicitly selected standalone test store
     * @param directory exact parent of an H2 world file, or private credentials directory for PostgreSQL
     * @throws IllegalStateException if preparation would reuse files or a required operation fails
     */
    public static void prepare(Database database, Path directory) {
        if (!TestStore.enabled(database) || !WorldContentImport.REALM.equals(database.getLevel())) {
            throw new IllegalStateException("Testvorbereitung nur für einen isolierten Bestand mit " + ServerSettings.TEST_MODE + "=1.");
        }
        try {
            var root=directory.toRealPath();
            boolean postgres="postgresql".equals(database.getSettings().getValues().get("JADV_DB_PROFILE"));
            if (postgres) {
                database.maintenance(()->preparePostgres(database,root));
            } else {
                var contentDb=Path.of(database.getSettings().getValues().get("JADV_DB_PATH")).toAbsolutePath().normalize();
                if (!root.equals(contentDb.getParent().toRealPath()) || !contentDb.getFileName().toString().equals("world"))
                    throw new IOException("Der H2-Pfad muss world im neuen Testverzeichnis sein.");
                try (var files=Files.list(root)) {
                    if (files.findAny().isPresent()) throw new IOException("Leeres Testverzeichnis erforderlich.");
                }
                database.migrate();
                installH2(database,root.resolve(CREDENTIALS));
            }
        } catch (IOException | SQLException failure) {
            throw new IllegalStateException("Isolierter Testbestand konnte nicht eingerichtet werden.",failure);
        }
    }

    /**
     * @param database explicitly selected PostgreSQL store while holding its standalone exclusion
     * @param root private directory, empty or containing the exact credentials from an interrupted preparation
     * @throws SQLException if access cannot be prepared or the file differs from an already marked store
     */
    private static void preparePostgres(Database database,Path root) throws SQLException {
        database.verify(false,true);
        try {
            if (Files.getPosixFilePermissions(root).stream().anyMatch(LocalTestSetup::externalPermission))
                throw new IOException("Privates Testverzeichnis erforderlich.");
            var credentials=root.resolve(CREDENTIALS);
            try (var files=Files.list(root)) {
                if (files.anyMatch(file->!file.equals(credentials))) throw new IOException("Privates Testverzeichnis prüfen.");
            }
            boolean saved=Files.exists(credentials,LinkOption.NOFOLLOW_LINKS);
            var accounts=saved?readAccess(credentials):newLogins();
            database.transaction(connection->{
                if (TestStore.marked(connection)) {
                    if (!saved) throw new SQLException("Zugangsdatei des vorbereiteten Testbestands fehlt.","JA035");
                    verifyAccess(connection,accounts);
                    return null;
                }
                verifyEmpty(connection);
                if (!saved) {
                    try { writeAccess(credentials,accounts); }
                    catch (IOException failure) {
                        throw new SQLException("Private Testzugangsdatei konnte nicht geschrieben werden.","JA035",failure);
                    }
                }
                installAccounts(connection,accounts);
                return null;
            });
        } catch (IOException failure) {
            throw new SQLException("Private Testzugangsdatei prüfen.","JA035",failure);
        }
    }

    /**
     * @param permission portable access mode
     * @return whether the permission grants access beyond the directory owner
     */
    private static boolean externalPermission(PosixFilePermission permission) {
        return permission!=PosixFilePermission.OWNER_READ && permission!=PosixFilePermission.OWNER_WRITE
                && permission!=PosixFilePermission.OWNER_EXECUTE;
    }

    /** @return fresh private credentials for the exact bootstrap accounts */
    private static List<Login> newLogins() {
        return LOGINS.stream().map(name->new Login(name,Passwords.token())).toList();
    }

    /**
     * @param credentials exact private access file
     * @return validated set with the original login order and generated-token format
     * @throws IOException if the file is absent, invalid or available beyond its owner
     */
    private static List<Login> readAccess(Path credentials) throws IOException {
        if (!Files.isRegularFile(credentials,LinkOption.NOFOLLOW_LINKS)
                || !Files.getPosixFilePermissions(credentials).equals(PRIVATE_ACCESS)
                || Files.size(credentials)>4096) throw new IOException("Private Testzugangsdatei prüfen.");
        List<Login> accounts=Game.JSON.readValue(Files.readString(credentials),new TypeReference<List<Login>>() {});
        if (accounts==null || accounts.size()!=LOGINS.size()) throw new IOException("Testzugangssatz ist unvollständig.");
        for (int i=0;i<accounts.size();i++) {
            var account=accounts.get(i);
            if (account==null || !LOGINS.get(i).equals(account.name()) || account.password()==null
                    || !account.password().matches("[A-Za-z0-9_-]{43}")) throw new IOException("Testzugangssatz ist ungültig.");
        }
        return accounts;
    }

    /**
     * @param connection transaction on an already marked account store
     * @param accounts previously supplied private login file
     * @throws SQLException if the exact existing accounts, roles or secrets differ
     */
    private static void verifyAccess(Connection connection,List<Login> accounts) throws SQLException {
        try (var query=connection.createStatement();var rows=query.executeQuery("""
                SELECT login,password_hash,active,must_change_password,admin,wizard FROM accounts.account ORDER BY login
                """)) {
            for (int i=0;i<accounts.size();i++) {
                var account=accounts.get(i);
                if (!rows.next() || !account.name().equals(rows.getString(1)) || !rows.getBoolean(3) || rows.getBoolean(4)
                        || rows.getBoolean(5)!=(i==0) || rows.getBoolean(6)!=(i==1)
                        || !Passwords.matches(account.password(),rows.getString(2)))
                    throw new SQLException("Zugangsdatei stimmt nicht mit dem vorbereiteten Testbestand überein.","JA035");
            }
            if (rows.next()) throw new SQLException("Zugangsdatei stimmt nicht mit dem vorbereiteten Testbestand überein.","JA035");
        }
    }

    /**
     * @param credentials absent file in the private directory
     * @param accounts exact generated test logins
     * @throws IOException if the file cannot be safely created and written
     */
    private static void writeAccess(Path credentials,List<Login> accounts) throws IOException {
        var encoded=Game.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(accounts);
        Files.createFile(credentials,PosixFilePermissions.asFileAttribute(PRIVATE_ACCESS));
        try {
            Files.writeString(credentials,encoded,StandardOpenOption.WRITE);
            try (var file=FileChannel.open(credentials,StandardOpenOption.WRITE)) { file.force(true); }
        } catch (IOException failure) {
            try { Files.deleteIfExists(credentials); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    /**
     * @param database migrated embedded test store
     * @param credentials new private access file
     * @throws IOException if a private credentials file cannot be created
     * @throws SQLException if the store rejects the complete batch of accounts and its marker
     */
    private static void installH2(Database database,Path credentials) throws IOException,SQLException {
        var accounts=newLogins();
        writeAccess(credentials,accounts);
        boolean[] readyToCommit={false};
        try {
            database.transaction(connection->{
                verifyEmpty(connection);
                installAccounts(connection,accounts);
                readyToCommit[0]=true;
                return null;
            });
        } catch (SQLException | RuntimeException failure) {
            // A lost commit acknowledgement must not destroy the only copy of possibly committed credentials.
            if (!readyToCommit[0]) {
                try { Files.deleteIfExists(credentials); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    /**
     * @param connection transaction on the previously checked empty store
     * @param accounts exact eight disposable logins
     * @throws SQLException if a login or its readiness marker cannot be installed
     */
    private static void installAccounts(Connection connection,List<Login> accounts) throws SQLException {
        for (int i=0;i<accounts.size();i++) {
            var account=accounts.get(i);
            Accounts.insert(connection,account.name(),Passwords.hash(account.password()),false,i==0,i==1);
        }
        try (var add=connection.createStatement()) {
            add.executeUpdate("INSERT INTO game_world.local_test (id) VALUES (1)");
        }
    }

    /**
     * Requires explicit test mode and the committed database marker.
     * @param database server database
     * @throws IllegalStateException on a normal or unprepared store
     */
    public static void requirePrepared(Database database) {
        if (!TestStore.enabled(database) || !"h2".equals(database.getSettings().getValues().get("JADV_DB_PROFILE")))
            throw new IllegalStateException("Dieser Befehl benötigt einen vorbereiteten H2-Testbestand.");
        TestStore.verifyMode(database);
    }

    /**
     * Reads one prepared login for an isolated scenario.
     * @param database already selected local test database
     * @return the first of six disposable player logins
     * @throws IOException if the local credentials are unavailable
     */
    public static Login player(Database database) throws IOException {
        requirePrepared(database);
        var root = Path.of(database.getSettings().getValues().get("JADV_DB_PATH")).toAbsolutePath().getParent().toRealPath();
        var credentials = root.resolve(CREDENTIALS);
        if (!Files.isRegularFile(credentials, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Zugangsdatei des Testbestands fehlt.");
        }
        List<Login> logins = Game.JSON.readValue(Files.readString(credentials), new TypeReference<List<Login>>() {});
        return logins.stream().filter(login -> login.name().equals("test-player-1")).findFirst()
                .orElseThrow(() -> new IOException("Testspielerkonto fehlt."));
    }

    /**
     * @param connection account bootstrap transaction
     * @throws SQLException if an existing account, authored edition or test marker would be overwritten
     */
    private static void verifyEmpty(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT 1 WHERE EXISTS (SELECT 1 FROM accounts.account)
                         OR EXISTS (SELECT 1 FROM game_world.hero)
                         OR EXISTS (SELECT 1 FROM game_world.world_content_edition)
                     """)) {
            if (rows.next() || TestStore.marked(connection)) throw new SQLException("Testbestand ist nicht leer.", "JA035");
        }
    }
}
