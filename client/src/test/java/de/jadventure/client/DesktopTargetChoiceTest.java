package de.jadventure.client;

import de.jadventure.client.view.PersonalViewState.Scene;
import de.jadventure.client.view.PersonalViewState.Terrain;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify choices among overlapping actor observations.
 *
 * <p>The synthetic scene includes visually distinct observations and exact action
 * references. Selecting a stale row must fail even if another current actor still
 * has similar visible data.</p>
 */
@Tag("JADV-227")
@Tag("JADV-232")
@Tag("JADV-232/J")
class DesktopTargetChoiceTest {
    /**
     * Choose either identified actor in an overlap, excluding the observer and anonymous appearance keys.
     */
    @Test
    void distinguishesIntentionalChoicesWithoutSwitchingToAnAppearanceKey() {
        String name = "Ork-Soldat vom nördlichen Tor ".repeat(5);
        var first = actor(15, 101, name).toBuilder().setForm("npc").build();
        var second = actor(18, 102, name).toBuilder().setForm("npc").build();
        var own = actor(20, 103, "Own").toBuilder().setOwn(true).build();
        var anonymous = actor(0, 104, "").toBuilder().setForm("outline").build();
        var scene = scene(first, second, own, anonymous);
        var chooser = new DesktopTargetChoice();
        chooser.open(List.of(second, own, anonymous, first), true, scene);
        assertEquals(List.of(first, second), chooser.view().choices());
        assertEquals("1 · " + name + " · NPC", chooser.view().label(first));
        assertEquals("2 · " + name + " · NPC", chooser.view().label(second));
        assertEquals(15, chooser.view().highlighted());
        chooser.move(1);
        assertEquals(18, chooser.view().highlighted());
        assertFalse(chooser.choose(102, scene), "an appearance key is not a target reference");
        assertTrue(chooser.choose(18, scene));
        assertEquals(second, chooser.view().action());
        chooser.refresh(scene(second));
        assertEquals("2 · " + name + " · NPC", chooser.view().label(chooser.view().action()));
        assertEquals(second, DesktopTargetChoice.authorized(scene, 18));
        assertNull(DesktopTargetChoice.authorized(scene, 102));
        assertNull(DesktopTargetChoice.authorized(scene, 20));
    }

    /**
     * Drop moved or withdrawn rows before an action and clear old contents on a lost baseline.
     */
    @Test
    void disallowsAStaleRowEvenWhenItsFigureIsStillVisibleElsewhere() {
        var first = actor(15, 101, "First");
        var second = actor(18, 102, "Second");
        var scene = scene(first, second);
        var chooser = new DesktopTargetChoice();
        chooser.open(List.of(first, second), false, scene);
        chooser.move(1);
        var moved = second.toBuilder().setX(5.5).build();
        chooser.refresh(scene(first, moved));
        assertFalse(chooser.choose(18, scene(first, moved)));
        assertEquals(List.of(first), chooser.view().choices());
        assertEquals(15, chooser.view().highlighted());
        chooser.refresh(null);
        assertFalse(chooser.view().open());

        chooser.open(List.of(first, second), true, scene);
        assertTrue(chooser.choose(18, scene));
        chooser.refresh(scene(first));
        assertFalse(chooser.view().open());
        chooser.refresh(scene);
        assertFalse(chooser.view().open(), "returning actor needs a new explicit pointer selection");
    }

    /**
     * Provide an observed figure on the shared cell.
     * @param reference positive target reference or zero for an anonymous appearance
     * @param observation appearance key used to store the actor independent of its grant
     * @param name displayed name
     * @return the synthetic actor
     */
    private static VisibleActor actor(long reference, long observation, String name) {
        return VisibleActor.newBuilder().setReference(reference).setObservation(observation).setName(name)
                .setX(4.5).setY(3.5).build();
    }

    /**
     * Construct one known scene with actor rows keyed by their appearance.
     * @param visible currently authorized actor observations
     * @return immutable personal scene for the choice model
     */
    private static Scene scene(VisibleActor... visible) {
        var terrain = new Terrain(0, ViewWire.pair(10, 10), 4.5, 3.5, Map.of(), Map.of());
        return new Scene(terrain, List.of(visible).stream()
                .collect(Collectors.toMap(ViewWire::actorKey, Function.identity())), Map.of(), List.of(), 0);
    }
}
