package org.jadv.server.session.facade;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;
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
import org.jadv.server.BundledWorldFixture;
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
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ordinary authored animal combat, witnessed through authenticated play and independent fixture observations. */
@Tag("JADV-175")
@Tag("JADV-197")
@Tag("JADV-193")
final class AuthoredAnimalCombatTest {
    /** Each H2 run gets a checked package and a fresh authority ledger. */
    @TempDir
    Path directory;

    /** Inspection and an interrupted windup leave passive bodies alone. A defended release starts one pursuit.
     * @throws Exception when package, account, fixture or private view setup fails */
    @Test
    void passiveHareAndRatRespondOnlyToReleasedDefendedAttacks() throws Exception {
        var sample = BundledWorldFixture.snapshot(directory.resolve("bundle"));
        try (var game = new Run(directory, sample)) {
            var a = game.enter("Adara");
            var b = game.enter("Berta");
            var party = game.party(a);
            assertEquals(party, game.party(b));
            fixtureRolls(party);
            var hare = game.find(a, AnimalAppearance.HARE, null);
            var rat = game.find(b, AnimalAppearance.RAT, null);
            dodge(body(party, hare.resident.incarnation()));
            dodge(body(party, rat.resident.incarnation()));
            for (var pair : List.of(new Pair(a, hare), new Pair(b, rat))) {
                var visit = pair.player;
                var target = pair.target;
                assertEquals(0, target.actor.attitude());
                var preview = game.sessions.belongings(visit.token, data("action", "battle", "reference",
                        Long.toString(target.actor.reference())));
                assertEquals(Long.toString(target.actor.reference()), text(preview, "reference"));
                assertTrue(text(preview, "target").contains("Bedrohung 0"));
                assertEquals(Set.of(), enemies(body(party, target.resident.incarnation())));
                var windup = game.intent(visit, "once", Long.toString(target.actor.reference()));
                assertEquals("attack", self(windup).action());
            }
            game.turns(3);
            for (var pair : List.of(new Pair(a, hare), new Pair(b, rat))) {
                assertEquals(Set.of(), enemies(body(party, pair.target.resident.incarnation())));
                game.intent(pair.player, "stop", "");
            }
            game.turns(45);
            assertEquals(hare.resident.life(), resident(party, hare.resident.incarnation()).life());
            assertEquals(rat.resident.life(), resident(party, rat.resident.incarnation()).life());
            assertEquals(Set.of(), enemies(body(party, hare.resident.incarnation())));
            assertEquals(Set.of(), enemies(body(party, rat.resident.incarnation())));
            assertEquals(40, arrows(game.frame(a)));
            assertEquals(40, arrows(game.frame(b)));

            var releasedHare = game.find(a, AnimalAppearance.HARE, hare.resident.incarnation());
            var releasedRat = game.find(b, AnimalAppearance.RAT, rat.resident.incarnation());
            game.intent(a, "once", Long.toString(releasedHare.actor.reference()));
            game.intent(b, "once", Long.toString(releasedRat.actor.reference()));
            game.turns(12);
            for (var pair : List.of(new Pair(a, releasedHare), new Pair(b, releasedRat))) {
                var target = pair.target.resident;
                var after = game.frame(pair.player);
                assertEquals("Bogenschuss · Trefferwert 0", after.notice());
                assertEquals(39, arrows(after));
                var hostile = after.actors().stream().filter(row -> row.key().equals(pair.target.actor.key()))
                        .findFirst().orElseThrow();
                assertEquals(-1, hostile.attitude());
                assertEquals(target.life(), resident(party, target.incarnation()).life());
                assertEquals(Set.of(pair.player.hero.id()), enemies(body(party, target.incarnation())));
                assertTrue(party.inhabitants().stream().filter(npc -> npc.species().equals(target.species())
                        && !npc.incarnation().equals(target.incarnation())).allMatch(npc -> peaceful(party, npc)));
            }

            var hareContact = false;
            var ratContact = false;
            for (int step = 0; step < 70 && !(hareContact && ratContact); step++) {
                game.turns(1);
                hareContact |= inReach(party, a, hare.resident);
                ratContact |= inReach(party, b, rat.resident);
            }
            assertTrue(hareContact, "The attacked hare should approach its ordinary melee reach");
            assertTrue(ratContact, "The attacked rat should approach its own ordinary melee reach");
            assertEquals(Set.of(a.hero.id()), enemies(body(party, hare.resident.incarnation())));
            assertEquals(Set.of(b.hero.id()), enemies(body(party, rat.resident.incarnation())));
            System.out.println("AUTHORED_PASSIVE same-turn defended releases=2 arrows=39/39 independent melee contacts=2");
        }
    }

    /** Nearby packs recruit finite allies at acquisition and preserve a separate opponent across a settlement crossing.
     * @throws Exception when the checked geography, accounts or simulation probe fails */
    @Test
    void recruitsOneWolfAndTwoAlphaHelpersWithoutRelayingAcrossThePack() throws Exception {
        try (var game = new Run(directory, pack(directory))) {
            var nearer = game.enter("Cora");
            var farther = game.enter("Dara");
            var party = game.party(nearer);
            assertEquals(party, game.party(farther));
            game.turns(game.sessions.getWorlds().authoredStartup().homeRecovery().restSteps());
            game.land(nearer, new Point(38.5, 62.5));
            game.land(farther, new Point(73.5, 62.5));
            game.clock.advance(5000);
            game.turns(2);

            assertEquals(Set.of(nearer.hero.id()), enemies(named(party, "WolfLead")));
            assertEquals(Set.of(farther.hero.id()), enemies(named(party, "AlphaLead")));
            assertEquals(1L, allies(party, nearer, "WolfFirst", "WolfSecond"));
            assertEquals(2L, allies(party, farther, "AlphaFirst", "AlphaSecond", "AlphaThird"));
            assertEquals(Set.of(), enemies(named(party, "WolfChain")));
            assertEquals(Set.of(), enemies(named(party, "AlphaChain")));
            assertTrue(game.frame(nearer).actors().stream().anyMatch(row -> row.animal() == AnimalAppearance.WOLF
                    && row.attitude() < 0 && row.harmfulTarget()));
            assertTrue(game.frame(farther).actors().stream().anyMatch(row -> row.animal() == AnimalAppearance.ALPHA
                    && row.attitude() < 0 && row.harmfulTarget()));

            game.execute(nearer, new Command("move", UUID.randomUUID().toString(), "", 29.5, 62.5));
            var level = game.sessions.getWorlds().authoredStartup().start(nearer.hero.race(), nearer.hero.vocation());
            for (int i = 0; i < 80 && !level.protectedAt(party.point(nearer.hero.id())); i++) {
                game.turns(1);
                outsideProtection(party, level);
                assertTrue(allies(party, nearer, "WolfFirst", "WolfSecond") <= 1);
            }
            assertTrue(level.protectedAt(party.point(nearer.hero.id())));
            int protectedLife = party.abilities(nearer.hero.id()).amount("Leben");
            for (int i = 0; i < 24; i++) {
                game.turns(1);
                outsideProtection(party, level);
                assertTrue(party.abilities(nearer.hero.id()).amount("Leben") >= protectedLife);
            }
            assertEquals(Set.of(), enemies(named(party, "WolfLead")));
            assertEquals(Set.of(farther.hero.id()), enemies(named(party, "AlphaLead")));
            assertEquals(2L, allies(party, farther, "AlphaFirst", "AlphaSecond", "AlphaThird"));
            assertEquals(Set.of(), enemies(named(party, "WolfChain")));
            assertEquals(Set.of(), enemies(named(party, "AlphaChain")));
            System.out.println("AUTHORED_PACK wolf=1 alpha=2 relay=0 protected-crossing=1 independent-target=1");
        }
    }

    /** Arrange known approved animal templates around the bundled protected road, with both over-cap and chain-only candidates.
     * @param directory isolated project fixture root
     * @return checked package derived from the bundled world
     * @throws IOException if original content or the constructed fixture fails package validation */
    private static ContentPackage.Snapshot pack(Path directory) throws IOException {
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
        var definition = (ObjectNode) mapper.readTree(level.toFile());
        definition.put("revision", definition.path("revision").asInt() + 1);
        var areas = definition.putArray("areas");
        for (var home : List.of(
                new Home("WolfLead", "Wolf", 42.5, 62.5, 5),
                new Home("WolfFirst", "Wolf", 46.5, 62.5, 2),
                new Home("WolfSecond", "Wolf", 44.5, 65.5, 2),
                new Home("WolfChain", "Wolf", 49.5, 65.5, 2),
                new Home("AlphaLead", "Alpha", 77.5, 62.5, 5),
                new Home("AlphaFirst", "Wolf", 81.5, 62.5, 2),
                new Home("AlphaSecond", "Wolf", 79.5, 65.5, 2),
                new Home("AlphaThird", "Wolf", 80.5, 59.5, 2),
                new Home("AlphaChain", "Wolf", 84.5, 65.5, 2))) {
            var entry = areas.addObject().put("key", home.key).put("npc", "npc:Settlements/" + home.npc)
                    .put("radius", .6).put("count", 1).put("spacing", 1).put("confined", false);
            entry.putArray("center").add(home.x).add(home.y);
            entry.putArray("levels").add(home.npc.equals("Alpha") ? 5 : 3);
            entry.putObject("respawn").put("seconds", 300).put("dynamic", false);
            entry.putObject("overrides").put("radius", home.proximity).put("roam", 0);
        }
        mapper.writerWithDefaultPrettyPrinter().writeValue(level.toFile(), definition);
        var output = directory.resolve("bundle");
        ContentPackage.export(project, output, null, Set.of(), Map.of());
        return ContentPackage.snapshot(output, Map.of());
    }

    /** @param party actual public level
     * @param user ordinary possible target
     * @param names eligible helper placement names
     * @return exact number of independently informed candidates
     * @throws ReflectiveOperationException if test-only threat inspection fails */
    private static long allies(Party party, Player user, String... names) throws ReflectiveOperationException {
        long count = 0;
        for (var name : names) if (enemies(named(party, name)).contains(user.hero.id())) count++;
        return count;
    }

    /** @param party actual public level
     * @param level configured settlement protection
     * @throws AssertionError if the footprint of any hostile pack body touches protection */
    private static void outsideProtection(Party party, AuthoredStartup.Level level) {
        for (var npc : party.inhabitants()) if (!npc.protectedBody()) {
            assertFalse(level.protectedSegment(npc.position(), npc.position(), npc.footprint()),
                    npc.placement() + " entered " + npc.position());
        }
    }

    /** @param party actual public level
     * @param player pursued ordinary observer
     * @param initial originally affected specimen
     * @return whether the specimen moved toward and reached its own close contact distance */
    private static boolean inReach(Party party, Player player, Population.Resident initial) {
        var current = resident(party, initial.incarnation()).position();
        var viewer = party.point(player.hero.id());
        return Math.hypot(current.x() - viewer.x(), current.y() - viewer.y()) <= 2
                && Math.hypot(current.x() - initial.position().x(), current.y() - initial.position().y()) > 1;
    }

    /** @param party actual public level
     * @param row read-only authored placement
     * @return true when it has no current opponents */
    private static boolean peaceful(Party party, Population.Resident row) {
        try {
            return enemies(body(party, row.incarnation())).isEmpty();
        } catch (ReflectiveOperationException changed) {
            throw new IllegalStateException("Cannot inspect the isolated fixture", changed);
        }
    }

    /** @param party owning simulation
     * @param placement controlled stable authoring key
     * @return fixture body for the named exact placement
     * @throws ReflectiveOperationException when the fixture no longer exposes the bodies */
    private static Object named(Party party, String placement) throws ReflectiveOperationException {
        var row = party.inhabitants().stream().filter(npc -> npc.placement().equals(placement)).findFirst().orElseThrow();
        return body(party, row.incarnation());
    }

    /** @param party owning simulation
     * @param incarnation exact creature
     * @return the corresponding read-only level resident status */
    private static Population.Resident resident(Party party, UUID incarnation) {
        return party.inhabitants().stream().filter(npc -> npc.incarnation().equals(incarnation)).findFirst().orElseThrow();
    }

    /** @param party owning simulation
     * @param incarnation exact creature
     * @return the single fixture body with the matching resident incarnation
     * @throws ReflectiveOperationException if test-only access fails */
    private static Object body(Party party, UUID incarnation) throws ReflectiveOperationException {
        var population = party.inhabitants();
        var bodies = (List<?>) field(Party.class, "residents").get(party);
        assertEquals(population.size(), bodies.size());
        for (var body : bodies) {
            var status = body.getClass().getDeclaredMethod("snapshot");
            status.setAccessible(true);
            if (((Population.Resident) status.invoke(body)).incarnation().equals(incarnation)) return body;
        }
        throw new AssertionError("Missing fixture manifestation " + incarnation);
    }

    /** @param npc controlled fixture body
     * @return exact player UUIDs in this one NPC's actual threat list
     * @throws ReflectiveOperationException if test-only access fails */
    private static Set<UUID> enemies(Object npc) throws ReflectiveOperationException {
        var threat = field(Class.forName("de.jadventure.world.encounter.Npc"), "threat").get(npc);
        var map = (Map<?, ?>) field(threat.getClass(), "enemies").get(threat);
        var hero = field(Class.forName("de.jadventure.world.combat.Body"), "hero");
        var opponents = new HashSet<UUID>();
        for (var enemy : map.keySet()) {
            var id = (UUID) hero.get(enemy);
            if (id != null) opponents.add(id);
        }
        return Set.copyOf(opponents);
    }

    /** @param npc fixture body that must cleanly dodge an ordinary shot
     * @throws ReflectiveOperationException if its ordinary defence table is inaccessible */
    private static void dodge(Object npc) throws ReflectiveOperationException {
        var chances = Class.forName("de.jadventure.world.combat.model.Damage$Chances");
        var table = chances.getDeclaredConstructor(int.class, int.class, int.class);
        table.setAccessible(true);
        var defence = field(Class.forName("de.jadventure.world.combat.Body"), "defence");
        var construct = defence.getType().getDeclaredConstructor(chances, int.class, int.class, int.class,
                Set.class, List.class, int.class, int.class);
        construct.setAccessible(true);
        defence.set(npc, construct.newInstance(table.newInstance(6000, 0, 0), 0, 0, 0, Set.of(), List.of(), 0, 0));
    }

    /** @param party isolated combat authority whose defence draws must be repeatable
     * @throws ReflectiveOperationException if the existing test-only draw hook is inaccessible */
    private static void fixtureRolls(Party party) throws ReflectiveOperationException {
        field(Party.class, "rolls").set(party, (RandomGenerator) () -> 0L);
    }

    /** @param owner declaring runtime class
     * @param name known isolated fixture field
     * @return field accessible to this test only
     * @throws ReflectiveOperationException when the test fixture must be updated after runtime changes */
    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /** @param frame ordinary received projection with its private amounts and item types
     * @return the player's total arrow count */
    private static int arrows(Frame frame) {
        return frame.amounts().entrySet().stream().filter(entry -> "arrow".equals(frame.types().get(entry.getKey())))
                .mapToInt(Map.Entry::getValue).sum();
    }

    /** @param frame ordinary received projection
     * @return currently admitted own actor */
    private static Actor self(Frame frame) {
        return frame.actors().stream().filter(actor -> actor.observation() == 0).findFirst().orElseThrow();
    }

    /** @param key stable controlled placement
     * @param npc original authorised animal blueprint key
     * @param x absolute centre X
     * @param y absolute centre depth
     * @param proximity exact individual own-acquisition radius */
    private record Home(String key, String npc, double x, double y, double proximity) {}

    /** @param hero verified ordinary character
     * @param token authenticated ordinary session key */
    private record Player(Hero hero, String token) {}

    /** @param resident actual level specimen for the controlled positioning
     * @param actor matching personally identified ordinary row */
    private record Sample(Population.Resident resident, Actor actor) {}

    /** @param player ordinary attacker or observer
     * @param target matching released specimen */
    private record Pair(Player player, Sample target) {}

    /** Bundled world and authenticated sessions with explicit serial simulation turns. */
    private static final class Run implements AutoCloseable {
        /** Isolated authority ledger. */
        private final Database database;
        /** Account creation and private commerce. */
        private final Accounts accounts;
        /** Installed active authored level scheduler. */
        private final Sessions sessions;
        /** Controlled wall-time progression for the arrival protection fixture. */
        private final VisitClock clock = new VisitClock(600000);

        /** @param directory disposable server state directory
         * @param sample checked content package to make the active world
         * @throws Exception if storage or authored activation fails */
        private Run(Path directory, ContentPackage.Snapshot sample) throws Exception {
            database = new Database(Map.of("JADV_MODE", "STANDALONE", "JADV_DB_PROFILE", "h2",
                    "JADV_ACCOUNT_LEVEL", "jadventure", "JADV_DB_PATH", directory.resolve("world").toString()));
            database.migrate();
            boolean inserted = database.transaction(connection -> WorldContentStore.initialize(connection, sample));
            assertTrue(inserted);
            accounts = new Accounts(database);
            sessions = new Sessions(accounts, clock);
            sessions.getWorlds().populationSeed(753173L);
            sessions.getWorlds().restartAuthored();
            sessions.getWorlds().start(null);
        }

        /** @param name unique visible fixture player
         * @return authenticated ordinary rogue wielding the issued bow
         * @throws IOException when the standard equip response cannot be decoded */
        private Player enter(String name) throws IOException {
            String password = Passwords.token();
            String login = "animal-" + name.toLowerCase(java.util.Locale.ROOT);
            accounts.create(login, password, false, false, false);
            String token = sessions.login(login, password, false).token();
            var hero = sessions.roster(token, "create", Roster.command(name, "human", null)
                    .choose("rogue")).heroes().getFirst();
            assertEquals(hero.id(), sessions.roster(token, "enter", Roster.command("", "", hero.id())).selected());
            assertFalse(sessions.privileged(token));
            var player = new Player(hero, token);
            var inventory = sessions.belongings(token, data("action", "read"));
            var bow = org.jadv.protocol.extension.Wizard.rows(inventory, "items").stream()
                    .filter(item -> text(item, "type").equals("bow")).findFirst().orElseThrow();
            var equipped = execute(player, new Command("equip", UUID.randomUUID().toString(), text(bow, "id"), 0, 0));
            assertEquals(text(bow, "id"), self(equipped).slots().get("main"));
            return player;
        }

        /** @param player verified ordinary character
         * @return loaded bundled level occupied by that character */
        private Party party(Player player) { return sessions.getWorlds().party(player.hero.id()); }

        /** @param player ordinary frame recipient
         * @return full reconstructed personal release
         * @throws IOException if the ordinary response cannot be decoded */
        private Frame frame(Player player) throws IOException { return execute(player, null); }

        /** @param player authorised ordinary input owner
         * @param operation selected normal gameplay operation
         * @param item personal reference, requested item ID, or empty
         * @return latest personal frame
         * @throws IOException if the ordinary response cannot be decoded */
        private Frame intent(Player player, String operation, String item) throws IOException {
            return execute(player, new Command(operation, UUID.randomUUID().toString(), item, 0, 0));
        }

        /** @param player ordinary authenticated visitor
         * @param command standard gameplay input, or null for a read
         * @return reconstructed frame following the normal network codec
         * @throws IOException if the ordinary response cannot be decoded */
        private Frame execute(Player player, Command command) throws IOException {
            var play = Play.request(command, 0);
            if (command != null && command.op().equals("equip")) {
                var bag = sessions.belongings(player.token, data("action", "read"));
                play = play.inventory(Long.parseLong(text(bag, "version")), null, null);
            }
            var request = AccountPacket.command(1, command == null ? "frame" : "play", "", "", "", "").withPlay(play);
            var answer = sessions.play(player.token, request, new Updates());
            var frame = new Updates().apply(AccountPacket.decode(request.withPlay(answer).encode(), true).play());
            assertNotNull(frame);
            return frame;
        }

        /** @param player genuine ordinary visitor whose sight line is being arranged
         * @param point navigable fixture viewpoint */
        private void land(Player player, Point point) {
            party(player).intervene("teleport", player.hero.id().toString(), point, "", change -> {});
        }

        /** @param player ordinary target recipient
         * @param family approved expected animal appearance
         * @param same exact prior specimen if this is a renewed targeting action
         * @return living specimen and personally granted target reference
         * @throws IOException when the normal view cannot be decoded */
        private Sample find(Player player, AnimalAppearance family, UUID same) throws IOException {
            var party = party(player);
            for (var inhabitant : party.inhabitants()) {
                if (!inhabitant.species().equals(family.name().toLowerCase(java.util.Locale.ROOT))
                        || !inhabitant.alive() || same != null && !inhabitant.incarnation().equals(same)) continue;
                var home = inhabitant.position();
                for (int step = 0; step < 16; step++) {
                    double angle = step * Math.PI / 8;
                    var eye = new Point(home.x() + 4 * Math.cos(angle), home.y() + 4 * Math.sin(angle));
                    if (!Navigation.supportsPlacement(party.terrain(), eye, Game.PLAYER_RADIUS)) continue;
                    try {
                        land(player, eye);
                    } catch (IllegalArgumentException blocked) {
                        continue;
                    }
                    var row = frame(player).actors().stream().filter(actor -> actor.animal() == family
                            && actor.harmfulTarget() && Math.hypot(actor.x() - home.x(), actor.y() - home.y()) < .02)
                            .findFirst().orElse(null);
                    if (row != null) return new Sample(inhabitant, row);
                }
            }
            throw new AssertionError("Could not observe the selected " + family + " from a legal bow position");
        }

        /** @param count number of ordinary simulation turns */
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
