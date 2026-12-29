package org.jadv.server.adapter.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import org.jadv.server.config.ServerSettings;

/** Verify the durable marker before granting access to a disposable database. */
public final class TestStore {
    /** Static operations only. */
    private TestStore() {}

    /**
     * Verifies that ordinary and test service modes cannot open each other's database.
     * @param database configured service store
     * @throws IllegalStateException if its persisted preparation differs from launch settings
     */
    public static void verifyMode(Database database) {
        if (!database.configured()) return;
        try {
            boolean marked = database.transaction(TestStore::marked);
            if (marked != enabled(database)) {
                throw new IllegalStateException("Gewöhnliche und vorbereitete Testbestände getrennt starten.");
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Testkennzeichen der Datenbank konnte nicht geprüft werden.", failure);
        }
    }

    /**
     * @param database selected deployment
     * @return whether this standalone launch explicitly selects an isolated test store
     */
    public static boolean enabled(Database database) {
        return "1".equals(database.getSettings().getValues().get(ServerSettings.TEST_MODE))
                && database.getSettings().getMode()==ServerSettings.Mode.STANDALONE;
    }

    /**
     * @param connection current transaction
     * @return whether test accounts were committed together with the marker
     * @throws SQLException if the marker cannot be read
     */
    public static boolean marked(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT id FROM game_world.local_test WHERE id=1")) {
            return rows.next();
        }
    }
}
