package de.jadventure.data.world;

import de.jadventure.application.world.authoring.WorldInstallation;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify real database rollback, backup and restoration for attributes and retired addresses.
 *
 * <p>Exercise the storage state before and after a failed batch, then prove that restoration preserves both committed
 * documents and the absence of retired entries.</p>
 */
class JdbcAttributeStoreTest {
    /** Temporary directory unique to the test process. */
    @TempDir
    Path directory;

    /**
     * Prove rollback, committed restart and safe target restoration using the selected engine.
     * @throws IOException if a test credential, database or world fixture cannot be prepared
     */
    @Test
    @Tag("JADV-242")
    @Tag("JADV-242/A")
    @Tag("JADV-242/B")
    void rollbackAndRestorePreserveCommittedAttributesAndRetirement() throws IOException {
        var source = profile("source");
        var destination = profile("destination");
        JdbcAttributeStore.migrate(source);
        JdbcAttributeStore.migrate(source);
        JdbcAttributeStore.migrate(destination);
        var world = WorldInstallation.read(Path.of("src/test/resources/world-folder"));
        var basis = new AttributeMap(Map.of("label", "confirmed", "nested", new AttributeMap(Map.of("n", 42))));
        var updated = new AttributeMap(Map.of("label", "updated", "snapshotVersion", 1));
        AttributeMap backup;
        try (var store = JdbcAttributeStore.open(source)) {
            assertTrue(store.installedWorld().isEmpty());
            store.importWorld(world.fingerprint(), world.definitions());
            store.importWorld(WorldInstallation.read(Path.of("src/test/resources/world-folder")).fingerprint(), world.definitions());
            assertThrows(IOException.class, () -> store.importWorld("a".repeat(64), world.definitions()));
            store.saveAll(Map.of("test/one", basis, "test/two", basis));
            var batch = new LinkedHashMap<String, AttributeMap>();
            batch.put("test/one", updated);
            batch.put("test/two", basis);
            assertThrows(IOException.class, () -> store.saveAll(batch));
            assertEquals(basis, store.load("test/one"));
            assertEquals(basis, store.load("test/two"));
            store.saveAll(Map.of("test/one", updated), Set.of("test/two"));
            backup = store.backup();
        }
        try (var store = JdbcAttributeStore.open(source); var restored = JdbcAttributeStore.open(destination)) {
            assertEquals(updated, store.load("test/one"));
            assertEquals(world.fingerprint(), store.installedWorld().orElseThrow());
            restored.restore(backup);
            assertThrows(IOException.class, () -> restored.restore(backup));
            assertThrows(NoSuchFileException.class, () -> restored.load("test/two"));
            assertThrows(IOException.class, () -> restored.save("test/two", basis));
            assertEquals(Set.of("test/one"), restored.savedAddresses("test"));
            assertEquals(updated, restored.load("test/one"));
            assertEquals(backup, restored.backup());
        }
        var regular = new DatabaseProfile(source.engine(), source.location(), source.user(), source.passwordFile(), false);
        assertThrows(IOException.class, () -> JdbcAttributeStore.open(regular));
        assertFalse(world.definitions().isEmpty());
        if (source.engine() == DatabaseProfile.Engine.POSTGRESQL) {
            rejectsWritesFromTheRuntimeThatLostItsSession(source, basis);
        }
    }

    /**
     * Simulate losing the JDBC session while its process and pool are both still alive.
     * @param source isolated PostgreSQL test database
     * @param basis valid ordinary snapshot
     * @throws IOException if a test connection or write fails
     */
    private void rejectsWritesFromTheRuntimeThatLostItsSession(DatabaseProfile source, AttributeMap basis) throws IOException {
        try (var previous = JdbcAttributeStore.open(source); var successor = JdbcAttributeStore.open(source);
             var admin = source.open(false); var connection = admin.getConnection()) {
            previous.acquireSingleServer();
            assertThrows(IOException.class, successor::acquireSingleServer);
            try (var command = connection.createStatement(); var closed = command.executeQuery("""
                    SELECT pg_terminate_backend(pid, 5000) FROM pg_locks
                    WHERE locktype = 'advisory' AND classid = 1245791318 AND objid = 2 AND granted
                    """)) {
                assertTrue(closed.next() && closed.getBoolean(1));
            }
            successor.acquireSingleServer();
            assertThrows(IOException.class, () -> previous.save("test/stale", basis));
            assertThrows(IOException.class, () -> previous.saveAll(Map.of("test/stale", basis)));
            assertThrows(NoSuchFileException.class, () -> successor.load("test/stale"));
            successor.saveAll(Map.of("test/fresh", basis));
            assertEquals(basis, successor.load("test/fresh"));
        } catch (java.sql.SQLException failure) {
            throw new IOException("Could not terminate the exact test lock session", failure);
        }
    }

    /**
     * Use a disposable external PostgreSQL pair only when explicitly selected by the operator probe.
     * @param name exact test database in the pair
     * @return test profile distinct from ordinary operation
     * @throws IOException if the local H2 credential cannot be created
     */
    private DatabaseProfile profile(String name) throws IOException {
        String host = System.getProperty("jadventure.test.postgresql");
        if (host != null) {
            return new DatabaseProfile(DatabaseProfile.Engine.POSTGRESQL, host + "/" + name,
                    System.getProperty("jadventure.test.postgresql.user"),
                    Path.of(System.getProperty("jadventure.test.postgresql.password-file")), true);
        }
        Path password = Files.writeString(directory.resolve(name + "-password"), "testing-only");
        return new DatabaseProfile(DatabaseProfile.Engine.H2, directory.resolve(name).toString(), "testuser", password, true);
    }
}
