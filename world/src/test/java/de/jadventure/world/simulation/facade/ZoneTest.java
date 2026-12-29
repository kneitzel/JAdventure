package de.jadventure.world.simulation.facade;

import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.movement.Navigation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** End-to-end tests through the public zone interface with real local snapshots. */
final class ZoneTest {
    /** Instance IDs of the five original offers in this individual test world. */
    private String chest, legs, shield, sword, greatsword;

    /** Records the initial IDs so all later assertions check identity across transitions.
     * @param frame fresh default world
     */
    private void identify(Frame frame) {
        var ids = new java.util.HashMap<String,String>();
        frame.types().forEach((id, type) -> assertNull(ids.put(type, id)));
        assertEquals(Set.of("chest","legs","sword","greatsword","shield"), ids.keySet());
        chest = ids.get("chest");
        legs = ids.get("legs");
        shield = ids.get("shield");
        sword = ids.get("sword");
        greatsword = ids.get("greatsword");
    }

    /** Creates one isolated test fixture. */
    ZoneTest() {}

    /** Isolated save for each scenario. */
    @TempDir Path directory;
    /** Test command counter. */
    private int sequence;

    /**
     * Generates a unique inventory or gesture command.
     * @param op operation
     * @param item optional item ID
     * @return command
     */
    private Command order(String op, String item) {
        return new Command(op, "order-" + ++sequence, item, 0, 0);
    }

    /**
     * Creates a destination order.
     * @param x target X
     * @param y target Y
     * @return movement command
     */
    private Command move(double x, double y) {
        return new Command("move", "move-" + ++sequence, null, x, y);
    }

    /**
     * Extracts one actor from a recipient's data.
     * @param frame observer's view
     * @param name actor being inspected
     * @return visible state
     */
    private static Actor actor(Frame frame, String name) {
        return frame.actors().stream().filter(a -> name.equals(a.name())).findFirst().orElseThrow();
    }

    /**
     * Reads a world-space location from a network actor.
     * @param actor visible actor
     * @return world position
     */
    private static Point at(Actor actor) {
        return new Point(actor.x(), actor.y());
    }

    /**
     * Advances without using the wall clock.
     * @param zone simulation
     * @param steps number of steps to run
     */
    private static void ticks(Zone zone, int steps) {
        for (int i = 0; i < steps; i++) zone.tick();
    }

    /**
     * Advances time up to a bounded number of steps until an order completes.
     * @param zone world
     * @param who profile
     * @param request issued command
     * @return updated frame
     */
    private static Frame await(Zone zone, String who, Command request) {
        for (int i = 0; i < 600; i++) {
            Frame frame = zone.view(who);
            if (request.requestId().equals(frame.replyId())) return frame;
            zone.tick();
        }
        throw new AssertionError("Auftrag nicht abgeschlossen: " + request);
    }

    /**
     * Completes one pickup through the same command path as the clients.
     * @param zone world
     * @param id item to collect
     */
    private void take(Zone zone, String id) {
        Command request = order("take", id);
        zone.command("Robin", request);
        var frame = await(zone, "Robin", request);
        assertTrue(frame.inventory().contains(id), id + ": " + frame.notice());
        assertFalse(frame.ground().containsKey(id));
    }

    /**
     * Checks each item's unique location across ground, backpacks and public equipment.
     * @param zone world with both profiles connected
     */
    private static void verifyLocations(Zone zone) {
        Frame a = zone.view("Robin");
        Frame b = zone.view("Mira");
        assertEquals(a.ground(), b.ground());
        assertEquals(a.actors(), b.actors());
        Set<String> seen = new HashSet<>();
        for (var location : List.of(a.ground().keySet(), a.inventory(), b.inventory(),
                actor(a, "Robin").equipped(), actor(b, "Mira").equipped())) {
            for (String item : location) assertTrue(seen.add(item), "Doppelt: " + item);
        }
        assertEquals(zone.items().keySet(), seen);
        assertEquals(5, seen.size());
    }

    /** Route changes, gait previews, pause for gestures and rejected terrain. */
    @Test @Tag("JADV-07") @Tag("JADV-09") @Tag("JADV-10") @Tag("JADV-13")
    void movementHasOneAuthoritativeDestination() {
        try (Zone zone = new Zone(directory, 37)) {
            zone.join("Robin");
            zone.join("Mira");
            assertThrows(IllegalArgumentException.class, () -> zone.join("Robin"));
            assertThrows(IllegalArgumentException.class, () -> zone.join("Drache"));
            Point spawn = LevelDefinition.meadow(ItemSpawn.defaults()).starts().get("Robin");
            zone.command("Robin", order("walk", null));
            ticks(zone, 4);
            var view = zone.view("Mira");
            assertEquals("walk", actor(view, "Robin").action());
            assertEquals(spawn, at(actor(view, "Robin")));
            ticks(zone, 20);
            assertEquals("idle", actor(zone.view("Mira"), "Robin").action());
            zone.command("Robin", move(11, 10));
            zone.tick();
            var walking = actor(zone.view("Mira"), "Robin");
            assertEquals(.12, Navigation.distance(spawn, at(walking)), 1e-8);
            zone.command("Robin", order("run", null));
            zone.tick();
            var running = actor(zone.view("Mira"), "Robin");
            assertEquals("run", running.action());
            assertEquals(walking.target(), running.target());
            assertEquals(.24, Navigation.distance(at(walking), at(running)), 1e-8);
            for (String action : List.of("attack", "block")) {
                zone.command("Robin", order(action, null));
                ticks(zone, 10);
                var paused = actor(zone.view("Mira"), "Robin");
                assertEquals(action, paused.action());
                assertEquals(at(running), at(paused));
                assertEquals(running.target(), paused.target());
            }
            ticks(zone, 17);
            assertNotEquals(at(running), at(actor(zone.view("Mira"), "Robin")));
            zone.command("Robin", move(17.5, 20));
            ticks(zone, 65);
            var arrived = actor(zone.view("Mira"), "Robin");
            assertEquals(new Point(17.5, 20), at(arrived));
            assertEquals("idle", arrived.action());
            assertEquals("run", zone.view("Robin").gait());
            for (Point invalid : List.of(new Point(22.7, 10.3), new Point(0, 5),
                    new Point(Double.POSITIVE_INFINITY, 0), new Point(0, Double.NaN))) {
                zone.command("Robin", move(invalid.x(), invalid.y()));
                zone.tick();
                assertEquals("Ziel nicht erreichbar", zone.view("Robin").notice());
                assertEquals(at(arrived), at(actor(zone.view("Robin"), "Robin")));
            }
            assertTrue(zone.view("Robin").revision() > view.revision());
        }
    }

    /** The occupied destination is never forcibly cleared and a disconnected avatar stops. */
    @Test @Tag("JADV-07") @Tag("JADV-12") @Tag("JADV-17")
    void occupiedGoalAndRejoin() {
        try (Zone zone = new Zone(directory, 37)) {
            zone.join("Robin");
            zone.join("Mira");
            Point mira = LevelDefinition.meadow(ItemSpawn.defaults()).starts().get("Mira");
            zone.command("Robin", move(mira.x(), mira.y()));
            ticks(zone, 60);
            assertEquals("Weg blockiert", zone.view("Robin").notice());
            assertEquals(mira, at(actor(zone.view("Robin"), "Mira")));
            zone.command("Mira", move(21, 21));
            ticks(zone, 2);
            Point departed = at(actor(zone.view("Robin"), "Mira"));
            zone.leave("Mira");
            assertThrows(IllegalArgumentException.class, () -> zone.view("Mira"));
            zone.command("Robin", move(departed.x(), departed.y()));
            ticks(zone, 40);
            assertEquals(departed, at(actor(zone.view("Robin"), "Robin")));
            zone.join("Mira");
            var returned = actor(zone.view("Robin"), "Mira");
            assertEquals("idle", returned.action());
            assertNull(returned.target());
            assertTrue(Navigation.distance(departed, at(returned)) >= 2 * Game.PLAYER_RADIUS);
        }
    }

    /** Crossing trajectories remain separated even during flight and rapid changes of target. */
    @Test @Tag("JADV-11") @Tag("JADV-12")
    void allDragonPhasesAndContinuousCollisionSafety() {
        try (Zone zone = new Zone(directory, 1024)) {
            zone.join("Robin");
            zone.join("Mira");
            zone.command("Robin", order("run", null));
            zone.command("Mira", order("run", null));
            var random = new Random(114);
            var phases = new HashSet<String>();
            var directions = new HashSet<Integer>();
            var previous = zone.view("Robin").actors();
            var names = List.of("Robin", "Mira");
            int closeApproaches = 0;
            int landed = -1;
            for (int i = 0; i < 1600; i++) {
                if (i % 40 == 0) {
                    var dragon = previous.getLast();
                    zone.command(names.get((i / 40) % 2), move(dragon.x(), dragon.y()));
                    zone.command(names.get(1 - (i / 40) % 2), move(random.nextDouble(8,28), random.nextDouble(6,20)));
                }
                zone.tick();
                var current = zone.view("Robin").actors();
                assertEquals(current, zone.view("Mira").actors());
                var dragon = current.getLast();
                phases.add(dragon.action());
                directions.add((int) dragon.heading());
                if (previous.getLast().action().equals("fly") && !dragon.action().equals("fly")) landed = i;
                if (landed >= 0) {
                    int age = i - landed;
                    assertEquals(age < 8 ? "land" : "walk", dragon.action());
                    assertEquals(age < 8 ? age / 20.0 : 0, dragon.elapsed());
                    if (age == 8) landed = -1;
                }
                if (dragon.action().equals("fire")) {
                    assertNull(dragon.target());
                    assertEquals(at(previous.getLast()), at(dragon));
                }
                for (int a = 0; a < current.size(); a++) {
                    var now = current.get(a);
                    var old = previous.get(a);
                    double radius = a == 2 ? Game.DRAGON_RADIUS : Game.PLAYER_RADIUS;
                    assertTrue(new Navigation(Game.meadow(), radius, List.of()).canMove(at(old), at(now)));
                    for (int b = 0; b < a; b++) {
                        var other = current.get(b);
                        var before = previous.get(b);
                        assertTrue(Navigation.separated(old.x() - before.x(), old.y() - before.y(),
                                now.x() - other.x(), now.y() - other.y(), radius + Game.PLAYER_RADIUS));
                        if (a == 2 && Navigation.distance(at(now), at(other)) < 2) closeApproaches++;
                    }
                }
                previous = current;
            }
            assertEquals(Set.of("walk", "run", "fly", "land", "fire"), phases);
            assertTrue(directions.size() >= 10);
            assertTrue(closeApproaches > 0);
        }
    }

    /** Simultaneous pickup, duplicate delivery, privacy, rejected foreign equipment and cancellation. */
    @Test @Tag("JADV-07") @Tag("JADV-14") @Tag("JADV-15") @Tag("JADV-16")
    void onlyOnePlayerCanClaimTheSameShield() {
        try (Zone zone = new Zone(directory, 4)) {
            zone.join("Robin");
            zone.join("Mira");
            identify(zone.view("Robin"));
            Command sameId = order("take", shield);
            zone.command("Robin", sameId);
            zone.command("Mira", sameId);
            var a = await(zone, "Robin", sameId);
            var b = await(zone, "Mira", sameId);
            assertNotEquals(a.inventory().contains(shield), b.inventory().contains(shield));
            String loser = a.inventory().isEmpty() ? "Robin" : "Mira";
            String winner = loser.equals("Robin") ? "Mira" : "Robin";
            assertEquals("Bereits aufgenommen", zone.view(loser).notice());
            zone.command(loser, order("equip", shield));
            assertEquals("Gegenstand nicht verfügbar", zone.view(loser).notice());
            zone.command(winner, order("equip", shield));
            zone.command(winner, sameId);
            assertEquals("Schild aufgenommen", zone.view(winner).notice());
            assertEquals(Set.of(shield), actor(zone.view(loser), winner).equipped());
            zone.command(loser, order("take", greatsword));
            zone.command(loser, move(18, 19));
            ticks(zone, 200);
            assertTrue(zone.view(loser).ground().containsKey(greatsword));
            verifyLocations(zone);
        }
    }

    /** Exercises the approved full five-item sequence including replay after restart. */
    @Test @Tag("JADV-13") @Tag("JADV-14") @Tag("JADV-15") @Tag("JADV-16") @Tag("JADV-17")
    void equipmentIsAtomicAndSurvivesRestart() {
        Command equipBoth;
        Point saved;
        try (Zone zone = new Zone(directory, 42)) {
            zone.join("Robin");
            zone.join("Mira");
            zone.command("Robin", order("run", null));
            identify(zone.view("Robin"));
            equipBoth = order("equip", greatsword);
            for (String id : List.of(chest, legs, sword, greatsword, shield)) {
                take(zone, id);
                verifyLocations(zone);
            }
            assertTrue(zone.view("Mira").inventory().isEmpty());
            assertTrue(zone.view("Mira").ground().isEmpty());
            for (String id : List.of(chest, legs, sword, shield)) {
                zone.command("Robin", order("equip", id));
            }
            assertEquals(Set.of(greatsword), zone.view("Robin").inventory());
            zone.command("Robin", equipBoth);
            assertEquals(Set.of(shield, sword), zone.view("Robin").inventory());
            assertEquals(Set.of(chest, legs, greatsword), actor(zone.view("Mira"), "Robin").equipped());
            for (String op : List.of("attack", "block")) {
                zone.command("Robin", order(op, null));
                assertEquals(op, actor(zone.view("Mira"), "Robin").action());
                verifyLocations(zone);
            }
            zone.command("Robin", order("unequip", greatsword));
            assertEquals(Set.of(greatsword, shield, sword), zone.view("Robin").inventory());
            assertEquals(Set.of(chest, legs), actor(zone.view("Mira"), "Robin").equipped());
            for (String single : List.of(sword, shield)) {
                zone.command("Robin", order("equip", greatsword));
                zone.command("Robin", order("equip", single));
                assertEquals(Set.of(chest, legs, single), actor(zone.view("Mira"), "Robin").equipped());
                verifyLocations(zone);
            }
            zone.command("Robin", order("unequip", chest));
            saved = at(actor(zone.view("Mira"), "Robin"));
            zone.leave("Robin");
            zone.join("Robin");
            assertEquals(Set.of(shield, legs), actor(zone.view("Mira"), "Robin").equipped());
        }
        try (Zone zone = new Zone(directory, 0)) {
            zone.join("Robin");
            zone.join("Mira");
            zone.command("Robin", equipBoth);
            assertEquals("Zweihandschwert angelegt", zone.view("Robin").notice());
            assertEquals(Set.of(chest, greatsword, sword), zone.view("Robin").inventory());
            assertEquals(Set.of(shield, legs), actor(zone.view("Mira"), "Robin").equipped());
            assertEquals(saved, at(actor(zone.view("Robin"), "Robin")));
            verifyLocations(zone);
        }
    }

    /** A second server cannot open the same game and corrupt files do not become fresh worlds.
     * @throws IOException if a test file cannot be accessed
     */
    @Test @Tag("JADV-17") void saveIsExclusiveAndFailsClosed() throws IOException {
        try (Zone zone = new Zone(directory, 1)) {
            assertThrows(IllegalStateException.class, () -> new Zone(directory, 2));
            zone.join("Robin");
            identify(zone.view("Robin"));
            take(zone, sword);
            Path pending = Files.createDirectory(directory.resolve("drachenwiese.tmp"));
            zone.command("Robin", order("equip", sword));
            assertEquals("Speichern fehlgeschlagen", zone.view("Robin").notice());
            assertEquals(Set.of(sword), zone.view("Robin").inventory());
            assertTrue(actor(zone.view("Robin"), "Robin").equipped().isEmpty());
            Files.delete(pending);
        }
        Path save = directory.resolve("drachenwiese.json");
        Files.writeString(save, "invalid");
        assertThrows(UncheckedIOException.class, () -> new Zone(directory, 3));
        assertEquals("invalid", Files.readString(save));
    }
}
