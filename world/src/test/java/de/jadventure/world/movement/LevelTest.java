package de.jadventure.world.movement;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.adapter.file.WorldCatalog;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.simulation.facade.Zone;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises authoring, public geometry and independently persisted runs. */
final class LevelTest {
    /** Real example shared with the launcher. */
    private static final Path FILE = Path.of("../docs/examples/muehlenweg.json");
    /** Deterministic pickup time. */
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(100),ZoneOffset.UTC);
    /** Catalog loaded independently of any running zone. */
    private final WorldCatalog catalog = WorldCatalog.load(FILE);
    /** Test variant. */
    private final LevelDefinition blocked = catalog.level("gesperrt");
    /** Control variant. */
    private final LevelDefinition open = catalog.level("frei");
    /** Private saves and fixtures. */
    @TempDir Path directory;

    /** Fresh fixtures for every test. */
    LevelTest() {}

    /** The same forest occurs twice with different offsets on one shared raster. */
    @Test @Tag("JADV-28")
    void stamps() {
        var map = blocked.map();
        assertSame(map,open.map());
        assertEquals(30,map.width());
        assertEquals(20,map.height());
        assertEquals('~',map.cell(17,4));
        assertEquals('=',map.cell(17,12));
        assertTrue(map.obstacles().contains(new Obstacle("pine",1.5,1.4,.72)));
        assertTrue(map.obstacles().contains(new Obstacle("pine",11.5,1.4,.72)));
        assertEquals(open.publicMap(),blocked.publicMap());
        assertNotEquals(open.collisionMap(),blocked.collisionMap());
    }

    /** Reject missing references, invalid layouts and inaccessible placements before activation.
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-28") @Tag("JADV-30")
    void rejectsBrokenWorld() throws IOException {
        var file = directory.resolve("invalid.json");
        var source = Files.readString(FILE);
        for (String invalid : List.of(
                source.replace("\"wald\", \"lichtung\"", "\"lichtung\""),
                source.replace("\"bruecke\":", "\"missing\":"),
                source.replace("w===w","w==w"),
                source.replace("\"sued\", \"Drache\"", "\"west\", \"Drache\""),
                source.replace("\"visible\": false, ",""),
                source.replace("\"west\":", "\"elsewhere\":"),
                source.replace("\"Robin\": \"west\"", "\"Robin\": \"mitte\""),
                source.replace("\"at\": \"schild\"", "\"at\": \"mitte\""),
                source.replace("\"map\": \"ufer\"", "\"map\": \"other\""))) {
            Files.writeString(file,invalid);
            var error = assertThrows(RuntimeException.class, () -> WorldCatalog.load(file));
            assertTrue(error instanceof IllegalArgumentException || error instanceof UncheckedIOException,
                    error::toString);
        }
    }

    /** Every shortcut must respect both the hidden circle and the river banks. */
    @Test @Tag("JADV-30") @Tag("JADV-09")
    void clearance() {
        var nav = new Navigation(blocked.collisionMap(),Game.PLAYER_RADIUS,List.of());
        Point west = blocked.starts().get("Robin"), bank = new Point(15,12.5);
        assertTrue(new Navigation(open.collisionMap(),Game.PLAYER_RADIUS,List.of()).canMove(west,bank));
        assertFalse(nav.canMove(west,bank));
        var route = nav.route(west,bank,0);
        assertTrue(route.size()>1);
        for (Point step : route) {
            assertTrue(nav.canMove(west,step));
            west = step;
        }
        assertEquals(bank,west);
        assertTrue(nav.canMove(bank,new Point(20,12.5)));
        assertFalse(nav.canMove(new Point(15.6,11.3),new Point(20,11.3)));
        assertFalse(nav.canMove(new Point(15.5,9),new Point(20,9)));
        try (var zone = new Zone(directory,1,CLOCK,blocked)) {
            var item = zone.items().values().iterator().next();
            assertThrows(IllegalArgumentException.class, () -> zone.createItem("shield",new Point(12.5,12.5)));
            assertThrows(IllegalArgumentException.class, () -> zone.moveItem(item.id(),new Point(17,9)));
            assertEquals(Map.of(item.id(),item),zone.items());
        }
    }

    /** Small barriers can prevent a pickup even when the item is in reach. */
    @Test @Tag("JADV-30")
    void flagsAreIndependent() {
        var shape = new Obstacle("marker",12.5,12.5,.2);
        for (boolean visible : List.of(true,false)) {
            for (boolean solid : List.of(true,false)) {
                var level = new LevelDefinition("test","Probe","ufer",open.map(),open.starts(),Map.of(),
                        Map.of("barrier",new LevelDefinition.PlacedObject(shape,visible,solid)));
                assertEquals(visible,level.publicMap().obstacles().contains(shape));
                var nav = new Navigation(level.collisionMap(),Game.PLAYER_RADIUS,List.of());
                var from = new Point(11.8,12.5);
                var to = new Point(13.2,12.5);
                assertEquals(!solid,nav.reached(from,to,Game.REACH));
                assertEquals(!solid,nav.canMove(from,to));
            }
        }
    }

    /** Two copies have unrelated IDs, owners and deadlines. Restart resumes only the selected run.
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-29") @Tag("JADV-27")
    void independentInstances() throws IOException {
        UUID id;
        String shield;
        try (var a = new Zone(directory,1,CLOCK,blocked);
             var b = new Zone(directory.resolve("other"),1,CLOCK,blocked)) {
            a.join("Robin");
            b.join("Robin");
            id = a.welcome("Robin").instanceId();
            assertNotEquals(id,b.welcome("Robin").instanceId());
            shield = a.items().keySet().iterator().next();
            assertFalse(b.items().containsKey(shield));
            a.command("Robin",new Command("take","pick",shield,0,0));
            for (int i=0;i<300 && a.view("Robin").inventory().isEmpty();i++) a.tick();
            assertTrue(a.view("Robin").inventory().contains(shield));
            assertTrue(a.view("Robin").ground().isEmpty());
            assertEquals(1,b.view("Robin").ground().size());
            assertTrue(b.view("Robin").inventory().isEmpty());
        }
        var file = directory.resolve("drachenwiese.json");
        byte[] before = Files.readAllBytes(file);
        assertThrows(UncheckedIOException.class, () -> new Zone(directory,1,CLOCK,open));
        var changed = new LevelDefinition(blocked.id(),blocked.title(),blocked.mapId(),blocked.map(),
                blocked.starts(),blocked.spawns(),open.objects());
        assertThrows(UncheckedIOException.class, () -> new Zone(directory,1,CLOCK,changed));
        assertArrayEquals(before,Files.readAllBytes(file));
        try (var a = new Zone(directory,1,Clock.fixed(Instant.ofEpochSecond(105),ZoneOffset.UTC),blocked)) {
            a.join("Robin");
            a.tick();
            assertEquals(id,a.welcome("Robin").instanceId());
            assertTrue(a.view("Robin").inventory().contains(shield));
            assertEquals(1,a.view("Robin").ground().size());
            assertFalse(a.view("Robin").ground().containsKey(shield));
        }
    }

    /** A schema 2 meadow retains the exact stock and receives a permanent identity.
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-29") @Tag("JADV-17")
    void previousSave() throws IOException {
        var file = directory.resolve("drachenwiese.json");
        Map<String,ItemInstance> items;
        try (var zone = new Zone(directory,1)) { items = zone.items(); }
        var root = (ObjectNode)Game.JSON.readTree(file.toFile());
        root.remove(List.of("id","level"));
        root.put("schema",2).put("content","drachenwiese-2");
        Game.JSON.writeValue(file.toFile(),root);
        byte[] old = Files.readAllBytes(file);
        try (var zone = new Zone(directory,1)) {
            assertEquals(items,zone.items());
            zone.join("Robin");
            assertNotNull(zone.welcome("Robin").instanceId());
        }
        assertArrayEquals(old,Files.readAllBytes(directory.resolve("drachenwiese.schema2.json")));
        assertEquals(3,Game.JSON.readTree(file.toFile()).get("schema").intValue());
    }
}
