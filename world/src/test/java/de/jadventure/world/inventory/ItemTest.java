package de.jadventure.world.inventory;

import de.jadventure.world.simulation.facade.Zone;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Persistence and timing checks with real files and no sleeping. */
final class ItemTest {
    /** Isolated world. */
    @TempDir Path directory;
    /** Reachable from Robin's initial position. */
    private static final Point HERE = new Point(17.5, 15);
    /** One reusable shield source. */
    private static final Map<String,ItemSpawn> SITES = Map.of("box", new ItemSpawn("shield", HERE, 300L));
    /** Test time in epoch milliseconds. */
    private long now = 1_000_000;
    /** Clock controlled by the test. */
    private final Clock clock = new Clock() {
        /** {@inheritDoc} */
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        /** {@inheritDoc} */
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        /** {@inheritDoc} */
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    };

    /** Fresh fixture. */
    ItemTest() {}

    /** A player command using a named request for replay.
     * @param op operation
     * @param request request key
     * @param id instance ID
     * @return command
     */
    private static Command order(String op, String request, String id) {
        return new Command(op, request, id, 0, 0);
    }

    /** Exercise the full server CRUD path, including protection and stale clicks.
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-26") @Tag("JADV-17")
    void crudAndRollback() throws IOException {
        String id;
        try (var zone = new Zone(directory, 1, clock, Map.of())) {
            zone.join("Robin");
            assertThrows(IllegalArgumentException.class, () -> zone.createItem("unknown", HERE));
            assertThrows(IllegalArgumentException.class, () -> zone.createItem("shield", new Point(22.7,10.3)));
            id = zone.createItem("shield", new Point(10,10)).id();
            zone.command("Robin", order("take","walking",id));
            var moved = zone.moveItem(id, HERE);
            zone.tick();
            assertEquals("Fundort geändert", zone.view("Robin").notice());
            assertEquals(moved, zone.findItem(id).orElseThrow());
            assertEquals(HERE, zone.view("Robin").ground().get(id));
            var pending = Files.createDirectory(directory.resolve("drachenwiese.tmp"));
            try {
                assertThrows(UncheckedIOException.class, () -> zone.deleteItem(id));
                assertEquals(moved, zone.findItem(id).orElseThrow());
            } finally {
                Files.delete(pending);
            }
        }
        try (var zone = new Zone(directory, 1, clock, Map.of())) {
            assertEquals(HERE, zone.findItem(id).orElseThrow().position());
            zone.deleteItem(id);
            assertTrue(zone.findItem(id).isEmpty());
            assertThrows(NoSuchElementException.class, () -> zone.deleteItem(id));
        }
        try (var zone = new Zone(directory, 1, clock, Map.of())) {
            assertTrue(zone.items().isEmpty());
        }
    }

    /** A retry, an old pickup and a repeated tick cannot claim or duplicate the next offer. */
    @Test @Tag("JADV-25") @Tag("JADV-26") @Tag("JADV-27") @Tag("JADV-15")
    void exactDeadlineAndTwoShields() {
        try (var zone = new Zone(directory, 2, clock, SITES)) {
            zone.join("Robin");
            zone.join("Mira");
            var first = zone.items().keySet().iterator().next();
            var take = order("take","one",first);
            zone.command("Robin",take);
            assertFalse(zone.view("Mira").types().containsKey(first));
            assertThrows(IllegalStateException.class, () -> zone.deleteItem(first));
            assertThrows(IllegalStateException.class, () -> zone.moveItem(first, HERE));
            now += 299_999;
            zone.tick();
            assertTrue(zone.view("Robin").ground().isEmpty());
            zone.command("Robin",take);
            now++;
            zone.tick();
            var second = zone.view("Robin").ground().keySet().iterator().next();
            assertNotEquals(first, second);
            assertEquals("shield",zone.view("Mira").types().get(second));
            zone.command("Mira",order("take","late",first));
            zone.command("Robin",take);
            zone.tick();
            assertEquals(Map.of(second,HERE),zone.view("Robin").ground());
            zone.command("Robin",order("take","two",second));
            assertEquals(Set.of(first,second),zone.view("Robin").inventory());
            zone.command("Robin",order("equip","a",first));
            zone.command("Robin",order("equip","b",second));
            assertEquals(Set.of(first),zone.view("Robin").inventory());
            assertEquals(Set.of(second),zone.view("Mira").actors().getFirst().equipped());
            zone.leave("Robin");
            assertTrue(zone.view("Mira").types().isEmpty());
        }
    }

    /** Downtime counts, a long pause yields only one copy, and a retired offer stays gone. */
    @Test @Tag("JADV-27") @Tag("JADV-17") @Tag("JADV-26")
    void catchUpBeforeEntry() {
        String first;
        try (var zone = new Zone(directory, 3, clock, SITES)) {
            zone.join("Robin");
            first = zone.items().keySet().iterator().next();
            zone.command("Robin", order("take","a",first));
        }
        now += 3_600_000;
        assertThrows(UncheckedIOException.class, () -> new Zone(directory, 3));
        try (var zone = new Zone(directory, 3, clock, SITES)) {
            zone.join("Mira");
            assertEquals(2,zone.items().size());
            assertEquals("Robin",zone.findItem(first).orElseThrow().owner());
            var offer = zone.view("Mira").ground();
            assertEquals(1,offer.size());
            zone.deleteItem(offer.keySet().iterator().next());
        }
        now += 3_600_000;
        try (var zone = new Zone(directory, 3, clock, SITES)) {
            zone.join("Robin");
            assertEquals(Set.of(first),zone.view("Robin").inventory());
            assertTrue(zone.view("Robin").ground().isEmpty());
        }
    }

    /** Neither failure can expose uncommitted changes.
     * @throws IOException on file system failure
     */
    @Test @Tag("JADV-27") @Tag("JADV-17")
    void failedPickupAndRespawn() throws IOException {
        try (var zone = new Zone(directory, 4, clock, SITES)) {
            zone.join("Robin");
            var first = zone.items().keySet().iterator().next();
            var pending = Files.createDirectory(directory.resolve("drachenwiese.tmp"));
            zone.command("Robin",order("take","failed",first));
            assertEquals("Speichern fehlgeschlagen", zone.view("Robin").notice());
            now += 300_000;
            zone.tick();
            assertEquals(Map.of(first,HERE),zone.view("Robin").ground());
            Files.delete(pending);
            zone.command("Robin",order("take","failed",first));
            Files.createDirectory(pending);
            now += 300_000;
            zone.tick();
            assertTrue(zone.view("Robin").ground().isEmpty());
            Files.delete(pending);
            for (int i=0; i<21; ++i) zone.tick();
            assertEquals(1,zone.view("Robin").ground().size());
            assertEquals(Set.of(first),zone.view("Robin").inventory());
        }
    }

    /** Migrates a real version-one shape exactly once without reviving an offline owner's shield.
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-17") @Tag("JADV-25")
    void upgradeLegacySave() throws IOException {
        var file = directory.resolve("drachenwiese.json");
        var old = """
                {"schema":1,"content":"drachenwiese-1","revision":143,
                 "positions":{"Robin":{"x":10.5,"y":10.0},"Mira":{"x":19.3,"y":15.9}},
                 "items":{"shield":{"owner":"Robin","equipped":true},"sword":{"owner":"Mira","equipped":false}},
                 "replies":{"Robin/x":"vorher"}}
                """;
        Files.writeString(file,old);
        String shield;
        try (var zone = new Zone(directory, 5)) {
            zone.join("Robin");
            shield = zone.view("Robin").actors().getFirst().equipped().iterator().next();
            assertEquals("shield",zone.findItem(shield).orElseThrow().typeId());
            assertEquals(3,zone.view("Robin").ground().size());
            zone.command("Robin",order("unequip","x",shield));
            assertEquals("vorher",zone.view("Robin").notice());
        }
        assertEquals(old, Files.readString(directory.resolve("drachenwiese.schema1.json")));
        assertEquals(3, Game.JSON.readTree(file.toFile()).get("schema").intValue());
        try (var zone = new Zone(directory, 5)) {
            assertTrue(zone.findItem(shield).orElseThrow().equipped());
            zone.join("Mira");
            assertEquals(1,zone.view("Mira").inventory().size());
            assertEquals(5,zone.items().size());
        }
    }

    /** Check the full-frame transport budget at both boundaries. */
    @Test @Tag("JADV-26") @Tag("JADV-27")
    void snapshotBudget() {
        var pieces = new java.util.HashMap<String,ItemInstance>();
        var step = new Point(10.123456789012345,10.123456789012345);
        for (int i=0; i<128; ++i) {
            var item = ItemInstance.create("greatsword", step, null);
            pieces.put(item.id(),item);
        }
        var stock = new ItemStock(Map.of(),pieces,Map.of());
        assertThrows(IllegalArgumentException.class, () -> stock.add(ItemInstance.create("shield",HERE,null)));
        for (int i=0; i<ItemStock.MAX_OWNED; ++i) {
            var item = ItemInstance.create("greatsword",step,null).held("Robin",false);
            pieces.put(item.id(),item);
        }
        var full = new ItemStock(Map.of(),pieces,Map.of());
        var loose = pieces.values().stream().filter(it -> it.owner()==null).findFirst().orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> full.take(loose,"Robin",now));
    }

    /** Invalid definitions and broken spawn accounting fail closed.
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-27") @Tag("JADV-25")
    void rejectsInvalidData() throws IOException {
        assertThrows(IllegalArgumentException.class, () -> new ItemSpawn("shield",HERE,0L));
        assertThrows(IllegalArgumentException.class, () -> new ItemStock(SITES,Map.of(),Map.of()));
        var path = directory.resolve("sites.json");
        var site = """
                "box":{"typeId":"shield","position":{"x":1,"y":2},"respawnSeconds":4}
                """;
        Files.writeString(path, "{"+site+","+site+"}");
        assertThrows(UncheckedIOException.class, () -> ItemSpawn.load(path));
        Files.writeString(path, "{"+site.replace("\"x\":1,", "")+"}");
        assertThrows(UncheckedIOException.class, () -> ItemSpawn.load(path));
        Files.writeString(path, "{"+site.replace(":4",":1.5")+"}");
        assertThrows(UncheckedIOException.class, () -> ItemSpawn.load(path));
    }
}
