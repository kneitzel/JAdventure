package org.jadv.client.meadow;

import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.simulation.facade.Zone;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.render.model.Dragon;
import org.jadv.client.session.Commands;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.Message;
import org.jadv.protocol.message.Welcome;
import org.jadv.protocol.terrain.MapData;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the shared display against disposable local worlds and inconsistent replacements. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class MeadowProjectionTest {
    /** Use a separate save per simulation. */
    @TempDir Path home;

    /** Construct a private test world without including the server resources in the game.
     * @param save temporary directory
     * @return open simulation with one shield near Robin
     */
    static Zone zone(Path save) {
        var map = new MapData(36, 26, List.of(new Obstacle("pond", 22, 10, 3)), List.of());
        var starts = Map.of("Robin", new Point(5, 6), "Mira", new Point(5, 9), "Drache", new Point(14, 15));
        var offers = Map.of("one", new ItemSpawn("shield", new Point(8, 6), null));
        return new Zone(save, 42, Clock.systemUTC(),
                new LevelDefinition("level", "Probe", "map", map, starts, offers, Map.of()));
    }

    /** Keep public target positions, actor ownership and animation timing through a join and a departure. */
    @Test @Tag("JADV-07") @Tag("JADV-11") void observations() {
        try (var zone = zone(home)) {
            zone.join("Robin");
            var adapter = new MeadowProjection("Robin", zone.welcome("Robin"));
            zone.tick();
            var initial = zone.view("Robin");
            var first = adapter.project(initial, null);
            assertEquals(0, first.base());
            assertEquals(0, actor(first, "Robin").observation());
            var dragon = actor(first, Game.ACCOUNT_DRAGON);
            assertTrue(Dragon.visible(dragon));
            assertNotNull(dragon.target());
            assertEquals(initial.actors().getLast().target(), dragon.target());
            zone.join("Mira");
            zone.command("Mira", Commands.action("run", null));
            zone.tick();
            var second = adapter.project(zone.view("Robin"), first);
            assertTrue(second.frame().revision() > first.frame().revision() + 1);
            assertEquals(first.sequence(), second.base());
            assertEquals(first.tick() + 1, second.tick());
            assertEquals(dragon.key(), actor(second, Game.ACCOUNT_DRAGON).key());
            var mira = actor(second, "Mira");
            assertTrue(mira.reference() > 0);
            assertNotEquals(dragon.key(), mira.key());
            assertSame(second, adapter.project(initial, second));
            assertSame(first.patch(), second.patch());
            zone.leave("Mira");
            zone.tick();
            zone.tick();
            var alone = adapter.project(zone.view("Robin"), second);
            assertEquals(second.tick() + 2, alone.tick());
            assertEquals(2, alone.frame().actors().size());
            zone.join("Mira");
            zone.tick();
            var together = adapter.project(zone.view("Robin"), alone);
            assertNotEquals(mira.key(), actor(together, "Mira").key());
            assertEquals(dragon.key(), actor(together, Game.ACCOUNT_DRAGON).key());
        }
    }

    /** Local JSON intentionally omits the account class field.
     * @throws java.io.IOException on a failed local protocol round trip */
    @Test void localJsonFrame() throws java.io.IOException {
        try (var zone = zone(home)) {
            zone.join("Robin");
            var greeting = new Message(zone.welcome("Robin"),null,null);
            var view = new Message(null,zone.view("Robin"),null);
            var welcome = Game.JSON.readValue(Game.JSON.writeValueAsString(greeting),Message.class).welcome();
            var decoded = Game.JSON.readValue(Game.JSON.writeValueAsString(view),Message.class).frame();
            var projected = new MeadowProjection("Robin",welcome).project(decoded,null);
            assertEquals("",actor(projected,"Robin").vocation());
        }
    }

    /** The shield is private in the bag, public while worn and retained through a restart. */
    @Test @Tag("JADV-14") @Tag("JADV-17") void possessions() {
        String shield;
        try (var zone = zone(home)) {
            zone.join("Robin");
            zone.join("Mira");
            var robin = new MeadowProjection("Robin", zone.welcome("Robin"));
            var mira = new MeadowProjection("Mira", zone.welcome("Mira"));
            shield = zone.view("Robin").types().entrySet().stream()
                    .filter(e -> e.getValue().equals("shield")).findFirst().orElseThrow().getKey();
            zone.command("Robin", Commands.action("take", shield));
            for (int i = 0; i < 300 && zone.view("Robin").inventory().isEmpty(); i++) zone.tick();
            var owner = robin.project(zone.view("Robin"), null);
            var witness = mira.project(zone.view("Mira"), null);
            assertEquals(Set.of(shield), owner.frame().inventory());
            assertFalse(witness.frame().types().containsKey(shield));
            assertTrue(witness.frame().inventory().isEmpty());
            assertEquals(0, actor(witness, "Mira").observation());
            zone.command("Robin", Commands.action("equip", shield));
            zone.tick();
            var worn = mira.project(zone.view("Mira"), witness);
            assertEquals(Set.of(shield), actor(worn, "Robin").equipped());
            assertEquals("shield", worn.frame().types().get(shield));
            assertTrue(worn.frame().inventory().isEmpty());
        }
        try (var zone = zone(home)) {
            zone.join("Robin");
            zone.tick();
            var view = new MeadowProjection("Robin", zone.welcome("Robin")).project(zone.view("Robin"), null);
            assertEquals(Set.of(shield), actor(view, "Robin").equipped());
            assertTrue(view.frame().inventory().isEmpty());
        }
    }

    /** Cover even small fixtures, leave the bridge intact and hide all padding beyond the map. */
    @Test @Tag("JADV-28") void terrain() {
        var map = new MapData(6, 2, List.of(new Obstacle("pine", .1, .1, .05),
                new Obstacle("stump", 1.5, .5, .4), new Obstacle("marker", 2.5, .5, .4),
                new Obstacle("rock", 3.5, .5, .4), new Obstacle("pond", 4.5, .5, .4)),
                List.of("ggggg=", "gw~=gg"));
        var patch = projection(map).project(sample(SELF, DRAGON), null).patch();
        assertEquals(6, patch.width());
        assertEquals(2, patch.height());
        assertTrue(patch.memory().isEmpty());
        assertEquals("fsm#~=?", patch.cells().substring(0, 7));
        assertEquals("gw~=gg?", patch.cells().substring(Patch.SIDE, Patch.SIDE + 7));
        assertEquals('?', patch.cells().charAt(Patch.SIDE * 2));
    }

    /** Selected human at a legal point. */
    private static final Actor SELF = new Actor("Mira", 1, 1, 0, "walk", .2, Set.of(), null);
    /** Landing with a public destination. */
    private static final Actor DRAGON = new Actor("Drache", 4, 1, 0, "land", .2, Set.of(), new Point(5, 1));

    /** Withhold incomplete snapshots and reject a malformed profile or duplicate location. */
    @Test @Tag("JADV-06") void invalid() {
        var map = new MapData(36, 26, List.of(), List.of());
        var adapter = projection(map);
        var wrong = new Welcome(Game.VERSION, Game.CONTENT, "Robin", "map", "level", "Probe",
                UUID.randomUUID(), map, Game.ITEM_TYPES);
        assertThrows(IllegalArgumentException.class, () -> new MeadowProjection("Mira", wrong));
        assertThrows(IllegalArgumentException.class, () -> adapter.project(sample(DRAGON), null));
        assertThrows(IllegalArgumentException.class, () -> adapter.project(sample(SELF, SELF, DRAGON), null));
        var broken = new Actor("Mira", Double.NaN, 1, 0, "idle", 0, Set.of(), null);
        assertThrows(IllegalArgumentException.class, () -> adapter.project(sample(broken, DRAGON), null));
        String id = UUID.randomUUID().toString();
        var twice = new Frame(1, List.of(SELF, DRAGON), Map.of(id, new Point(2, 1)), Map.of(id, "sword"),
                Set.of(id), "run", "", "");
        assertThrows(IllegalArgumentException.class, () -> adapter.project(twice, null));
    }

    /** Find a unique public label in the local demo.
     * @param play current scene
     * @param name displayed name
     * @return matching actor
     * @throws java.util.NoSuchElementException if missing
     */
    private static Actor actor(Play play, String name) {
        return play.frame().actors().stream().filter(a -> name.equals(a.name())).findFirst().orElseThrow();
    }

    /** Bind a synthetic level to Mira.
     * @param map public map
     * @return initial projection
     */
    private static MeadowProjection projection(MapData map) {
        return new MeadowProjection("Mira", new Welcome(Game.VERSION, Game.CONTENT, "Mira", "map", "level",
                "Probe", UUID.randomUUID(), map, Game.ITEM_TYPES));
    }

    /** Build an empty meadow with only the supplied actors.
     * @param actors local observations
     * @return complete snapshot
     */
    private static Frame sample(Actor... actors) {
        return new Frame(1, List.of(actors), Map.of(), Map.of(), Set.of(), "walk", "", "");
    }
}
