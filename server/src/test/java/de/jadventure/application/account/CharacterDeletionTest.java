package de.jadventure.application.account;

import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.Store;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.exploration.Exploration;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise character deletion using the real account register and an uncertain store reply.
 *
 * <p>Confirm that the original deletion retires owned snapshots and can be recovered without resurrecting stale copies.
 * The fixture injects uncertainty where the durable commit has to be read back.</p>
 */
class CharacterDeletionTest {
    /** Synthetic credentials for isolated fictional accounts. */
    private static final String PASSWORD = "Fixture-delete-P255";
    /** Actual JSON store in an empty temporary directory. */
    @TempDir
    Path directory;

    /**
     * Prove before/after failure, ownership, restart, exact idempotence and stale standalone suppression.
     * @throws IOException if a test snapshot cannot be created or reopened
     */
    @Test
    @Tag("JADV-246")
    @Tag("JADV-246/A")
    void removesOwnedStateAndNeverResurrectsStaleSnapshots() throws IOException {
        var store = new FaultStore(new JsonAttributeStore(directory));
        var persistence = new Persistence(store);
        var accounts = new LocalAccounts(store, persistence);
        accounts.open(() -> PASSWORD);
        accounts.register("owner", accounts.preparePassword(PASSWORD));
        accounts.register("stranger", accounts.preparePassword(PASSWORD));
        UUID owner = accounts.authenticate(accounts.verify("owner", PASSWORD)).id();
        UUID stranger = accounts.authenticate(accounts.verify("stranger", PASSWORD)).id();
        var hero = accounts.create(owner, "Robin", "human", "default");
        var other = accounts.create(owner, "Mira", "orc", "default");
        String key = "hero-" + hero.id();
        String retained = "hero-" + other.id();
        var area = new AreaId("zone:fundwiese");
        var piece = new ItemPiece(new ItemTemplate("test-memento", "Test memento", ItemTemplate.Kind.SHIELD, ""));
        var player = new Player(key, new Inventory(List.of(piece)));
        player.recordLocation(new PlayerLocation(area, new Cell(1, 2)));
        persistence.save(player);
        persistence.save(new Player(retained, new Inventory(List.of())));
        persistence.save(new Wallet(key, 17));
        persistence.save(new Wallet(retained, 9));
        var memory = new Exploration("player:" + key, area, Map.of(42, (int) '.'));
        var otherMemory = new Exploration("player:" + retained, area, Map.of(42, (int) '.'));
        persistence.save(memory);
        persistence.save(otherMemory);
        store.save("ignore/" + key, new AttributeMap(Map.of("names", List.of("mira"))));
        store.save("travel/" + key, new AttributeMap(Map.of("fixture", "arrival")));
        store.save("market/square", new AttributeMap(Map.of("fixture", "foreign market evidence")));
        UUID order = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> accounts.delete(stranger, hero.id(), order));

        store.failure = Failure.BEFORE;
        assertThrows(IOException.class, () -> accounts.delete(owner, hero.id(), order));
        assertEquals(hero, accounts.hero(owner, hero.id()));
        assertFalse(accounts.deleted(owner, hero.id(), order));
        assertEquals(player.location(), ((Player) persistence.load("player/" + key)).location());

        Path stalePlayerFile = directory.resolve("player~" + key + ".json");
        byte[] stalePlayer = Files.readAllBytes(stalePlayerFile);
        store.failure = Failure.AFTER;
        accounts.delete(owner, hero.id(), order);
        assertEquals(List.of(other), accounts.heroes(owner));
        assertTrue(accounts.deleted(owner, hero.id(), order));
        assertThrows(IllegalArgumentException.class, () -> accounts.deleted(stranger, hero.id(), order));
        assertThrows(IllegalArgumentException.class, () -> accounts.deleted(owner, other.id(), order));
        Files.write(stalePlayerFile, stalePlayer);
        assertThrows(IOException.class, () -> persistence.save(player));

        var reopenedStore = new JsonAttributeStore(directory);
        var reopened = new LocalAccounts(reopenedStore, new Persistence(reopenedStore));
        reopened.open(() -> { throw new IOException("A successful deletion must keep the original register"); });
        assertEquals(List.of(other), reopened.heroes(owner));
        for (String id : List.of("player/" + key, "wallet/" + key, "travel/" + key, "ignore/" + key,
                "quest-book/" + key, "craft/" + key, memory.id())) {
            assertThrows(NoSuchFileException.class, () -> reopenedStore.load(id));
        }
        assertEquals(Set.of(otherMemory.id()), reopenedStore.savedAddresses("exploration"));
        assertEquals("foreign market evidence", reopenedStore.load("market/square").require("fixture", String.class));
        var replacement = reopened.create(owner, "ROBIN", "human", "default");
        assertFalse(hero.id().equals(replacement.id()));
        reopened.delete(owner, hero.id(), order);
        assertEquals(replacement, reopened.hero(owner, replacement.id()));
    }

    /** Orders the synthetic failure around the real store publication. */
    private enum Failure {
        /** Fail before the commit starts. */
        BEFORE,
        /** Commit and lose the acknowledgement. */
        AFTER
    }

    /** IO test seam through the standard application store interface. */
    private static final class FaultStore implements Store {
        /** Real committed store implementation. */
        private final JsonAttributeStore store;
        /** Optional one-shot fault for the next deletion batch. */
        private Failure failure;

        /** @param store real local store */
        private FaultStore(JsonAttributeStore store) {
            this.store = store;
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            store.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            return store.load(id);
        }

        /** {@inheritDoc} */
        @Override
        public Set<String> savedAddresses(String type) throws IOException {
            return store.savedAddresses(type);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(Map<String, AttributeMap> snapshots, Set<String> retired) throws IOException {
            Failure mode = failure;
            failure = null;
            if (mode == Failure.BEFORE) {
                throw new IOException("Before publication");
            }
            store.saveAll(snapshots, retired);
            if (mode == Failure.AFTER) {
                throw new IOException("Lost publication acknowledgement");
            }
        }
    }
}
