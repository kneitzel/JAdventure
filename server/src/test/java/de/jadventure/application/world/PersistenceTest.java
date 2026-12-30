package de.jadventure.application.world;

import com.fasterxml.jackson.databind.json.JsonMapper;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.Attributes;
import de.jadventure.model.world.AttributeRegistry;
import de.jadventure.model.world.GeneratedAttributeRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify named snapshot restoration and detached copies with real inventory data.
 *
 * <p>Cover inherited address rules, class-specific restoration and independent nested objects. The negative cases check
 * missing registrations, invalid attributes and incompatible embedded types.</p>
 */
class PersistenceTest {
    /** Explicitly registered external game objects used by the compatibility checks. */
    private static final AttributeRegistry TYPES = GeneratedAttributeRegistry.INSTANCE.with(
            new AttributeRegistry.Binding<>(InfusedPotion.class, InfusedPotion::new, Set.of("name", "stackSize", "effect"),
                    (potion, attributes) -> attributes.put("effect", potion.effect)),
            new AttributeRegistry.Binding<>(SuperPlayer.class, SuperPlayer::new, Set.of("name", "stackSize", "inventory")));

    /** Isolated directory for each round trip. */
    @TempDir
    Path directory;

    /**
     * Read valuation under a visit without acquiring the batch coordination monitor.
     * @throws Exception if a primary profile or its shared concurrent read cannot complete
     */
    @Test
    @Tag("JADV-237/H")
    void readsThePublishedEquipmentProfileWhileAnotherCallerOwnsTheBatchMonitor() throws Exception {
        var runtime = new Persistence(new JsonAttributeStore(directory));
        var published = runtime.equipmentProfile();
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            synchronized (runtime) {
                var read = workers.submit(runtime::equipmentProfile);
                assertEquals(published, read.get(2, java.util.concurrent.TimeUnit.SECONDS));
            }
        }
    }

    /**
     * Derive a player's address and restore the player and its embedded objects.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    void savesAndReloadsPlayerAndInventory() throws IOException {
        var player = new Player("Pangadil",
                new Inventory(List.of(new GameObject("Trank", "3/20"), new InfusedPotion("Heiltrank", "healing"))));
        var writer = persistence();
        writer.save(player);

        var json = JsonMapper.builder().build().readTree(directory.resolve("player~pangadil.json").toFile());
        assertEquals(Player.class.getName(), json.path("class").textValue());
        assertTrue(json.path("id").isMissingNode());
        assertEquals(Inventory.class.getName(), json.at("/inventory/class").textValue());
        assertTrue(json.path("stackSize").isMissingNode());
        assertEquals(GameObject.class.getName(), json.at("/inventory/elements/0/class").textValue());
        assertEquals("Trank", json.at("/inventory/elements/0/name").textValue());
        assertEquals("3/20", json.at("/inventory/elements/0/stackSize").textValue());
        assertEquals("healing", json.at("/inventory/elements/1/effect").textValue());

        var reader = persistence();
        GameObject pangadil = reader.load("player/pangadil");
        Player restored = assertInstanceOf(Player.class, pangadil);
        assertNotSame(player, restored);
        assertNotSame(player.inventory(), restored.inventory());
        assertEquals(TYPES.capture(player::attributes), TYPES.capture(restored::attributes));
        assertEquals("3/20", restored.inventory().elements().getFirst().stackSize());
        var potion = assertInstanceOf(InfusedPotion.class, restored.inventory().elements().get(1));
        assertEquals("healing", potion.effect);
        Player typed = reader.load("player/pangadil");
        assertEquals(TYPES.capture(player::attributes), TYPES.capture(typed::attributes));
        assertThrows(IOException.class, () -> reader.load("player/unbekannt"));
    }

    /** Rebuild a player and every inventory object from the current attributes without a store directory. */
    @Test
    @Tag("JADV-210")
    void copiesPlayerAndInventoryInMemory() {
        var persistence = new Persistence(new JsonAttributeStore(Optional.empty()), TYPES);
        var stack = new GameObject("Trank", "3/20");
        var potion = new InfusedPotion("Heiltrank", "healing");
        var player = new Player("Pangadil", new Inventory(List.of(stack, potion)));

        Player copy = persistence.copy(player);

        assertEquals(player.getClass(), copy.getClass());
        assertNotSame(player, copy);
        assertEquals(TYPES.capture(player::attributes), TYPES.capture(copy::attributes));
        assertNotSame(player.inventory(), copy.inventory());
        var elements = copy.inventory().elements();
        assertNotSame(stack, elements.getFirst());
        assertEquals("3/20", elements.getFirst().stackSize());
        var copiedPotion = assertInstanceOf(InfusedPotion.class, elements.get(1));
        assertNotSame(potion, copiedPotion);
        assertEquals("healing", copiedPotion.effect);
    }

    /**
     * Preserve an embedded extension attribute when replacing the player's career snapshot.
     * @throws IOException if the booked player cannot be saved or restored
     */
    @Test
    @Tag("JADV-247")
    void careerBookingUsesTheExtendedSnapshotRegistry() throws IOException {
        var persistence = persistence();
        var player = new Player("Pangadil", new Inventory(List.of(new InfusedPotion("Tonic", "healing"))));
        var career = new Career(Profession.WARRIOR);
        persistence.save(player);
        persistence.commitCareer(player, new Player.Ownership(1, player.ownership().possessions()),
                player.name(), career, career.fullVitals());

        Player restored = persistence.load("player/pangadil");
        assertEquals(career.attributes(), restored.career().orElseThrow().attributes());
        assertEquals("healing", assertInstanceOf(InfusedPotion.class, restored.inventory().elements().getFirst()).effect);
    }

    /** Apply the same public restoration contract to an in-memory copy. */
    @Test
    @Tag("JADV-210")
    void rejectsCopyOfUnregisteredType() {
        var persistence = new Persistence(new JsonAttributeStore(Optional.empty()));
        var object = new GameObject("Schwert") {};

        var failure = assertThrows(IllegalArgumentException.class, () -> persistence.copy(object));
        assertTrue(failure.getMessage().contains(object.getClass().getName()));
    }

    /**
     * Save a player subtype under the inherited player address and restore its concrete class.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    void roundTripsAPlayerSubclassWithTheInheritedIdRule() throws IOException {
        var persistence = persistence();
        var player = new SuperPlayer("PANGADIL", new Inventory(List.of(new GameObject("Trank", "3/20"))));

        persistence.save(player);

        var restored = assertInstanceOf(SuperPlayer.class, persistence.load("player/pangadil"));
        assertEquals(TYPES.capture(player::attributes), TYPES.capture(restored::attributes));
    }

    /**
     * Reject a standalone object with no ID rule before any file is written.
     * @throws IOException if the fixture directory cannot be inspected
     */
    @Test
    void rejectsSavingAGameObjectWithoutAnIdRule() throws IOException {
        var persistence = persistence();

        var failure = assertThrows(IllegalArgumentException.class, () -> persistence.save(new GameObject("Schwert")));
        assertEquals("Object cannot be saved", failure.getMessage());
        try (var files = Files.list(directory)) {
            assertTrue(files.findAny().isEmpty());
        }
    }

    /**
     * Read a player snapshot containing a previous ID field and save using its canonical name.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    void readsAPlayerWithALegacyIdField() throws IOException {
        Path legacy = directory.resolve("player~legacy.json");
        Files.writeString(legacy, """
                {"class":"%s","name":"PANGADIL","id":"player/legacy",
                 "inventory":{"class":"%s","elements":[]}}
                """.formatted(Player.class.getName(), Inventory.class.getName()));
        var persistence = persistence();

        Player player = persistence.load("player/legacy");
        assertEquals("PANGADIL", player.name());
        persistence.save(player);
        assertTrue(Files.exists(directory.resolve("player~pangadil.json")));
    }

    /**
     * Reject a saved class name that cannot represent an inventory.
     * @throws IOException if the fixture cannot be written
     */
    @Test
    void rejectsWrongNestedClass() throws IOException {
        Path file = directory.resolve("player~pangadil.json");
        var persistence = persistence();
        persistence.save(new Player("Pangadil", new Inventory(List.of())));
        String original = Files.readString(file);
        for (String invalid : List.of(Player.class.getName(), "example.AbsentInventory")) {
            Files.writeString(file, original.replace(Inventory.class.getName(), invalid));
            assertThrows(IOException.class, () -> persistence.load("player/pangadil"));
        }
    }

    /**
     * Restore a previously stored game object whose class has no write rule.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    void readsAGameObjectWithoutAnIdRule() throws IOException {
        var store = new JsonAttributeStore(directory);
        store.save("item/schwert", new GameObject("Schwert").attributes());
        var persistence = new Persistence(store);

        GameObject restored = persistence.load("item/schwert");
        assertEquals(GameObject.class, restored.getClass());
        assertEquals("Schwert", restored.name());
        assertEquals("", restored.stackSize());
        assertThrows(ClassCastException.class, () -> persistence.<Player>load("item/schwert").inventory());
    }

    /**
     * Report a stack count that exceeds its saved maximum.
     * @throws IOException if the fixture cannot be written
     */
    @Test
    void rejectsInvalidSavedStackSize() throws IOException {
        Path file = directory.resolve("item~trank.json");
        var store = new JsonAttributeStore(directory);
        store.save("item/trank", new GameObject("Trank", "3/20").attributes());
        Files.writeString(file, Files.readString(file).replace("3/20", "21/20"));

        assertThrows(IOException.class, () -> new Persistence(store).load("item/trank"));
    }

    /**
     * Reject file access when the adapter receives no configured directory.
     */
    @Test
    void requiresDirectoryForFileAccess() {
        var persistence = new Persistence(new JsonAttributeStore(Optional.empty()));

        assertThrows(IOException.class, () -> persistence.load("player/pangadil"));
    }

    /**
     * Connect persistence to the example directory.
     * @return configured persistence workflow
     */
    private Persistence persistence() {
        return new Persistence(new JsonAttributeStore(directory), TYPES);
    }

    /** A player subtype that uses the player ID rule. */
    public static final class SuperPlayer extends Player {
        /**
         * Create an example player subtype with an inventory.
         * @param name displayed player name
         * @param inventory owned inventory
         */
        private SuperPlayer(String name, Inventory inventory) {
            super(name, inventory);
        }

        /**
         * Restore the inherited player fields.
         * @param attributes saved player attributes
         */
        public SuperPlayer(Attributes attributes) {
            super(attributes);
        }
    }

    /** A concrete test subclass discovered solely by its saved class name. */
    public static final class InfusedPotion extends GameObject {
        /** The effect recorded only by this subclass. */
        private final String effect;

        /**
         * Create an example potion with a particular effect.
         * @param name displayed item name
         * @param effect subclass-specific effect
         */
        private InfusedPotion(String name, String effect) {
            super(name);
            this.effect = effect;
        }

        /**
         * Restore both the inherited fields and the subclass effect.
         * @param attributes saved potion attributes
         */
        public InfusedPotion(Attributes attributes) {
            super(attributes);
            this.effect = attributes.require("effect", String.class);
        }

    }
}
