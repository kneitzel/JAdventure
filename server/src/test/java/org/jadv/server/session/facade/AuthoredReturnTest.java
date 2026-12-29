package org.jadv.server.session.facade;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.WorldContentStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ordinary authored wolf pursuit, fresh homeward projection and immediately available counterattack. */
@Tag("JADV-188")
@Tag("JADV-175")
final class AuthoredReturnTest {
    /** Open part of the bundled settlement road beyond the protected boundary. */
    private static final Point HOME = new Point(43.5, 62.5);
    /** Bait viewpoint visible from the wolf's original placement. */
    private static final Point OUTSIDE = new Point(35.5, 62.5);
    /** Genuine protected destination along the ordinary road. */
    private static final Point INSIDE = new Point(29.5, 62.5);
    /** Safe fixture vantage for an independent ordinary observer after return starts. */
    private static final Point WATCH = new Point(38.5, 64.5);

    /** Isolated checked world, database and accounts. */
    @TempDir
    Path directory;

    /** Follow a genuine last-target loss through cleanse, visible recovery and quiet retaliation.
     * @throws Exception if package setup, fixture insertion or the ordinary protocol exchange fails */
    @Test
    void returnsThroughTenToThirtyFiveThenRecoversAndRetaliates() throws Exception {
        try (var game = new Run(directory, checkedRoad(directory, false))) {
            var runner = game.enter("Lina");
            var witness = game.enter("Mara");
            var party = game.party(runner);
            assertEquals(party, game.party(witness));
            var level = game.sessions.getWorlds().authoredStartup().start("human", "mage");
            assertTrue(level.hasProtection());
            assertFalse(level.protectedAt(OUTSIDE));
            assertTrue(level.protectedAt(INSIDE));
            var original = wolf(party);
            assertEquals(HOME, original.home());
            var fixture = body(party);
            lure(game, runner, fixture);

            var pools = health(fixture);
            int untouched = pools.amount("Leben");
            game.attack(runner, game.observe(runner));
            game.turns(8);
            assertTrue(game.play(runner, null).notice().startsWith("Arkanimpuls · Trefferwert"));
            assertTrue(pools.amount("Leben") < untouched, "The abandoned pursuit must have a real damage contribution");

            pools.maximum("Leben", 100, false);
            set(pools, "Leben", 10_000, game.clock.millis());
            set(pools, "Mana", 1000, game.clock.millis());
            set(pools, "Ausdauer", 1000, game.clock.millis());
            var effects = prepareEffects(party, runner, fixture);
            assertEquals(Set.of("Frost", "Verteidigungsruf"), effects.names());
            assertEquals(1, effects.wounds.size());
            assertEquals(1, effects.wards.size());

            var rewards = game.sessions.belongings(runner.token, data("action", "loot"));
            crossProtection(game, runner, level);
            assertTrue(threat(fixture).isEmpty());
            assertTrue(effects.names().isEmpty());
            assertTrue(effects.wounds.isEmpty());
            assertTrue(effects.wards.isEmpty());
            assertEquals(10_000, pools.amount("Leben"));
            var returningPoint = wolf(party).position();
            assertTrue(distance(returningPoint, HOME) > 3);

            game.land(witness, WATCH);
            var returning = game.observe(witness);
            assertRecovery(returning, 10);
            assertTrue(returning.reference() > 0);
            assertEquals(3, returning.inspection().level());
            assertEquals(0, returning.correctionEpoch());
            assertEquals("Ziel nicht freigegeben", game.attack(witness, returning).notice());

            game.turns(20);
            var advancing = game.observe(witness);
            assertRecovery(advancing, 35);
            assertEquals(returning.key(), advancing.key());
            assertEquals(returning.reference(), advancing.reference());
            assertEquals(35_000, pools.amount("Leben"));
            assertTrue(distance(wolf(party).position(), HOME) < distance(returningPoint, HOME));
            assertTrue(threat(fixture).isEmpty());

            for (int step = 0; step < 120 && game.observe(witness).returning(); step++) game.turns(1);
            var home = game.observe(witness);
            assertFalse(home.returning());
            assertEquals(HOME, wolf(party).position());
            assertEquals(original.incarnation(), wolf(party).incarnation());
            assertEquals(returning.key(), home.key());
            assertTrue(home.harmfulTarget());
            assertEquals(100, home.inspection().lifePercent());
            assertEquals(pools.maximum("Leben"), pools.amount("Leben"));
            assertEquals(pools.maximum("Mana"), pools.amount("Mana"));
            assertEquals(pools.maximum("Ausdauer"), pools.amount("Ausdauer"));
            assertTrue(party.corrections().isEmpty(), "Successful homeward movement is not a blockage");

            var after = game.sessions.belongings(runner.token, data("action", "loot"));
            assertEquals(rows(rewards, "items"), rows(after, "items"));
            assertEquals(rows(rewards, "history"), rows(after, "history"));
            assertEquals(text(rewards, "level"), text(after, "level"));
            game.turns(20);
            assertTrue(threat(fixture).isEmpty(), "Proactive combat during the home recovery rest");
            game.attack(witness, game.observe(witness));
            game.turns(8);
            assertTrue(game.play(witness, null).notice().startsWith("Arkanimpuls · Trefferwert"));
            assertFalse(threat(fixture).isEmpty(), "A released attack should end the passive rest immediately");
            System.out.println("AUTHORED_RETURN life=10/35/100 cleared=poison/slow/bonus/shield protected-ref=stable quiet=60 interrupted-reward=none");
        }
    }

    /** A real on-road obstruction requires twenty active failed movement steps before one direct correction.
     * @throws Exception if the checked package, current correction pose or diagnostic entry cannot be read */
    @Test
    void correctsOnlyAfterTwentyActualFailedHomewardSteps() throws Exception {
        try (var game = new Run(directory, checkedRoad(directory, true))) {
            var runner = game.enter("Lina");
            var blocker = game.enter("Mara");
            var party = game.party(runner);
            var fixture = body(party);
            var level = game.sessions.getWorlds().authoredStartup().start("human", "mage");
            lure(game, runner, fixture);
            crossProtection(game, runner, level);
            var obstructed = wolf(party);
            var position = obstructed.position();
            game.land(blocker, new Point(position.x() + obstructed.footprint() + Game.PLAYER_RADIUS + .01, position.y()));
            var initial = game.observe(blocker);
            assertTrue(initial.returning());
            assertEquals(0, initial.correctionEpoch());

            for (int step = 1; step < 20; step++) {
                game.turns(1);
                var still = game.observe(blocker);
                assertEquals(position, wolf(party).position(), "homeward step " + step);
                assertEquals(0, still.correctionEpoch());
                assertTrue(party.corrections().isEmpty());
            }
            game.turns(1);
            assertEquals(HOME, wolf(party).position());
            var corrected = game.observe(blocker);
            assertFalse(corrected.returning());
            assertEquals(1, corrected.correctionEpoch());
            assertEquals(initial.key(), corrected.key());
            assertEquals(initial.reference(), corrected.reference());
            assertTrue(Set.of("idle", "run", "walk").contains(corrected.action()));
            assertEquals(obstructed.incarnation(), wolf(party).incarnation());
            assertEquals(1, party.corrections().size());
            var row = party.corrections().getFirst();
            assertEquals((int) Math.floor(position.x()), row.x());
            assertEquals((int) Math.floor(position.y()), row.y());
            assertEquals("return", row.movement());
            assertEquals("corrected", row.outcome());
            assertEquals(1, row.count());
            assertEquals(1, row.actors());

            var inspect = data("action", "inspect", "offset", 0, "correctionsOffset", 0);
            assertThrows(IllegalArgumentException.class, () -> game.sessions.wizard(blocker.token, inspect));
            var wizard = game.enter("Agnes", true);
            assertEquals(party, game.party(wizard));
            assertThrows(IllegalArgumentException.class, () -> game.sessions.wizard(wizard.token, inspect));
            game.sessions.wizard(wizard.token, data("action", "enable"));
            var overview = game.sessions.wizard(wizard.token, inspect);
            var packet = AccountPacket.command(1, "wizard", "", "", "", "").special(overview);
            var report = AccountPacket.decode(packet.encode(), true).special();
            assertEquals(1, index(report, "correctionsTotal"));
            var cell = rows(report, "corrections").getFirst();
            assertEquals(row.x(), index(cell, "x"));
            assertEquals(row.y(), index(cell, "y"));
            assertEquals(row.movement(), text(cell, "movement"));
            assertEquals("corrected", text(cell, "outcome"));
            assertEquals(1, index(cell, "count"));
            assertEquals(1, index(cell, "actors"));
            assertFalse(cell.containsFields("key"));
            System.out.printf("AUTHORED_BLOCK firstCorrection=20 epoch=%d activity=%s cell=%d/%d count=%d%n",
                    corrected.correctionEpoch(), row.movement(), row.x(), row.y(), row.count());
        }
    }

    /** Put the isolated wolf into a real chase without altering its state or location.
     * @param game running authored fixture
     * @param runner ordinary player who will first be seen
     * @param fixture reference for reading the exact animal's enemies
     * @throws ReflectiveOperationException if test-only threat inspection fails */
    private static void lure(Run game, Player runner, Object fixture) throws ReflectiveOperationException {
        var party = game.party(runner);
        game.clock.advance(5000);
        game.land(runner, OUTSIDE);
        game.turns(59);
        assertTrue(threat(fixture).isEmpty(), "Proactive acquisition before the three-second arrival rest");
        game.turns(1);
        assertFalse(threat(fixture).isEmpty());
        for (int step = 0; step < 70 && distance(wolf(party).position(), HOME) < 4.8; step++) {
            game.turns(1);
        }
        assertTrue(distance(wolf(party).position(), HOME) >= 4.8, wolf(party).position().toString());
    }

    /** End the real pursuit by walking normally into the configured settlement.
     * @param game running authored fixture
     * @param runner ordinary player leaving the pursuit
     * @param level configured settlement protection
     * @throws IOException if the ordinary movement response cannot be decoded */
    private static void crossProtection(Run game, Player runner, AuthoredStartup.Level level) throws IOException {
        var party = game.party(runner);
        game.play(runner, new Command("move", UUID.randomUUID().toString(), "", INSIDE.x(), INSIDE.y()));
        for (int step = 0; step < 80 && !level.protectedAt(party.point(runner.hero.id())); step++) game.turns(1);
        assertTrue(level.protectedAt(party.point(runner.hero.id())));
    }

    /** @param actor ordinary visible observation of the original specimen
     * @param percent expected whole life and recovery value */
    private static void assertRecovery(Actor actor, int percent) {
        assertTrue(actor.returning());
        assertFalse(actor.harmfulTarget());
        assertEquals(percent, actor.recovery().lifePercent());
        assertNotNull(actor.inspection());
        assertEquals(percent, actor.inspection().lifePercent());
    }

    /** Arrange one existing approved wolf along the unchanged protected road of the bundled world.
     * @param directory isolated source fixture and destination
     * @param narrow whether to use the one-cell blocked-movement lane
     * @return ordinary checked package with the controlled wolf placement
     * @throws IOException if the owned local sample or derived package cannot be read */
    private static ContentPackage.Snapshot checkedRoad(Path directory, boolean narrow) throws IOException {
        var bundled = Path.of("..", "content", "JAdventure");
        var project = directory.resolve("project");
        try (var paths = Files.walk(bundled)) {
            for (var file : paths.filter(Files::isRegularFile).filter(path -> path.toString().endsWith(".json")
                    || path.toString().endsWith(".glb")).toList()) {
                var target = project.resolve(bundled.relativize(file));
                Files.createDirectories(target.getParent());
                Files.copy(file, target);
            }
        }
        var mapper = new ObjectMapper();
        var level = project.resolve("Levels/Humans/StartingVillage.json");
        var root = (ObjectNode) mapper.readTree(level.toFile());
        root.put("revision", root.path("revision").asInt() + 1);
        var wolf = root.putArray("areas").addObject().put("key", "ReturnWolf").put("npc", "npc:Settlements/Wolf")
                .put("radius", .6).put("count", 1).put("spacing", 1).put("confined", false);
        wolf.putArray("center").add(HOME.x()).add(HOME.y());
        wolf.putArray("levels").add(3);
        wolf.putObject("respawn").put("seconds", 300).put("dynamic", false);
        wolf.putObject("overrides").put("radius", 8.25).put("roam", 0);
        mapper.writerWithDefaultPrettyPrinter().writeValue(level.toFile(), root);
        if (narrow) narrowRoad(project, mapper);
        var output = directory.resolve("bundle");
        ContentPackage.export(project, output, null, Set.of(), Map.of());
        return ContentPackage.snapshot(output, Map.of());
    }

    /** Build a one-metre lane joined to the original protected road.
     * @param project disposable authoring checkout
     * @param mapper JSON serializer for the original authoring format
     * @throws IOException when the fixture chunk or test surface cannot be written */
    private static void narrowRoad(Path project, ObjectMapper mapper) throws IOException {
        var barrier = mapper.createObjectNode().put("format", 1).put("revision", 1)
                .put("id", "7ee21cc1-bdc4-4f20-a930-b963ad9faee2").put("walkable", false)
                .put("speedFactor", 1).put("blocksVision", false).put("noise", 1).put("surface", "ROCK");
        mapper.writerWithDefaultPrettyPrinter().writeValue(project.resolve("Terrain/ReturnBarrier.json").toFile(), barrier);
        for (int chunkX = 0; chunkX <= 1; chunkX++) {
            var path = project.resolve("Chunks/Humans/StartingVillage/" + chunkX + "-1.json");
            var chunk = (ObjectNode) mapper.readTree(path.toFile());
            var cells = (com.fasterxml.jackson.databind.node.ArrayNode) chunk.path("terrain");
            for (int x = Math.max(31, chunkX * 32); x <= Math.min(48, (chunkX + 1) * 32 - 1); x++) {
                for (int y : new int[]{61, 63}) {
                    cells.set((y - 32) * 32 + x - chunkX * 32, mapper.getNodeFactory().textNode("terrain:ReturnBarrier"));
                }
            }
            chunk.put("revision", chunk.path("revision").asInt() + 1);
            mapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), chunk);
        }
    }

    /** Supply exact approved runtime effect states independently of the player's learned techniques.
     * @param party owning authoritative test simulation
     * @param runner source of the already applied poison
     * @param wolf controlled gameplay recipient
     * @return live effect containers for the immediate cleanse assertion
     * @throws ReflectiveOperationException if test-only access to the exact fixture fails */
    private static Effects prepareEffects(Party party, Player runner, Object wolf) throws ReflectiveOperationException {
        var recipient = (de.jadventure.world.encounter.Npc) wolf;
        var training = recipient.getTraining();
        training.begin("Frost", party.step(), 1000);
        training.begin("Verteidigungsruf", party.step(), 1000);

        var user = ((Map<?, ?>) field(Party.class, "walkers").get(party)).get(runner.hero.id());
        var poison = Party.class.getDeclaredMethod("wound", user.getClass(), Class.forName("de.jadventure.world.encounter.Npc"),
                String.class, long.class, int.class, int.class);
        poison.setAccessible(true);
        poison.invoke(party, user, wolf, "poison", 70_000L, 3, 300);
        var wounds = (List<?>) field(Party.class, "wounds").get(party);

        var wards = recipient.getWards();
        wards.add(new de.jadventure.world.combat.Settlement.Ward(recipient, 2, party.step() + 1000, Set.of(), 20));
        return new Effects(training, wounds, wards);
    }

    /** @param party single-wolf public fixture
     * @return authoritative summary of the original authored specimen */
    private static Population.Resident wolf(Party party) {
        return party.inhabitants().stream().filter(npc -> npc.placement().equals("ReturnWolf")).findFirst().orElseThrow();
    }

    /** @param party single-wolf public fixture
     * @return concrete resident for exact test-only health and status inputs
     * @throws ReflectiveOperationException if the fixture body cannot be inspected */
    private static Object body(Party party) throws ReflectiveOperationException {
        for (var body : (List<?>) field(Party.class, "residents").get(party)) {
            var status = body.getClass().getDeclaredMethod("snapshot");
            status.setAccessible(true);
            if (((Population.Resident) status.invoke(body)).incarnation().equals(wolf(party).incarnation())) return body;
        }
        throw new AssertionError("Missing controlled wolf");
    }

    /** @param wolf exact fixture specimen
     * @return the active opponent entries for this specimen
     * @throws ReflectiveOperationException if test-only threat inspection fails */
    private static Map<?, ?> threat(Object wolf) throws ReflectiveOperationException {
        var list = field(Class.forName("de.jadventure.world.encounter.Npc"), "threat").get(wolf);
        return (Map<?, ?>) field(list.getClass(), "enemies").get(list);
    }

    /** @param wolf exact fixture specimen
     * @return the actual owned resource pools
     * @throws ReflectiveOperationException if test-only access fails */
    private static Abilities health(Object wolf) throws ReflectiveOperationException {
        return (Abilities) field(Class.forName("de.jadventure.world.combat.Body"), "book").get(wolf);
    }

    /** @param pools authoritative test resource pools
     * @param key exact resource name
     * @param amount amount in thousandths
     * @param now shared wall time */
    private static void set(Abilities pools, String key, int amount, long now) {
        pools.adjust(key, amount - pools.amount(key), now);
    }

    /** @param owner declaring runtime class
     * @param name test fixture member
     * @return the requested test-only field
     * @throws ReflectiveOperationException if the fixture access must be updated */
    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        var result = owner.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    /** @param first starting coordinate
     * @param second ending coordinate
     * @return exact horizontal distance in metres */
    private static double distance(Point first, Point second) {
        return Math.hypot(first.x() - second.x(), first.y() - second.y());
    }

    /** @param training current transient effects
     * @param wounds authority's live damage-over-time entries
     * @param wards affected wolf's temporary shields */
    private record Effects(de.jadventure.world.profession.Training training, List<?> wounds, List<?> wards) {
        /** @return current timed effects */
        Set<String> names() {
            var names = new java.util.HashSet<String>();
            training.effects((key, end) -> names.add(key));
            return names;
        }
    }

    /** @param hero verified ordinary character
     * @param token authenticated ordinary session key */
    private record Player(Hero hero, String token) {}

    /** Runs the checked authored package through authenticated ordinary play at explicit step boundaries. */
    private static final class Run implements AutoCloseable {
        /** Isolated durable data for the exact authored world. */
        private final Database database;
        /** Ordinary players and their recognised account data. */
        private final Accounts accounts;
        /** Real account endpoints and serial simulation ownership. */
        private final Sessions sessions;
        /** Installed world time for normal arrival gates and effects. */
        private final VisitClock clock = new VisitClock(600000);

        /** @param directory disposable server state directory
         * @param snapshot checked local package
         * @throws Exception if the runtime cannot migrate or activate the package */
        private Run(Path directory, ContentPackage.Snapshot snapshot) throws Exception {
            database = new Database(Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                    "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", directory.resolve("world").toString()));
            database.migrate();
            boolean inserted = database.transaction(connection -> WorldContentStore.initialize(connection, snapshot));
            assertTrue(inserted);
            accounts = new Accounts(database);
            sessions = new Sessions(accounts, clock);
            sessions.getWorlds().populationSeed(753173L);
            sessions.getWorlds().restartAuthored();
            sessions.getWorlds().start(null);
        }

        /** @param name unique visible fixture character
         * @return authenticated genuine ordinary visitor with the issued wand */
        private Player enter(String name) { return enter(name, false); }

        /** @param name unique visible fixture character
         * @param wizard whether the separate diagnostics account can enable inspection
         * @return ordinary admitted visitor or the independently authorised diagnostics visitor */
        private Player enter(String name, boolean wizard) {
            String password = Passwords.token();
            String login = "return-" + name.toLowerCase(java.util.Locale.ROOT);
            accounts.create(login, password, false, false, wizard);
            String token = sessions.login(login, password, false).token();
            var hero = sessions.roster(token, "create", Roster.command(name, "human", null)
                    .choose("mage")).heroes().getFirst();
            assertEquals(hero.id(), sessions.roster(token, "enter", Roster.command("", "", hero.id())).selected());
            assertEquals(wizard, sessions.privileged(token));
            return new Player(hero, token);
        }

        /** @param player real admitted visitor
         * @return current activated level */
        private Party party(Player player) { return sessions.getWorlds().party(player.hero.id()); }

        /** @param player ordinary owner of the action or view
         * @param command ordinary intent, or null for a full read
         * @return the player's own wire-delivered projection
         * @throws IOException if the normal message cannot be reconstructed */
        private Frame play(Player player, Command command) throws IOException {
            var request = AccountPacket.command(1, command == null ? "frame" : "play", "", "", "", "")
                    .withPlay(Play.request(command, 0));
            var answer = sessions.play(player.token, request, new Updates());
            var frame = new Updates().apply(AccountPacket.decode(request.withPlay(answer).encode(), true).play());
            assertNotNull(frame);
            return frame;
        }

        /** @param player ordinary observer
         * @return personally observed current wolf row
         * @throws IOException if the normal message cannot be reconstructed */
        private Actor observe(Player player) throws IOException {
            return play(player, null).actors().stream().filter(actor -> actor.animal() == AnimalAppearance.WOLF)
                    .findFirst().orElseThrow();
        }

        /** @param player ordinary action requester
         * @param actor currently selected ordinary observation
         * @return private frame following the standard wand request
         * @throws IOException if the normal message cannot be reconstructed */
        private Frame attack(Player player, Actor actor) throws IOException {
            return play(player, new Command("once", UUID.randomUUID().toString(), Long.toString(actor.reference()), 0, 0));
        }

        /** @param player ordinary visitor being positioned for the fixture
         * @param point fixed checked viewpoint */
        private void land(Player player, Point point) {
            party(player).intervene("teleport", player.hero.id().toString(), point, "", change -> {});
        }

        /** @param count number of shared simulation turns */
        private void turns(int count) {
            for (int step = 0; step < count; step++) sessions.tick();
        }

        @Override public void close() {
            try {
                sessions.stop();
            } finally {
                database.release();
            }
        }
    }
}
