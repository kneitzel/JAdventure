package org.jadv.server.content.release;

import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Durable first publication of an immutable world package in the caller's transaction. */
public final class WorldContentStore {
    /** The store is migrated but has no active world package. */
    static final String MISSING = "JA032";
    /** Supplied or persisted package data is invalid. */
    public static final String INVALID = "JA033";
    /** The first import cannot replace the established world or revision. */
    public static final String CONFLICT = "JA034";

    /** All state resides in the account database. */
    private WorldContentStore() {}

    /**
     * Establishes the first full edition. An identical retry checks the current package and returns its existing result.
     * @param connection caller-owned write transaction on the migrated store
     * @param snapshot checked full package and its exact original files
     * @return true for the first import or false when the same edition is already active
     * @throws SQLException on invalid contents, a competing edition, or storage failure
     */
    public static boolean initialize(Connection connection, ContentPackage.Snapshot snapshot) throws SQLException {
        if (connection.getAutoCommit()) throw new SQLException("Der Weltimport benötigt eine Transaktion.", INVALID);
        var proposed = Identity.of(snapshot.edition());
        var files = snapshot.files();
        if (!proposed.equals(Identity.of(restore(files).edition()))) {
            throw new SQLException("Fassung und Inhalt des Weltpakets stimmen nicht überein.", INVALID);
        }

        // The migrated realm exists before the first publication and can already fence a competing writer.
        try (var lock = connection.prepareStatement("SELECT id FROM game_world.realm WHERE id = 1 FOR UPDATE");
             var row = lock.executeQuery()) {
            if (!row.next()) throw new SQLException("Die Datenbankmigration für die Welt fehlt.", INVALID);
        }
        var existing = active(connection);
        if (existing != null) {
            if (!existing.equals(proposed)) {
                String message = existing.world.equals(proposed.world) && existing.revision == proposed.revision
                        ? "Dieselbe Weltrevision ist bereits mit anderem Inhalt eingerichtet."
                        : "Die aktive Weltfassung kann beim Erstimport nicht ersetzt werden.";
                throw new SQLException(message, CONFLICT);
            }
            load(connection, existing);
            return false;
        }
        try (var check = connection.prepareStatement("SELECT 1 FROM game_world.world_content_edition FETCH FIRST ROW ONLY");
             var row = check.executeQuery()) {
            if (row.next()) throw new SQLException("Gespeicherte Weltfassung ohne aktive Zuordnung.", INVALID);
        }

        archive(connection, proposed, files);
        try (var publish = connection.prepareStatement("""
                INSERT INTO game_world.world_content_head (id, world_id, revision) VALUES (1, ?, ?)
                """)) {
            proposed.bind(publish);
            publish.executeUpdate();
        }
        return true;
    }

    /**
     * Archives a verified edition without advancing the head.
     * @param connection write transaction with the realm lock held
     * @param snapshot checked package
     * @throws SQLException if the archive write fails
     */
    public static void archive(Connection connection, ContentPackage.Snapshot snapshot) throws SQLException {
        archive(connection, Identity.of(snapshot.edition()), snapshot.files());
    }

    /**
     * Writes immutable metadata and package files.
     * @param connection caller transaction
     * @param proposed edition identity
     * @param files exact validated files
     * @throws SQLException if the archive write fails
     */
    private static void archive(Connection connection, Identity proposed, Map<String,byte[]> files) throws SQLException {
        try (var insert = connection.prepareStatement("""
                INSERT INTO game_world.world_content_edition (world_id, revision, fingerprint) VALUES (?, ?, ?)
                """)) {
            proposed.bind(insert);
            insert.setString(3, proposed.fingerprint);
            insert.executeUpdate();
        }
        try (var reference = connection.prepareStatement("""
                INSERT INTO game_world.world_content_file_ref (world_id,revision,path,fingerprint) VALUES (?,?,?,?)
                """);
             var existing = connection.prepareStatement("""
                SELECT payload FROM game_world.world_content_blob WHERE fingerprint=?
                """);
             var insert = connection.prepareStatement("""
                INSERT INTO game_world.world_content_blob (fingerprint,payload) VALUES (?,?)
                """)) {
            proposed.bind(reference);
            for (var entry : files.entrySet()) {
                var bytes=entry.getValue();
                String digest=ContentPackage.checksum(bytes);
                existing.setString(1,digest);
                boolean known;
                try (var row=existing.executeQuery()) {
                    known=row.next();
                    if (known && !Arrays.equals(row.getBytes(1),bytes)) {
                        throw new SQLException(entry.getKey()+": gespeicherte Paketdaten stimmen nicht überein.",INVALID);
                    }
                }
                if (!known) {
                    insert.setString(1,digest);
                    insert.setBytes(2,bytes);
                    insert.executeUpdate();
                }
                reference.setString(3,entry.getKey());
                reference.setString(4,digest);
                reference.addBatch();
            }
            reference.executeBatch();
        }
    }

    /**
     * Reads one retained edition of the active world.
     * @param connection transaction
     * @param revision archived revision
     * @return verified contents
     * @throws SQLException if the edition is unknown or cannot be read
     */
    static ContentPackage.Snapshot historical(Connection connection, long revision) throws SQLException {
        try (var sql = connection.prepareStatement("""
                SELECT e.world_id, e.fingerprint FROM game_world.world_content_edition e
                JOIN game_world.world_content_head h ON h.world_id=e.world_id
                WHERE h.id=1 AND e.revision=?
                """)) {
            sql.setLong(1, revision);
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) throw new SQLException("Unbekannte Weltrevision.", MISSING);
                return load(connection, new Identity(rows.getObject(1, UUID.class), revision, rows.getString(2)));
            }
        }
    }

    /** @param connection current transaction @param fingerprint exact previously exported edition
     * @return an edition that actually occupied this world's active pointer
     * @throws SQLException if unknown, merely proposed, or no longer readable */
    public static ContentPackage.Snapshot activeHistory(Connection connection,String fingerprint) throws SQLException {
        try (var sql=connection.prepareStatement("""
                SELECT e.world_id,e.revision FROM game_world.world_content_edition e
                JOIN game_world.world_content_head h ON h.world_id=e.world_id
                WHERE h.id=1 AND e.fingerprint=? AND NOT EXISTS (
                  SELECT 1 FROM game_world.world_release r WHERE r.world_id=e.world_id AND r.revision=e.revision)
                """)) {
            sql.setString(1,fingerprint);
            try (var rows=sql.executeQuery()) {
                if (!rows.next()) throw new SQLException("Die Ausgangsfassung war in dieser Welt nicht wirksam.",MISSING);
                return load(connection,new Identity(rows.getObject(1,UUID.class),rows.getLong(2),fingerprint));
            }
        }
    }

    /**
     * Sets the active edition after its payload was checked and archived.
     * @param connection transaction with the realm lock held
     * @param snapshot edition to select
     * @throws SQLException if the active pointer cannot advance
     */
    public static void select(Connection connection, ContentPackage.Snapshot snapshot) throws SQLException {
        var identity = Identity.of(snapshot.edition());
        try (var sql = connection.prepareStatement("""
                UPDATE game_world.world_content_head SET revision=? WHERE id=1 AND world_id=? AND revision<?
                """)) {
            sql.setLong(1, identity.revision);
            sql.setObject(2, identity.world);
            sql.setLong(3, identity.revision);
            if (sql.executeUpdate()!=1) throw new SQLException("Aktive Weltrevision kann nicht vorgerückt werden.", CONFLICT);
        }
    }

    /**
     * Reconstructs and verifies the active edition independently of the original directory.
     * @param connection caller-owned read or write transaction
     * @return active package with exact bytes for export
     * @throws SQLException if the store lacks an active edition or its package or identity is invalid
     */
    public static ContentPackage.Snapshot load(Connection connection) throws SQLException {
        var identity = active(connection);
        if (identity == null) throw new SQLException("Keine freigegebene Weltfassung eingerichtet.", MISSING);
        return load(connection, identity);
    }

    /** @param connection current transaction @return the active edition fingerprint without reading its files
     * @throws SQLException if there is no active edition or the head is unavailable */
    public static String activeFingerprint(Connection connection) throws SQLException {
        var identity=active(connection);
        if (identity==null) throw new SQLException("Keine freigegebene Weltfassung eingerichtet.",MISSING);
        return identity.fingerprint();
    }

    /**
     * @param connection caller-owned transaction
     * @return immutable identity selected by the head, or null before first publication
     * @throws SQLException on unreadable storage
     */
    private static Identity active(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT edition.world_id, edition.revision, edition.fingerprint
                FROM game_world.world_content_head AS head
                JOIN game_world.world_content_edition AS edition
                    ON edition.world_id = head.world_id AND edition.revision = head.revision
                WHERE head.id = 1
                """); var row = statement.executeQuery()) {
            return row.next() ? new Identity(row.getObject(1, UUID.class), row.getLong(2), row.getString(3)) : null;
        }
    }

    /**
     * @param connection transaction that read the edition identity
     * @param identity exact immutable edition to read
     * @return package whose content matches its recorded identity
     * @throws SQLException on storage failure, a corrupt package or an identity mismatch
     */
    private static ContentPackage.Snapshot load(Connection connection, Identity identity) throws SQLException {
        var files = new LinkedHashMap<String, byte[]>();
        readFiles(connection,identity,files,"""
                SELECT path,payload FROM game_world.world_content_file WHERE world_id=? AND revision=?
                """);
        readFiles(connection,identity,files,"""
                SELECT f.path,b.payload FROM game_world.world_content_file_ref f
                JOIN game_world.world_content_blob b ON b.fingerprint=f.fingerprint
                WHERE f.world_id=? AND f.revision=?
                """);
        var restored = restore(files);
        if (!identity.equals(Identity.of(restored.edition()))) {
            throw new SQLException("Gespeicherte Weltfassung und Paketinhalt stimmen nicht überein.", INVALID);
        }
        return restored;
    }

    /**
     * @param connection edition transaction
     * @param identity exact historical edition
     * @param files output by relative project path
     * @param query fixed SQL for the inline or shared-file storage
     * @throws SQLException if an edition is incomplete or stores a path twice
     */
    private static void readFiles(Connection connection, Identity identity, Map<String,byte[]> files, String query)
            throws SQLException {
        try (var statement=connection.prepareStatement(query)) {
            identity.bind(statement);
            try (var rows=statement.executeQuery()) {
                while (rows.next()) {
                    String path=rows.getString(1);
                    if (files.putIfAbsent(path,rows.getBytes(2))!=null) {
                        throw new SQLException(path+": Datei in einer Weltfassung doppelt gespeichert.",INVALID);
                    }
                }
            }
        }
    }

    /**
     * @param files exact files from the original package or database
     * @return validated package reconstructed from these bytes
     * @throws SQLException if the inventory, file bytes or definition graph is invalid
     */
    private static ContentPackage.Snapshot restore(Map<String, byte[]> files) throws SQLException {
        try {
            return ContentPackage.restore(files);
        } catch (IOException failure) {
            throw new SQLException("Weltpaket unvollständig oder beschädigt.", INVALID, failure);
        }
    }

    /**
     * @param world stable world UUID
     * @param revision authored revision from World.json
     * @param fingerprint checksum identifying the exact package inventory
     */
    private record Identity(UUID world, long revision, String fingerprint) {
        /**
         * @param edition supplied or independently restored package edition
         * @return verified identity suitable for the first import
         * @throws SQLException if the edition is partial or lacks its world manifest
         */
        private static Identity of(ContentPackage.Edition edition) throws SQLException {
            if (edition.mode() != ContentPackage.Mode.FULL) {
                throw new SQLException("Für die Ersteinrichtung ist ein Vollpaket erforderlich.", INVALID);
            }
            var manifest = edition.definitions().stream()
                    .filter(definition -> definition.kind() == WorldProject.Kind.WORLD).findFirst();
            if (manifest.isEmpty() || !manifest.get().id().equals(edition.world())) {
                throw new SQLException("Weltkennung im Paket stimmt nicht überein.", INVALID);
            }
            return new Identity(edition.world(), manifest.get().revision(), edition.fingerprint());
        }

        /**
         * @param statement prepared statement with world ID and revision as the first two parameters
         * @throws SQLException on incompatible parameters or connection failure
         */
        private void bind(PreparedStatement statement) throws SQLException {
            statement.setObject(1, world);
            statement.setLong(2, revision);
        }
    }
}
