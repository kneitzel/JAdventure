package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise managed IDs against the same snapshot store used by the server.
 *
 * <p>Check that parallel lookups share an initial load, then unload via either lookup address and re-resolve through an
 * existing ID. An old canonical ID refuses a replacement object found under its former source.</p>
 */
class ObjectManagementTest {
    /** Isolated directory for stored objects. */
    @TempDir
    Path directory;

    /**
     * Resolve independent IDs concurrently with one read after lazy construction.
     * @throws Exception if a snapshot or concurrent call fails
     */
    @Test
    @Tag("JADV-212")
    void sharesOneLazyLoadAcrossConcurrentIds() throws Exception {
        var store = new CountingStore(directory);
        var persistence = new Persistence(store);
        persistence.save(player("Pangadil"));
        var management = new ObjectManagement(persistence);
        var first = management.id("player:pangadil", Player.class);
        var second = management.id("player/pangadil", Player.class);

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertTrue(first.reference().isEmpty());
        assertTrue(second.reference().isEmpty());
        assertEquals(0, store.reads.get());

        var start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return first.get();
            });
            var two = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return second.get();
            });
            assertSame(one.get(5, TimeUnit.SECONDS), two.get(5, TimeUnit.SECONDS));
        }
        assertSame(first.reference().orElseThrow(), second.reference().orElseThrow());
        assertEquals(1, store.reads.get());
    }

    /**
     * Share a handle under both addresses, clear it on unload and reload from the original snapshot.
     * @throws IOException if a snapshot operation fails
     */
    @Test
    @Tag("JADV-212")
    void clearsAllAliasesAndReloadsThroughExistingIds() throws IOException {
        var store = new CountingStore(directory);
        store.save("player/previous", player("Pangadil").attributes());
        var management = new ObjectManagement(new Persistence(store));
        var alias = management.id("player:previous", Player.class);
        var canonical = management.id("player:pangadil", Player.class);
        Id<Player> resolved = management.load("player:previous", Player.class);

        assertEquals("player:pangadil", resolved.id());
        Player original = resolved.get();
        assertSame(original, alias.get());
        assertSame(original, canonical.get());
        var oldReference = resolved.reference().orElseThrow();
        assertSame(oldReference, alias.reference().orElseThrow());
        assertSame(oldReference, canonical.reference().orElseThrow());
        assertEquals(1, store.reads.get());

        management.unload("player:previous");

        assertTrue(oldReference.reference().isEmpty());
        assertFalse(Files.exists(directory.resolve("player~pangadil.json")));
        assertThrows(IOException.class, () -> management.load("player:pangadil", Player.class));
        assertEquals(2, store.reads.get());

        Player reloaded = canonical.get();
        assertNotSame(original, reloaded);
        assertEquals(original.attributes(), reloaded.attributes());
        assertSame(reloaded, alias.get());
        assertSame(reloaded, resolved.get());
        assertEquals(4, store.reads.get());

        management.unload("player:pangadil");
        assertTrue(alias.reference().orElseThrow().reference().isEmpty());
        assertNotSame(reloaded, alias.get());

        management.unload("player:pangadil");
        store.save("player/pangadil", original.attributes());
        Files.delete(directory.resolve("player~previous.json"));
        assertEquals(original.attributes(), resolved.get().attributes());
    }

    /**
     * Preserve the identity of a resolved ID if its original snapshot address is reused.
     * @throws IOException if a snapshot operation fails
     */
    @Test
    @Tag("JADV-212")
    void rejectsASourceThatNowRepresentsADifferentObject() throws IOException {
        var store = new JsonAttributeStore(directory);
        store.save("player/previous", player("Pangadil").attributes());
        var management = new ObjectManagement(new Persistence(store));
        Id<Player> original = management.load("player:previous", Player.class);
        management.unload(original.id());
        store.save("player/previous", player("Mira").attributes());

        assertThrows(IOException.class, original::get);
        assertEquals("player:mira", management.load("player:previous", Player.class).id());
        assertThrows(IOException.class, original::get);

        store.save("player/pangadil", player("Pangadil").attributes());
        Id<Player> direct = management.load("player:pangadil", Player.class);
        management.unload(direct.id());
        store.save("player/pangadil", player("Mira").attributes());

        assertThrows(IOException.class, direct::get);
        assertEquals("player:mira", management.load("player:pangadil", Player.class).id());
    }

    /**
     * Retry an absent or incompatible snapshot without keeping a failed resolution.
     * @throws IOException if a snapshot operation fails
     */
    @Test
    @Tag("JADV-212")
    void retriesFailuresAndKeepsTheLookupAddressWithoutAnIdRule() throws IOException {
        var store = new JsonAttributeStore(directory);
        var management = new ObjectManagement(new Persistence(store));
        var link = management.id("item:schwert", GameObject.class);
        assertThrows(IOException.class, link::get);
        assertTrue(link.reference().isEmpty());

        store.save("item/schwert", new GameObject("Schwert").attributes());
        assertThrows(ClassCastException.class, () -> management.load("item:schwert", Player.class));
        Id<GameObject> sword = management.load("item:schwert", GameObject.class);
        assertEquals("item:schwert", sword.id());
        assertSame(sword.get(), link.get());
        assertEquals("Schwert", sword.get().name());
    }

    /**
     * Create a player fixture with an empty inventory.
     * @param name displayed name and basis for the saved ID
     * @return player fixture
     */
    private static Player player(String name) {
        return new Player(name, new Inventory(List.of()));
    }

    /** File store wrapper exposing the number of attempted reads. */
    private static final class CountingStore implements Store {
        /** Delegate to the ordinary JSON adapter. */
        private final JsonAttributeStore files;
        /** Number of load requests forwarded to the adapter. */
        private final AtomicInteger reads = new AtomicInteger();

        /**
         * Select an isolated store directory.
         * @param directory snapshot directory
         */
        private CountingStore(Path directory) {
            files = new JsonAttributeStore(directory);
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            files.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            reads.incrementAndGet();
            return files.load(id);
        }
    }
}
