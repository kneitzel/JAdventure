package org.jadv.server;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.Game;

/** Edition publication and instance binding inside caller-owned transactions. */
final class CatalogStore {
    /** Reject unknown enum names, enum ordinals and ambiguous object keys. */
    private static final ObjectMapper JSON = Game.JSON.copy()
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    /** Schema shared by both database profiles. */
    static final List<String> SCHEMA = List.of(
            "CREATE TABLE IF NOT EXISTS game_world.catalog (edition BIGINT PRIMARY KEY, content TEXT NOT NULL)",
            """
            CREATE TABLE IF NOT EXISTS game_world.property_definition (
              edition BIGINT REFERENCES game_world.catalog(edition), key_id VARCHAR(160) NOT NULL,
              content TEXT NOT NULL, PRIMARY KEY(edition,key_id))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.catalog_head (
              id INTEGER PRIMARY KEY CHECK(id=1), edition BIGINT NOT NULL REFERENCES game_world.catalog(edition))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.binding (
              id UUID PRIMARY KEY, edition BIGINT NOT NULL REFERENCES game_world.catalog(edition),
              template VARCHAR(160) NOT NULL, patch TEXT NOT NULL, revision BIGINT NOT NULL)
            """);

    /** No state outside the transaction. */
    private CatalogStore() {}

    /** @param connection startup transaction
     * @throws SQLException on incomplete or invalid data */
    static void initialize(Connection connection) throws SQLException {
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT edition FROM game_world.catalog_head")) {
            if (rows.next()) {
                load(connection, rows.getLong(1));
                return;
            }
        }
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT edition FROM game_world.catalog")) {
            if (rows.next()) throw new SQLException("Fehlende Freigabe", "JA003");
        }
        insert(connection, 1, Catalog.seed());
        try (var sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO game_world.catalog_head VALUES(1,1)");
        }
    }

    /** Publish missing builtin item names without changing previously issued definitions.
     * @param connection startup transaction
     * @param items exact builtin type keys introduced by this release
     * @throws SQLException on conflicting type names or publication failure
     */
    static void includeDefaults(Connection connection, Set<String> items) throws SQLException {
        long version = current(connection);
        var existing = load(connection, version);
        var content = existing.content;
        var templates = new HashMap<>(content.templates());
        var defaults = Catalog.seed().content.templates();
        for (String id : items) {
            var previous = templates.putIfAbsent(id, defaults.get(id));
            if (previous != null && previous.kind() != Catalog.Kind.ITEM) throw new SQLException("Vorlagenkonflikt", "JA005");
        }
        if (templates.size() != content.templates().size()) {
            publish(connection, version, new Catalog(new Catalog.Content(content.groups(), content.packs(), templates),
                    existing.properties));
        }
    }

    /** @param value validated record
     * @return stored JSON
     * @throws SQLException on invalid input */
    static String encode(Object value) throws SQLException {
        try {
            return JSON.writeValueAsString(value);
        } catch (IOException failure) {
            throw new SQLException("Katalogdaten", "JA003", failure);
        }
    }

    /** @param <T> storage shape
     * @param json persisted data
     * @param type expected class
     * @return decoded value
     * @throws SQLException on corruption */
    static <T> T decode(String json, Class<T> type) throws SQLException {
        try {
            T value = JSON.readValue(json, type);
            if (value == null) throw new SQLException("Leerer Wert", "JA003");
            return value;
        } catch (IOException failure) {
            throw new SQLException("Katalogdaten", "JA003", failure);
        }
    }

    /** @param connection transaction
     * @param edition immutable key
     * @param catalog validated release
     * @throws SQLException on conflict */
    private static void insert(Connection connection, long edition, Catalog catalog) throws SQLException {
        try (var sql = connection.prepareStatement("INSERT INTO game_world.catalog VALUES(?,?)")) {
            sql.setLong(1, edition);
            sql.setString(2, encode(catalog.content));
            sql.executeUpdate();
        }
        try (var sql = connection.prepareStatement("INSERT INTO game_world.property_definition VALUES(?,?,?)")) {
            for (var entry : catalog.properties.entrySet()) {
                sql.setLong(1, edition);
                sql.setString(2, entry.getKey());
                sql.setString(3, encode(entry.getValue()));
                sql.addBatch();
            }
            sql.executeBatch();
        }
    }

    /** @param connection transaction
     * @return current catalog number
     * @throws SQLException on missing activation */
    static long current(Connection connection) throws SQLException {
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT edition FROM game_world.catalog_head WHERE id=1")) {
            if (!rows.next()) throw new SQLException("Keine Freigabe", "JA003");
            return rows.getLong(1);
        }
    }

    /** @param connection transaction
     * @param expected base edition
     * @param next validated release
     * @return published edition
     * @throws SQLException on stale or incompatible input */
    static long publish(Connection connection, long expected, Catalog next) throws SQLException {
        try (var sql=connection.createStatement();
             var rows=sql.executeQuery("SELECT edition FROM game_world.catalog_head WHERE id=1 FOR UPDATE")) {
            if (!rows.next() || rows.getLong(1)!=expected) throw new SQLException("Veraltete Freigabe","JA004");
        }
        var old = load(connection, expected);
        for (var entry : old.properties.entrySet()) {
            var replacement = next.properties.get(entry.getKey());
            if (replacement == null || replacement.fallback().type() != entry.getValue().fallback().type())
                throw new SQLException("Migration erforderlich", "JA003");
        }
        for (var entry : old.content.templates().entrySet()) {
            var replacement = next.content.templates().get(entry.getKey());
            if (replacement == null || replacement.kind() != entry.getValue().kind())
                throw new SQLException("Vorlage fehlt", "JA003");
        }
        long edition = Math.incrementExact(expected);
        insert(connection, edition, next);
        try (var sql = connection.prepareStatement(
                "UPDATE game_world.catalog_head SET edition=? WHERE id=1 AND edition=?")) {
            sql.setLong(1, edition);
            sql.setLong(2, expected);
            if (sql.executeUpdate() != 1) throw new SQLException("Veraltete Freigabe", "JA004");
        }
        return edition;
    }

    /** @param connection transaction
     * @param edition bound edition
     * @return fully resolved snapshot
     * @throws SQLException on invalid data */
    static Catalog load(Connection connection, long edition) throws SQLException {
        var properties = new HashMap<String,Catalog.Property>();
        try (var sql = connection.prepareStatement(
                "SELECT key_id,content FROM game_world.property_definition WHERE edition=?")) {
            sql.setLong(1, edition);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) properties.put(rows.getString(1), decode(rows.getString(2), Catalog.Property.class));
            }
        }
        try (var sql = connection.prepareStatement("SELECT content FROM game_world.catalog WHERE edition=?")) {
            sql.setLong(1, edition);
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) throw new SQLException("Unbekannte Version", "JA003");
                return new Catalog(decode(rows.getString(1), Catalog.Content.class), properties);
            }
        } catch (IllegalArgumentException failure) {
            throw new SQLException("Katalogdaten", "JA003", failure);
        }
    }

    /** Persisted reference with sparse overrides.
     * @param edition immutable release
     * @param template local template key
     * @param patch individual changes
     * @param revision optimistic write guard */
    record Binding(long edition, String template, Catalog.Patch patch, long revision) {}

    /** @param connection transaction
     * @param id instance key
     * @param template current definition
     * @throws SQLException on collision or missing definition */
    static void bind(Connection connection, UUID id, String template) throws SQLException {
        long edition = current(connection);
        load(connection, edition).verify(template, Catalog.Patch.EMPTY);
        try (var sql = connection.prepareStatement("INSERT INTO game_world.binding VALUES(?,?,?,?,0)")) {
            sql.setObject(1, id);
            sql.setLong(2, edition);
            sql.setString(3, template);
            sql.setString(4, encode(Catalog.Patch.EMPTY));
            sql.executeUpdate();
        }
    }

    /** @param connection transaction
     * @param id instance key
     * @return checked binding
     * @throws SQLException on missing or broken reference */
    static Binding binding(Connection connection, UUID id) throws SQLException {
        try (var sql = connection.prepareStatement(
                "SELECT edition,template,patch,revision FROM game_world.binding WHERE id=?")) {
            sql.setObject(1, id);
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) throw new SQLException("Unbekanntes Exemplar", "JA003");
                var result = new Binding(rows.getLong(1), rows.getString(2),
                        decode(rows.getString(3), Catalog.Patch.class), rows.getLong(4));
                load(connection, result.edition).verify(result.template, result.patch);
                return result;
            }
        }
    }

    /** @param connection transaction
     * @param id instance
     * @param revision expected state
     * @param writer trusted authority
     * @param key property
     * @param value new value or null for reset
     * @param disable explicitly suppress
     * @throws IllegalArgumentException on a forbidden override, including an individualised lot
     * @throws SQLException on concurrent change or a failed read */
    static void change(Connection connection, UUID id, long revision, Catalog.Writer writer, String key,
                       Catalog.Value value, boolean disable) throws SQLException {
        long version=ItemActions.lockLedger(connection);
        var old = binding(connection, id);
        var catalog = load(connection, old.edition);
        var patch = catalog.change(old.template, old.patch, writer, key, value, disable);
        catalog.verify(old.template, patch);
        if (!patch.equals(Catalog.Patch.EMPTY)) {
            try (var lot=connection.prepareStatement("SELECT id FROM game_world.item_lot WHERE id=?")) {
                lot.setObject(1,id);
                try (var rows=lot.executeQuery()) {
                    if (rows.next()) throw new IllegalArgumentException("Individualisierter Stapel");
                }
            }
        }
        try (var sql = connection.prepareStatement(
                "UPDATE game_world.binding SET patch=?,revision=revision+1 WHERE id=? AND revision=?")) {
            sql.setString(1, encode(patch));
            sql.setObject(2, id);
            sql.setLong(3, revision);
            if (revision != old.revision || sql.executeUpdate() != 1) throw new SQLException("Veraltet", "JA004");
        }
        StockVersions.binding(connection,id,version);
    }
}
