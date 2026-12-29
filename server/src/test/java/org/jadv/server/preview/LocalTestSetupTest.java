package org.jadv.server.preview;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.TestStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises preparation and mode isolation with disposable H2 databases. */
final class LocalTestSetupTest {
    /** Sandboxed account files for this case. */
    @TempDir Path temp;

    /** Created by JUnit. */
    LocalTestSetupTest() {}

    /**
     * Checks the exact account count, independent roles and absence of player characters.
     * @throws Exception if a temporary profile cannot be prepared or read
     */
    @Test @Tag("JADV-182")
    void preparesOnlyEightIsolatedAccounts() throws Exception {
        Path path = Files.createDirectory(temp.resolve("trial"));
        var test = new Database(settings(path, true));
        LocalTestSetup.prepare(test, path);
        LocalTestSetup.requirePrepared(test);

        var login = LocalTestSetup.player(test);
        var account = new Accounts(test).authenticate(login.name(), login.password());
        assertFalse(account.admin());
        assertFalse(account.wizard());
        test.transaction(connection -> {
            try (var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT login, admin, wizard FROM accounts.account ORDER BY login")) {
                int count = 0;
                while (rows.next()) {
                    String user = rows.getString(1);
                    assertEquals(user.equals("test-admin"), rows.getBoolean(2));
                    assertEquals(user.equals("test-editor"), rows.getBoolean(3));
                    count++;
                }
                assertEquals(8, count);
            }
            try (var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT COUNT(*) FROM game_world.hero")) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
            return null;
        });
        assertThrows(IllegalStateException.class, () -> TestStore.verifyMode(new Database(settings(path, false))));
        assertThrows(IllegalStateException.class, () -> LocalTestSetup.prepare(test, path));
    }

    /**
     * Ordinary worlds refuse test commands and retain their existing account state.
     * @throws Exception if the ordinary fixture cannot be prepared
     */
    @Test @Tag("JADV-203")
    void refusesOrdinaryOrNonemptyStores() throws Exception {
        Path path = Files.createDirectory(temp.resolve("normal"));
        var ordinary = new Database(settings(path, false));
        ordinary.migrate();
        TestStore.verifyMode(ordinary);
        assertThrows(IllegalStateException.class, () -> LocalTestSetup.requirePrepared(ordinary));
        assertThrows(IllegalStateException.class, () -> LocalTestSetup.prepare(ordinary, path));
        var mismatched = new Database(settings(path, true));
        assertThrows(IllegalStateException.class, () -> TestStore.verifyMode(mismatched));
        assertThrows(IllegalStateException.class, () -> LocalTestSetup.prepare(mismatched, path));
        assertFalse(Files.exists(path.resolve("access.json")));
    }

    /**
     * Builds settings for the same profile location with or without the explicit test flag.
     * @param path disposable directory
     * @param test true to opt into test commands
     * @return account server settings
     */
    private static Map<String, String> settings(Path path, boolean test) {
        var values = new java.util.HashMap<>(Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", path.resolve("world").toString()));
        if (test) values.put("JADV_LOCAL_TEST", "1");
        return values;
    }
}
