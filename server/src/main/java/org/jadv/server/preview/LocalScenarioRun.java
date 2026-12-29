package org.jadv.server.preview;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.session.facade.Sessions;

/** Drives a bounded test through ordinary server admission and movement on an offline test store. */
public final class LocalScenarioRun {
    /** Strict UTF-8 scenario parser and deterministic result serializer. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    /** Only the initial movement subset of the authoring format is executable. */
    private static final Set<String> FIELDS =
            Set.of("$schema", "format", "id", "revision", "description", "testOnly", "seed", "characters", "actions");
    /** Maximum external input before parsing. */
    private static final int MAX_BYTES = 64 * 1024;
    /** Maximum number of serial steps in one trial. */
    private static final int MAX_STEPS = 200;
    /** Stable public name for the runner's temporary hero. */
    private static final String HERO_NAME = "Szenarioprobe";

    /** Utility class. */
    private LocalScenarioRun() {}

    /**
     * @param database explicitly configured disposable account store
     * @param file local authored scenario definition
     * @throws IllegalStateException if preparation or trial execution fails
     */
    public static void run(Database database, Path file) {
        LocalTestSetup.requirePrepared(database);
        try {
            var scenario = scenario(database, file);
            LocalTestSetup.Login login;
            try {
                login = LocalTestSetup.player(database);
            } catch (IOException failure) {
                throw new IOException("Spielerzugang des Testbestands konnte nicht gelesen werden.", failure);
            }
            Result[] reported = new Result[1];
            database.maintenance(() -> reported[0] = simulate(database, scenario, login));
            System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(reported[0]));
        } catch (IOException failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        } catch (SQLException failure) {
            throw new IllegalStateException("Testlauf fehlgeschlagen (SQLState " + failure.getSQLState() + ")", failure);
        }
    }

    /**
     * Parses a bounded scenario and checks its references against the prepared world's definitions.
     * @param database prepared test store
     * @param file authored scenario JSON
     * @return executable subset of the checked scenario
     * @throws IOException if the file, supported fields or references are invalid
     * @throws SQLException if the active world cannot be read
     */
    private static Scenario scenario(Database database, Path file) throws IOException, SQLException {
        byte[] bytes;
        try (var source = Files.newInputStream(file)) {
            bytes = source.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) throw new IOException("Szenario darf höchstens 64 KiB belegen.");
        JsonNode node;
        try {
            node = JSON.readTree(bytes);
        } catch (IOException invalid) {
            throw new IOException("Szenario enthält ungültiges JSON.", invalid);
        }
        if (!(node instanceof ObjectNode data)) throw new IOException("Szenario muss ein JSON-Objekt sein.");
        for (var entry : data.properties()) {
            if (!FIELDS.contains(entry.getKey()))
                throw new IOException("Szenariofeld noch nicht unterstützt: " + entry.getKey());
        }
        if (!data.path("testOnly").isBoolean() || !data.path("testOnly").booleanValue())
            throw new IOException("Szenario benötigt testOnly: true.");
        var seed = data.path("seed");
        if (!seed.isIntegralNumber() || !seed.canConvertToLong()) throw new IOException("Szenario benötigt einen ganzzahligen seed.");

        var characters = data.path("characters");
        if (!characters.isArray() || characters.size() != 1 || !characters.get(0).isObject())
            throw new IOException("Der Bewegungstest braucht genau eine Figur.");
        var character = characters.get(0);
        if (character.size() != 2 || !character.path("race").isTextual() || !character.path("class").isTextual())
            throw new IOException("Der Bewegungstest unterstützt als Figurenfelder race und class.");
        var actions = actions(data.path("actions"));
        var project = checkedProject(database, data);

        var racePath = project.resolve(WorldProject.Kind.RACES, character.path("race").textValue()).definition().path();
        String race = switch (racePath) {
            case "Races/Human.json" -> "human";
            case "Races/Orc.json" -> "orc";
            default -> throw new IOException("Für die Figur ist keine spielbare Startrasse zugeordnet.");
        };
        var classPath = project.resolve(WorldProject.Kind.CLASSES, character.path("class").textValue()).definition().path();
        String vocation = classPath.substring("Classes/".length(), classPath.length() - ".json".length()).toLowerCase(Locale.ROOT);
        Vocation.require(vocation);
        return new Scenario(UUID.fromString(data.path("id").textValue()), seed.longValue(), race, vocation, actions);
    }

    /**
     * @param commands authored action keys
     * @return checked list in the order each turn will run
     * @throws IOException on an unsupported key or an absent or oversized list
     */
    private static List<Action> actions(JsonNode commands) throws IOException {
        if (!commands.isArray() || commands.isEmpty() || commands.size() > MAX_STEPS)
            throw new IOException("Szenario benötigt zwischen 1 und 200 Aktionen.");
        var result = new ArrayList<Action>();
        for (int i = 0; i < commands.size(); i++) {
            var command = commands.get(i);
            if (!command.isTextual()) throw new IOException("actions[" + i + "]: Aktionsschlüssel erforderlich.");
            try {
                result.add(Action.valueOf(command.textValue()));
            } catch (IllegalArgumentException unknown) {
                throw new IOException("actions[" + i + "]: Aktion im Bewegungstest nicht verfügbar.", unknown);
            }
        }
        return List.copyOf(result);
    }

    /**
     * @param database test store with a full initial world
     * @param data new or existing scenario from the local file
     * @return a verified in-memory world with the scenario
     * @throws IOException if the scenario cannot be validated with this world
     * @throws SQLException if the active world cannot be read
     */
    private static WorldProject checkedProject(Database database, ObjectNode data) throws IOException, SQLException {
        UUID id;
        try {
            id = UUID.fromString(data.path("id").asText());
        } catch (IllegalArgumentException badIdentity) {
            throw new IOException("Szenario benötigt eine gültige id.", badIdentity);
        }
        long revision = data.path("revision").asLong();
        var active = database.transaction(WorldContentStore::load).edition();
        var definitions = new ArrayList<>(active.definitions());
        String path = "Scenarios/Local-" + id + ".json";
        for (var existing : active.definitions()) {
            if (existing.id().equals(id)) {
                if (existing.kind() != WorldProject.Kind.SCENARIOS)
                    throw new IOException("Die Szenarioidentität gehört einer anderen Definition.");
                path = existing.path();
                definitions.remove(existing);
                break;
            }
        }
        definitions.add(new WorldProject.Definition(WorldProject.Kind.SCENARIOS, id, revision, path, data));
        var project = WorldProject.fromDefinitions(definitions);
        var graph = ContentGraph.check(project);
        if (!graph.problems().isEmpty()) throw new IOException(String.join("\n", graph.problems()));
        return project;
    }

    /**
     * @param database test store held by the local maintenance guard
     * @param scenario checked commands
     * @param login single disposable account supplied by the test setup
     * @return observed path and server feedback, with no transient credentials or actor UUIDs
     */
    private static Result simulate(Database database, Scenario scenario, LocalTestSetup.Login login) {
        var clock = new TurnClock();
        var accounts = new Accounts(database);
        var sessions = new Sessions(accounts, clock, accounts.getPossessions()::receipt, clock::nanos);
        try {
            sessions.getWorlds().populationSeed(scenario.seed());
            sessions.getWorlds().start(null);
            try (var visit = new Visit(sessions, sessions.login(login.name(), login.password(), false).token())) {
                var entered = visit.enter(scenario.race(), scenario.vocation());
                var party = sessions.getWorlds().party(entered.selected());
                party.seed(scenario.seed());
                var start = party.point(entered.selected());

                var observations = new ArrayList<Observation>();
                long sequence = 1;
                for (Action action : scenario.actions()) {
                    var position = party.point(entered.selected());
                    var command = action.command(sequence, position);
                    String feedback = "";
                    if (command != null) {
                        var packet = AccountPacket.command(sequence++, "play", "", "", "", "")
                                .withPlay(Play.request(command, 0));
                        feedback = sessions.play(visit.token, packet, new Updates()).frame().notice();
                    }
                    long next = party.step() + 1;
                    clock.advance();
                    sessions.tick();
                    if (party.step() != next || sessions.paused())
                        throw new IllegalStateException("Der Testschritt wurde nicht abgeschlossen.");
                    var packet = AccountPacket.command(sequence++, "frame", "", "", "", "");
                    var frame = sessions.play(visit.token, packet, new Updates()).frame();
                    var actor = frame.actors().stream().filter(view -> HERO_NAME.equals(view.name())).findFirst()
                            .orElseThrow(() -> new IllegalStateException("Die Testfigur fehlt im bestätigten Bild."));
                    observations.add(new Observation(next, clock.millis(), action, new Point(actor.x(), actor.y()),
                            feedback.isEmpty() ? frame.notice() : feedback));
                }
                return new Result(scenario.id(), scenario.seed(), entered.level(), start, observations);
            }
        } finally {
            sessions.stop();
        }
    }

    /**
     * @param id stable scenario identity
     * @param seed initial combat generator seed, established before the first turn
     * @param race playable server race
     * @param vocation permanent class
     * @param actions bounded list of requested actions
     */
    private record Scenario(UUID id, long seed, String race, String vocation, List<Action> actions) {}

    /**
     * @param id stable scenario identity
     * @param seed seed supplied to the simulation
     * @param level stable identifier of the admitted level
     * @param start starting position
     * @param observations observed results in turn order
     */
    private record Result(UUID id, long seed, String level, Point start, List<Observation> observations) {}

    /**
     * @param step completed game step
     * @param time clock instant in epoch milliseconds
     * @param action supplied or deliberately absent movement command
     * @param position confirmed personal position from the game projection
     * @param feedback feedback returned by the real command path
     */
    private record Observation(long step, long time, Action action, Point position, String feedback) {}

    /** Only ordinary movement commands are exposed by this initial replay. */
    private enum Action {
        /** One metre right from the current origin. */
        MOVE_EAST(1, 0),
        /** One metre left from the current origin. */
        MOVE_WEST(-1, 0),
        /** One metre toward decreasing map depth. */
        MOVE_NORTH(0, -1),
        /** One metre toward increasing map depth. */
        MOVE_SOUTH(0, 1),
        /** Cancel the current movement. */
        STOP(0, 0),
        /** Advance without a new movement request. */
        WAIT(0, 0);

        /** Horizontal movement relative to the last observed position. */
        private final int dx;
        /** Depth movement relative to the last observed position. */
        private final int dy;

        /**
         * @param dx relative horizontal movement in metres
         * @param dy relative movement in depth in metres
         */
        Action(int dx, int dy) {
            this.dx = dx;
            this.dy = dy;
        }

        /**
         * @param sequence deterministically correlated request number
         * @param position current authoritative position
         * @return regular movement command or null for a wait
         */
        private Command command(long sequence, Point position) {
            return switch (this) {
                case WAIT -> null;
                case STOP -> new Command("stop", "step-" + sequence, "", 0, 0);
                default -> new Command("move", "step-" + sequence, "", position.x() + dx, position.y() + dy);
            };
        }
    }

    /** Controlled wall and monotonic clocks, both advanced only after the next requested action. */
    private static final class TurnClock extends Clock {
        /** Fixed initial epoch for all trial profiles. */
        private static final long ORIGIN = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
        /** Elapsed logical time in milliseconds. */
        private long elapsed;

        /** Advance exactly one simulation step. */
        private void advance() { elapsed += Party.STEP_MILLIS; }

        /** @return controlled monotonic nanoseconds */
        private long nanos() { return elapsed * 1_000_000; }

        /** @return time zone of the controlled clock */
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        /**
         * @param zone requested representation of the current simulation time
         * @return an instantaneous view in the given zone
         */
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }

        /** @return deterministic wall time at the current simulation step */
        @Override public Instant instant() { return Instant.ofEpochMilli(ORIGIN + elapsed); }
    }

    /** An authenticated visit that cleans up only its own temporary character. */
    private static final class Visit implements AutoCloseable {
        /** Serial server session owner. */
        private final Sessions sessions;
        /** Transient authenticated credential, never included in the result. */
        private final String token;
        /** Character created by this trial, absent until creation was confirmed. */
        private UUID character;
        /** Whether the character is currently admitted to a level. */
        private boolean playing;

        /**
         * @param sessions serial server authority
         * @param token authenticated disposable player credential
         */
        private Visit(Sessions sessions, String token) {
            this.sessions = sessions;
            this.token = token;
        }

        /**
         * @param race verified playable race
         * @param vocation verified permanent class
         * @return acknowledged roster and active level
         */
        private Roster enter(String race, String vocation) {
            if (!sessions.roster(token, "roster", Roster.EMPTY).heroes().isEmpty())
                throw new IllegalStateException("Das erste Testspielerkonto muss für den Szenariolauf leer sein.");
            var created = sessions.roster(token, "create", Roster.command(HERO_NAME, race, null).choose(vocation));
            character = created.heroes().getFirst().id();
            var entered = sessions.roster(token, "enter", Roster.command("", "", character));
            playing = true;
            return entered;
        }

        /** Leave, confirm deletion of the created hero and revoke the session. */
        @Override public void close() {
            try {
                if (playing) sessions.roster(token, "leave", Roster.EMPTY);
                if (character != null) {
                    var selection = Roster.command(HERO_NAME, "", character);
                    sessions.roster(token, "prepareDelete", selection);
                    sessions.roster(token, "delete", selection);
                }
            } finally {
                sessions.logout(token);
            }
        }
    }
}
