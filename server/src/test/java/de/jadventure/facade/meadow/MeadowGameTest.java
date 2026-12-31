package de.jadventure.facade.meadow;

import de.jadventure.application.world.ObjectManagement;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.PlayerVisits;
import de.jadventure.application.world.PossessionService;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise both Fundwiese profiles through persisted games and personal projections.
 *
 * <p>Restore each profile's independent cell and original equipped item. Generated frames and saves are inspected
 * through the same game path used by the local demo server.</p>
 */
class MeadowGameTest {
    /** Each test uses isolated player and area snapshots. */
    @TempDir
    Path snapshots;

    /**
     * Verify exclusive profile entry, player-specific inventory and one confirmed shield across a full reload.
     * @throws Exception if local snapshots or a booking cannot be read or committed
     */
    @Test
    @Tag("JADV-224")
    @Tag("JADV-224/A")
    @Tag("JADV-224/B")
    @Tag("JADV-224/C")
    void restoresIndependentCellsAndOriginalEquippedPiece() throws Exception {
        var game = game();
        assertEquals("UNKNOWN_PROFILE", game.enter("Other"));
        assertEquals("ENTERED", game.enter("Robin"));
        assertEquals("PROFILE_ACTIVE", game.enter("Robin"));
        assertEquals("ENTERED", game.enter("Mira"));
        var start = game.frame("Robin").getPlay();
        assertEquals(2, start.getActorsCount());
        assertEquals(start.getItemsList(), game.frame("Mira").getPlay().getItemsList());
        String shield = start.getItemsList().stream().filter(item -> item.getX() == 2.5 && item.getY() == 1.5)
                .findFirst().orElseThrow().getId();

        assertEquals("INVALID_TARGET", game.play("Robin", move(Double.NaN, 0), 1).getMessage());
        assertEquals("ACCEPTED", game.play("Robin", move(2, 0), 2).getMessage());
        assertEquals("ACCEPTED", game.play("Mira", move(2, 2), 1).getMessage());
        long due = System.nanoTime() + Duration.ofSeconds(1).toNanos();
        assertTrue(game.advance(due));
        assertTrue(game.advance(due + Duration.ofSeconds(1).toNanos()));
        assertEquals(0.5, actor(game.frame("Mira").getPlay(), "Robin").getY());
        assertEquals(2.5, actor(game.frame("Robin").getPlay(), "Mira").getY());
        assertEquals("APPLIED", game.play("Robin", possession("pickup", shield), 3)
                .getPlay().getReceipt().getMessage());
        var denied = game.play("Mira", possession("pickup", shield), 2).getPlay().getReceipt();
        assertEquals("UNAVAILABLE", denied.getMessage());
        assertEquals(0, denied.getRevision());
        var robin = game.frame("Robin").getPlay();
        var mira = game.frame("Mira").getPlay();
        assertEquals(1, robin.getInventoryRevision());
        assertEquals(denied.getRevision(), mira.getInventoryRevision());
        assertEquals(shield, robin.getInventory(0));
        assertTrue(robin.getItemsList().stream().anyMatch(item -> shield.equals(item.getId()) && !item.hasX()));
        assertEquals(0, mira.getInventoryCount());
        assertFalse(mira.getItemsList().stream().anyMatch(item -> shield.equals(item.getId())));

        assertEquals("APPLIED", game.play("Robin", possession("equip", shield), 4).getPlay().getReceipt().getMessage());
        game.leave("Mira");
        game.leave("Robin");

        var reopened = game();
        assertEquals("ENTERED", reopened.enter("Robin"));
        assertEquals("ENTERED", reopened.enter("Mira"));
        robin = reopened.frame("Robin").getPlay();
        mira = reopened.frame("Mira").getPlay();
        assertEquals(2.5, actor(mira, "Robin").getX());
        assertEquals(0.5, actor(mira, "Robin").getY());
        assertEquals(2.5, actor(robin, "Mira").getX());
        assertEquals(2.5, actor(robin, "Mira").getY());
        assertEquals(shield, actor(robin, "Robin").getSlots(0).getItem());
        assertEquals("SHIELD", actor(mira, "Robin").getSlots(0).getItem());
        assertFalse(mira.getItemsList().stream().anyMatch(item -> shield.equals(item.getId())));
        assertEquals(0, robin.getInventoryCount());
        assertEquals(0, mira.getInventoryCount());
    }

    /**
     * Create a fresh server service graph that shares only the on-disk data with older graphs.
     * @return server-side game service for the packaged demo
     */
    private MeadowGame game() {
        var persistence = new Persistence(new JsonAttributeStore(snapshots));
        var objects = new ObjectManagement(persistence);
        var maps = new WorldMaps(objects);
        var visits = new PlayerVisits(objects, maps);
        return new MeadowGame(maps, visits, new PossessionService(visits, persistence), persistence);
    }

    /**
     * Find a named actor in the observer's projection.
     * @param projection confirmed scene
     * @param name displayed actor
     * @return projected actor
     */
    private VisibleActor actor(Play projection, String name) {
        return projection.getActorsList().stream().filter(actor -> name.equals(actor.getName()))
                .findFirst().orElseThrow();
    }

    /**
     * Make a generated movement request.
     * @param x east coordinate
     * @param y north coordinate
     * @return requested action
     */
    private Play move(double x, double y) {
        return Play.newBuilder().setAction("move").setX(x).setY(y).build();
    }

    /**
     * Make a generated ownership request with a fresh identifier.
     * @param action pickup or equip
     * @param item piece ID
     * @return requested action
     */
    private Play possession(String action, String item) {
        return Play.newBuilder().setAction(action).setItem(item).setActionId(UUID.randomUUID().toString()).build();
    }
}
