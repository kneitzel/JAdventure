package de.jadventure.business.world;

import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import lombok.SuperBuilder;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies fluent construction across the game object hierarchy.
 *
 * <p>The scenarios construct inherited fields through the generated builders, then inspect
 * the actual player and base object values. They also check that omitted optional attributes
 * take their defaults and that required input and normal domain checks still apply.</p>
 */
@Tag("JADV-211")
class GameObjectBuilderTest {
    /** Creates the test fixture. */
    GameObjectBuilderTest() {
    }

    /** An omitted stack size has the same state as direct construction. */
    @Test
    void buildsAnIndividualGameObject() {
        var object = GameObject.builder().name("Trank").build();

        assertEquals(new GameObject("Trank").attributes(), object.attributes());
    }

    /** A subclass builder accepts fields from each level of the hierarchy. */
    @Test
    void buildsAPlayerAndItsSubclassWithInheritedFields() {
        var inventory = new Inventory(List.of(GameObject.builder().name("Trank").stackSize("3/20").build()));
        var player = Player.builder().name("Pangadil").inventory(inventory).build();
        var scout = Scout.builder().name("Mira").stackSize("1/1").inventory(inventory).region("Alderwell").build();

        assertEquals(new Player("Pangadil", inventory).attributes(), player.attributes());
        assertEquals("Mira", scout.name());
        assertEquals("1/1", scout.stackSize());
        assertSame(inventory, scout.inventory());
        assertEquals("Alderwell", scout.region);
    }

    /** Builder construction applies the name, stack, and inventory constraints. */
    @Test
    void rejectsInvalidBuilderValues() {
        var inventory = new Inventory(List.of());

        assertThrows(IllegalArgumentException.class, () -> GameObject.builder().name(" ").build());
        assertThrows(IllegalArgumentException.class,
                () -> Player.builder().name("Pangadil").inventory(inventory).stackSize("21/20").build());
        assertThrows(NullPointerException.class, () -> GameObject.builder().name("Trank").stackSize(null));
        assertThrows(NullPointerException.class, () -> Player.builder().name("Pangadil").build());
    }

    /** A player subclass with a field of its own for testing builder inheritance. */
    @SuperBuilder
    static final class Scout extends Player {
        /** Region assigned to the scout. */
        private final String region;
    }
}
