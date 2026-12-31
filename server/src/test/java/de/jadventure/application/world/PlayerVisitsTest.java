package de.jadventure.application.world;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify admission, visit authority and restoration of saved locations.
 *
 * <p>Compare players in different areas and verify refusal of obsolete visits. An area reloaded under the same ID has a
 * different runtime identity, so the earlier visit stays invalid.</p>
 */
class PlayerVisitsTest {
    /** Bundled map used by the shared zone and independent instances. */
    private static final String MAP_ID = "map:uebungsplatz";
    /** Address of its shared zone. */
    private static final AreaId ZONE_ID = new AreaId("zone:uebungsplatz");
    /** Temporary store for each test. */
    @TempDir
    Path directory;
    /** Snapshot adapter used for verifying generated player attributes. */
    private JsonAttributeStore store;
    /** Saves and restores players and areas. */
    private Persistence persistence;
    /** Manages area identity and unloading during the tests. */
    private ObjectManagement objects;
    /** Opens the zone and creates independent instances. */
    private WorldMaps worldMaps;
    /** Owns active visits for this test server. */
    private PlayerVisits visits;

    /** Configure a fresh world using the test's snapshot directory. */
    @BeforeEach
    void configureWorld() {
        store = new JsonAttributeStore(directory);
        persistence = new Persistence(store);
        objects = new ObjectManagement(persistence);
        worldMaps = new WorldMaps(objects);
        visits = new PlayerVisits(objects, worldMaps);
    }

    /**
     * Start two different instances and the shared zone, each with its own participants.
     * @throws IOException if a map or area cannot be opened
     */
    @Test
    @Tag("JADV-216")
    void listsOnlyParticipantsOfTheRequestedArea() throws IOException {
        Instance first = worldMaps.createInstance(MAP_ID);
        Instance second = worldMaps.createInstance(MAP_ID);
        var firstId = instanceId(first);
        var secondId = instanceId(second);

        var firstVisit = visits.enter(player("Erin"), firstId, "start");
        var secondVisit = visits.enter(player("Oren"), secondId, "start");
        var zoneVisit = visits.enter(player("Nia"), ZONE_ID, "start");

        assertEquals(new PlayerLocation(firstId, first.map().start()), firstVisit.location());
        assertEquals(new PlayerLocation(secondId, second.map().start()), secondVisit.location());
        assertEquals(new PlayerLocation(ZONE_ID, first.map().start()), zoneVisit.location());
        assertEquals(List.of("player:erin"), visits.participants(firstId));
        assertEquals(List.of("player:oren"), visits.participants(secondId));
        assertEquals(List.of("player:nia"), visits.participants(ZONE_ID));
    }

    /**
     * Replace a visit on re-entry and area changes, even for a newly loaded player object with the same ID.
     * @throws IOException if a map or area cannot be opened
     */
    @Test
    @Tag("JADV-216")
    void onlyTheCurrentVisitCanAuthorizeARequest() throws IOException {
        var original = player("Erin");
        var firstVisit = visits.enter(original, ZONE_ID, "start");
        var secondVisit = visits.enter(original, ZONE_ID, "start");
        assertNotSame(firstVisit, secondVisit);
        assertThrows(IllegalStateException.class, () -> visits.requireCurrent(firstVisit));
        assertFalse(visits.leave(firstVisit));
        assertEquals(secondVisit.location(), visits.requireCurrent(secondVisit));
        assertEquals(List.of("player:erin"), visits.participants(ZONE_ID));

        var restoredPlayer = player("erin");
        var instanceId = instanceId(worldMaps.createInstance(MAP_ID));
        var moved = visits.enter(restoredPlayer, instanceId, "start");
        assertThrows(IllegalStateException.class, () -> visits.requireCurrent(secondVisit));
        assertTrue(visits.participants(ZONE_ID).isEmpty());
        assertEquals(List.of("player:erin"), visits.participants(instanceId));
        assertThrows(IllegalArgumentException.class, () -> visits.enter(restoredPlayer, ZONE_ID, "unknown"));
        assertEquals(moved.location(), visits.requireCurrent(moved));
        assertEquals(moved.location(), restoredPlayer.location().orElseThrow());

        assertTrue(visits.leave(moved));
        assertTrue(visits.participants(instanceId).isEmpty());
        assertThrows(IllegalStateException.class, () -> visits.requireCurrent(moved));
        assertEquals(moved.location(), restoredPlayer.location().orElseThrow());
    }

    /**
     * Reload an area and player against a new map definition, preserving the valid saved coordinates.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-216")
    void restoresTheSavedCellAfterTheMapEntryMoves() throws IOException {
        Instance instance = worldMaps.createInstance(MAP_ID);
        var player = player("Erin");
        var admission = visits.enter(player, instanceId(instance), "start");
        persistence.save(instance);
        persistence.save(player);
        AttributeMap saved = store.load("player/erin");
        AttributeMap location = saved.require("location", AttributeMap.class);
        assertEquals(Set.of("area", "x", "y"), location.values().keySet());
        assertEquals(instanceId(instance).value(), location.require("area", String.class));
        assertEquals(player.location(), persistence.copy(player).location());

        var changedStart = new Map.Cell(0, 0);
        persistence.save(new Map("uebungsplatz", instance.map().width(), instance.map().height(),
                changedStart, instance.map().gates(), instance.map().npcPlacements()));
        configureWorld();
        Player restored = persistence.load("player/erin");
        assertTrue(visits.participants(instanceId(instance)).isEmpty());
        var current = visits.restore(restored);
        assertNotSame(admission, current);
        assertThrows(IllegalStateException.class, () -> visits.requireCurrent(admission));
        assertEquals(admission.location(), current.location());
        assertEquals(List.of("player:erin"), visits.participants(instanceId(instance)));
        assertEquals(changedStart, visits.enter(player("Nia"), instanceId(instance), "start").location().cell());
    }

    /**
     * Read old snapshots without a location and offer a checked alternative to an unavailable instance.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-216")
    void rejectsAnUnavailableInstanceAndAcceptsAValidZoneEntry() throws IOException {
        var player = player("Erin");
        persistence.save(player);
        assertFalse(store.load("player/erin").values().containsKey("location"));
        Player legacy = persistence.load("player/erin");
        assertTrue(legacy.location().isEmpty());
        assertThrows(IllegalStateException.class, () -> visits.restore(legacy));
        assertThrows(IllegalArgumentException.class, () -> new AreaId(MAP_ID));

        Instance instance = worldMaps.createInstance(MAP_ID);
        var admission = visits.enter(legacy, instanceId(instance), "start");
        persistence.save(legacy);
        objects.unload(instanceId(instance).value());
        assertTrue(visits.participants(instanceId(instance)).isEmpty());
        assertThrows(IllegalStateException.class, () -> visits.requireCurrent(admission));
        Player restored = persistence.load("player/erin");
        var unavailable = assertThrows(IOException.class, () -> visits.restore(restored));
        assertTrue(unavailable.getMessage().contains(instanceId(instance).value()));
        assertEquals(admission.location(), restored.location().orElseThrow());

        var checkedEntry = visits.enter(restored, ZONE_ID, "start");
        persistence.save(restored);
        configureWorld();
        assertEquals(checkedEntry.location(), visits.restore(persistence.load("player/erin")).location());
    }

    /**
     * Reject blocked or out-of-bounds cells and preserve the most recent successful entry.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-216")
    void checksCellsAgainstCurrentGateStateAndMapBounds() throws IOException {
        var start = new Map.Cell(2, 1);
        persistence.save(new Map("uebungsplatz", 3, 2, start, java.util.Map.of("nordtor", start)));
        var zone = worldMaps.openZone(MAP_ID);
        var player = player("Erin");
        assertThrows(IllegalArgumentException.class, () -> visits.enter(player, ZONE_ID, "start"));
        assertTrue(visits.participants(ZONE_ID).isEmpty());
        assertTrue(player.location().isEmpty());

        zone.setGateOpen("nordtor", true);
        var accepted = visits.enter(player, ZONE_ID, "start");
        persistence.save(player);
        zone.setGateOpen("nordtor", false);
        assertThrows(IllegalArgumentException.class, () -> visits.restore(player));
        assertEquals(accepted.location(), visits.requireCurrent(accepted));

        persistence.save(new Map("uebungsplatz", 1, 1, new Map.Cell(0, 0), java.util.Map.of()));
        configureWorld();
        Player restored = persistence.load("player/erin");
        assertThrows(IllegalArgumentException.class, () -> visits.restore(restored));
        assertTrue(visits.participants(ZONE_ID).isEmpty());
        assertEquals(accepted.location(), restored.location().orElseThrow());
        assertEquals(new Map.Cell(0, 0), visits.enter(restored, ZONE_ID, "start").location().cell());
    }

    /**
     * Evict and reload a saved instance to verify that its previous tokens cannot act on the restored area.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-216")
    void keepsVisitsInvalidAcrossAreaReloadUnderTheSameId() throws IOException {
        Instance instance = worldMaps.createInstance(MAP_ID);
        var areaId = instanceId(instance);
        var player = player("Erin");
        var old = visits.enter(player, areaId, "start");
        persistence.save(instance);
        objects.unload(areaId.value());

        var current = visits.restore(player);
        assertThrows(IllegalStateException.class, () -> visits.requireCurrent(old));
        assertFalse(visits.leave(old));
        assertEquals(old.location(), visits.requireCurrent(current));
        assertEquals(List.of("player:erin"), visits.participants(areaId));
    }

    /**
     * Create a player with an empty inventory.
     * @param name display name
     * @return player before entry
     */
    private static Player player(String name) {
        return Player.builder().name(name).inventory(new Inventory(List.of())).build();
    }

    /**
     * Obtain the address of a run for admission requests.
     * @param instance independently created area
     * @return typed address of that instance
     */
    private static AreaId instanceId(Instance instance) {
        return new AreaId("instance:" + instance.instanceId());
    }
}
