package org.jadv.server.recovery;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.cluster.Registry;

/** Offline copy of one approved physical store. Never issue DROP, clean or overwrite a target.
 * @param role canonical name within the set
 * @param database explicitly configured connection */
public record StoreCopy(String role,Database database) {
    /** Restrict H2 handling to a single closed MVStore file.
     * @return normalized database file or null for PostgreSQL */
    private Path embedded() {
        String name=database.getSettings().getValues().get("JADV_DB_PATH");
        return name==null?null:Path.of(name+".mv.db").toAbsolutePath().normalize();
    }

    /** Inspect all destinations before creating anything in any of them.
     * @throws SQLException on a nonempty PostgreSQL target
     * @throws IOException on an existing H2 file or unsupported path */
    public void requireEmpty() throws SQLException,IOException {
        var file=embedded();
        if (file!=null) {
            if (!Files.isDirectory(file.getParent()) || !Files.notExists(file,LinkOption.NOFOLLOW_LINKS))
                throw new IOException("H2-Ziel belegt.");
            return;
        }
        database.control(c->{
            try (var sql=c.createStatement();var row=sql.executeQuery("""
                    SELECT 1 FROM pg_namespace WHERE nspname NOT IN ('public','information_schema') AND LEFT(nspname,3)<>'pg_'
                    UNION ALL SELECT 1 FROM pg_largeobject_metadata
                    UNION ALL SELECT 1 FROM pg_event_trigger
                    UNION ALL SELECT 1 FROM pg_publication
                    UNION ALL SELECT 1 FROM pg_class WHERE relnamespace='public'::regnamespace
                    UNION ALL SELECT 1 FROM pg_depend WHERE refclassid='pg_namespace'::regclass
                        AND refobjid='public'::regnamespace
                    """)) {
                if (row.next()) throw Registry.stale();
            }
            return null;
        });
    }

    /** Require exclusive operator access to a dedicated store even on a standby-only deployment.
     * @throws SQLException if another session can still modify the source
     * @throws IOException on an unsafe file */
    public void idle() throws SQLException,IOException {
        var file=embedded();
        if (file!=null) {
            if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) throw new IOException("H2-Quelle prüfen.");
            return;
        }
        // Finished processes can still have a disappearing backend. Release the transaction between probes.
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while (!database.control(StoreCopy::alone)) {
            if (System.nanoTime()>=until) throw Registry.stale();
            try { Thread.sleep(100); }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw Registry.stale();
            }
        }
    }

    /** Check all database clients, including sessions whose details the role cannot inspect.
     * @param c dedicated probe connection
     * @return true only after the final session and prepared transaction have left
     * @throws SQLException on unavailable activity data */
    private static boolean alone(java.sql.Connection c) throws SQLException {
        try (var sql=c.createStatement();var row=sql.executeQuery("""
                SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid()
                    AND backend_type IS DISTINCT FROM 'autovacuum worker'
                UNION ALL SELECT 1 FROM pg_prepared_xacts WHERE database=current_database()
                """)) {
            return !row.next();
        }
    }

    /** Generate a fixed member name without relying on untrusted paths.
     * @param directory recovery set
     * @return immutable name for this member */
    Path member(Path directory) { return directory.resolve(role+(embedded()==null?".dump":".mv.db")); }

    /** Copy closed H2 data or use PostgreSQL custom format. Omit the original release row in both formats.
     * @param directory newly allocated directory
     * @throws SQLException when the embedded copy cannot be sealed
     * @throws IOException on a failed or incomplete copy */
    public void capture(Path directory) throws IOException,SQLException {
        var file=embedded();
        if (file==null) postgres(member(directory),false);
        else {
            // Like pg_dump below, never include the row authorizing the original to reopen.
            Files.copy(file,member(directory));
            var copy=new Database(java.util.Map.of("JADV_DB_PROFILE","h2",
                    "JADV_DB_PATH",directory.resolve(role).toString()),false);
            try {
                copy.control(c->{
                    try (var sql=c.createStatement()) {
                        if (sql.executeUpdate("DELETE FROM accounts.maintenance WHERE id=1")!=1) throw Registry.stale();
                    }
                    return null;
                });
            } finally { copy.release(); }
        }
    }

    /** Import into an empty, separately provisioned target.
     * @param directory verified set
     * @throws SQLException when a target is no longer empty
     * @throws IOException when the copy or server-side import fails */
    public void restore(Path directory) throws SQLException,IOException {
        requireEmpty();
        var file=embedded();
        if (file==null) postgres(member(directory),true);
        else Files.copy(member(directory),file);
    }

    /** Pass credentials through a fresh process environment. Never inherit implicit libpq endpoints.
     * @param file exact archive member
     * @param restore import instead of export
     * @throws IOException when the approved endpoint cannot be represented or the child fails */
    private void postgres(Path file,boolean restore) throws IOException {
        var values=database.getSettings().getValues();
        var endpoint=URI.create(values.get("JADV_DB_URL").substring(5));
        if (endpoint.getHost()==null || !endpoint.getRawPath().matches("/[A-Za-z0-9_][A-Za-z0-9_.-]*"))
            throw new IOException("Einzelne PostgreSQL-Adresse prüfen.");
        var builder=new ProcessBuilder(restore?List.of("pg_restore","--no-password","--no-owner","--no-privileges",
                "--exit-on-error","--single-transaction","--dbname",endpoint.getPath().substring(1),file.toString()):
                List.of("pg_dump","--no-password","--format=custom","--no-privileges",
                        "--exclude-table-data=accounts.maintenance","--file",file.toString()));
        var environment=builder.environment();
        environment.clear();
        environment.put("PATH",System.getenv("PATH"));
        environment.put("PGHOST",endpoint.getHost().replace("[","").replace("]",""));
        environment.put("PGPORT",Integer.toString(endpoint.getPort()==-1?5432:endpoint.getPort()));
        environment.put("PGDATABASE",endpoint.getPath().substring(1));
        environment.put("PGUSER",values.get("JADV_DB_USER"));
        environment.put("PGPASSWORD",values.get("JADV_DB_PASSWORD"));
        environment.put("PGCONNECT_TIMEOUT","5");
        environment.put("PGSSLMODE",endpoint.getQuery()==null?"prefer":endpoint.getQuery().substring(8));
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        var child=builder.start();
        try {
            child.getOutputStream().close();
            if (!child.waitFor(1,TimeUnit.HOURS) || child.exitValue()!=0) throw new IOException("PostgreSQL-Kopie fehlgeschlagen.");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("PostgreSQL-Kopie unterbrochen.");
        } finally {
            if (child.isAlive()) child.destroyForcibly().onExit().join();
        }
    }
}
