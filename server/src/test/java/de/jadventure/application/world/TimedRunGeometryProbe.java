package de.jadventure.application.world;

import de.jadventure.application.world.authoring.WorldFolderCli;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.ProtectionZone;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.GridMovement;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.reward.RewardBook;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Builds a small deterministic fortress with real V2 terrain for the JSON-store experiment.
 *
 * <p>The three fixture files exercise proposed authoring roles. The probe reader is deliberately local to
 * tests and does not add definition types to the production world catalogue.</p>
 */
final class TimedRunGeometryProbe {
    /** Test-only fixture directory. */
    private static final Path INPUT = Path.of("src/test/resources/timed-run-probe");
    /** Two full terrain pages fit horizontally. */
    private static final int WIDTH = 64;
    /** One clipped terrain page fits vertically. */
    private static final int HEIGHT = 24;
    /** Shared gate identifier inside each plan. */
    static final String GATE = "middle";
    /** Standalone fixture key consumed when opening the gate. */
    static final String KEY = "trial-key";

    /** Prevent instantiation. */
    private TimedRunGeometryProbe() { }

    /**
     * Exercise the proposed startup fence in a fresh JVM with no activation-local map definitions.
     * @param arguments snapshot directory, defeated actor UUID, exact area ID, restart time and separate publication workspace
     * @throws Exception if recovery or the isolated publication probe fails
     */
    public static void main(String[] arguments) throws Exception {
        var directory = Path.of(arguments[0]);
        var store = new JsonAttributeStore(directory);
        var persistence = new Persistence(store);
        var expected = new AreaId(arguments[2]);
        var at = Instant.parse(arguments[3]);
        RewardBook rewards = persistence.load("reward/world");
        if (!rewards.victory(UUID.fromString(arguments[1])).orElseThrow().area().equals(expected)) {
            throw new IOException("Wrong reward area after process loss");
        }

        // Test the proposed startup policy explicitly. The current production RunService has different restart rules.
        var runs = persistence.runBook();
        for (var run : runs.runs()) {
            if (run.mapId().startsWith("map:probe-")) {
                persistence.commitPrivate(persistence.runBook().update(run.end(at)), null, null);
            }
        }
        var objects = new ObjectManagement(persistence);
        var maps = new WorldMaps(objects);
        var visits = new PlayerVisits(objects, maps);
        var combat = new CombatService(visits);
        var travel = new TravelService(visits, combat, persistence);
        var service = new RunService(visits, maps, combat, persistence, travel, new PossessionService(visits, persistence));
        Player player = persistence.load("player/alva");
        var returnTo = service.restore(player, at).orElseThrow();
        if (!returnTo.location().areaId().value().equals("zone:run-square")
                || !returnTo.location().cell().equals(new Cell(1, 1))) {
            throw new IOException("Timed run reopened after process loss");
        }
        persistence.save(player);
        Player saved = persistence.load("player/alva");
        if (service.restore(saved, at).isPresent() || !persistence.runBook().run(expected).orElseThrow().endedAt().orElseThrow().equals(at)) {
            throw new IOException("Return repeated or terminal marker lost");
        }
        verifyPublication(directory, Path.of(arguments[4]), persistence);
        System.out.println("TIMED_RUN_JSON_RESTART_OK");
    }

    /**
     * Verify the actual publication CLI against the terminated fixture and an incompatible ordinary instance.
     * @param snapshots JSON directory containing the recovered characters and original end markers
     * @param work separate staging directory
     * @param persistence restarted runtime store
     * @throws Exception if install, rollback or the ordinary-instance rejection fails
     */
    private static void verifyPublication(Path snapshots, Path work, Persistence persistence) throws Exception {
        Path authored = Files.createDirectory(work.resolve("probe-authored"));
        Path registry = Files.createDirectory(work.resolve("probe-registry"));
        var definitions = Files.createDirectory(authored.resolve("definitions"));
        Map publicSquare = persistence.load("map/run-square");
        JsonAttributeStore.writeAttributes(definitions.resolve("map~run-square.json"), publicSquare.attributes());
        JsonAttributeStore.writeAttributes(authored.resolve("World.json"), new AttributeMap(java.util.Map.of(
                "format", 1, "uuid", UUID.randomUUID().toString(), "media", List.of(), "definitions", List.of(entry("map:run-square")))));

        var first = publication("install", registry.toString(), snapshots.toString(), authored.toString(), "none");
        var second = publication("install", registry.toString(), snapshots.toString(), authored.toString(), first.getFirst());
        var rolledBack = publication("rollback", registry.toString(), snapshots.toString(), first.getLast(), second.getFirst());
        if (!first.getLast().equals(rolledBack.getLast())) {
            throw new IOException("Rollback did not select the original offline release");
        }

        var incompatible = new Instance(new Map("missing-ordinary", 3, 3, new Cell(1, 1), java.util.Map.of()), UUID.randomUUID());
        persistence.save(incompatible);
        Path log = snapshots.resolve("publication-reject.log");
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                System.getProperty("java.class.path"), WorldFolderCli.class.getName(), "install",
                registry.toString(), snapshots.toString(), authored.toString(), rolledBack.getFirst())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 1
                    || !Files.readString(log).contains("Cannot restore saved area instance/" + incompatible.instanceId())) {
                throw new IOException("Publication did not reject the ordinary incompatible instance");
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        System.out.println("TIMED_RUN_JSON_PUBLICATION_OK");
    }

    /**
     * Invoke the production CLI within the disposable restart JVM and capture the pointer it selected.
     * @param command exact CLI invocation for a success case
     * @return the new activation token followed by the archived release identity
     * @throws IOException if the output does not describe the selected release
     */
    private static List<String> publication(String... command) throws IOException {
        var original = System.out;
        var bytes = new ByteArrayOutputStream();
        try (var capture = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            WorldFolderCli.main(command);
        } finally {
            System.setOut(original);
        }
        String report = bytes.toString(StandardCharsets.UTF_8).trim();
        var pointer = java.util.regex.Pattern.compile("activation=([0-9a-f-]+) release=([0-9a-f-]+)").matcher(report);
        if (!pointer.find()) {
            throw new IOException("Missing activation pointer: " + report);
        }
        return List.of(pointer.group(1), pointer.group(2));
    }

    /**
     * Resolve the small synthetic input and materialize an immutable plan for one chosen seed.
     * @param seed plan seed independent of instance identifiers
     * @return canonical plan with no game-state identifiers
     * @throws IOException if a fixture or its typed link is unavailable
     */
    static Plan generate(long seed) throws IOException {
        var scenario = JsonAttributeStore.readAttributes(INPUT.resolve("scenario.json"));
        var structure = JsonAttributeStore.readAttributes(INPUT.resolve("structure.json"));
        var kit = JsonAttributeStore.readAttributes(INPUT.resolve("kit.json"));
        if (!scenario.require("structure", String.class).equals(structure.require("id", String.class))
                || !scenario.require("kit", String.class).equals(kit.require("id", String.class))) {
            throw new IOException("Unresolved fortress structure or kit");
        }
        var room = kit.requireList("room", String.class);
        var corridor = kit.requireList("corridor", String.class);
        int spine = 9 + new Random(seed).nextInt(5);
        var cells = new char[HEIGHT][WIDTH];
        for (char[] row : cells) {
            Arrays.fill(row, '#');
        }
        for (int x = 4; x < 57; x += 2) {
            stamp(cells, corridor, x, spine - 1);
        }
        stamp(cells, room, 1, spine - 2);
        stamp(cells, room, 56, spine - 2);
        for (int y = spine - 5; y < spine; y++) {
            stamp(cells, corridor, 15, y);
        }
        for (int y = spine; y <= spine + 4; y++) {
            stamp(cells, corridor, 43, y);
        }
        stamp(cells, room, 14, spine - 7);
        stamp(cells, room, 42, spine + 3);

        // A single gate controls the seam. Walls, rather than decorations, prevent walking around it.
        cells[spine - 1][31] = '#';
        cells[spine + 1][31] = '#';
        var chunks = new ArrayList<Chunk>();
        for (int page = 0; page < 2; page++) {
            var rows = new ArrayList<String>();
            for (char[] row : cells) {
                rows.add(new String(row, page * 32, 32));
            }
            chunks.add(new Chunk(new ChunkPosition(page, 0), rows));
        }
        var branches = structure.requireList("branches", String.class);
        String npc = scenario.require("npc", String.class);
        return new Plan(chunks, new Cell(3, spine), new Cell(31, spine), new Cell(28, spine), new Cell(57, spine),
                List.of(new NpcPlacement(branches.get(0), new Cell(16, spine - 5), npc),
                        new NpcPlacement(branches.get(1), new Cell(44, spine + 5), npc),
                        new NpcPlacement(structure.require("terminal", String.class), new Cell(59, spine), npc)));
    }

    /**
     * Copy a part mask into the absolute cell canvas.
     * @param cells mutable planning canvas
     * @param part authored local tile rows
     * @param x leftmost cell
     * @param y first row
     */
    private static void stamp(char[][] cells, List<String> part, int x, int y) {
        for (int row = 0; row < part.size(); row++) {
            char[] columns = part.get(row).toCharArray();
            System.arraycopy(columns, 0, cells[y + row], x, columns.length);
        }
    }

    /**
     * Validate the direct route and the key on its accessible side.
     * @param plan fully assembled fixture
     * @param key candidate key cell
     * @param clearance minimum square width in cells for the helper
     * @throws IllegalArgumentException if the key, direct route or clearance is invalid
     */
    static void validate(Plan plan, Cell key, int clearance) {
        var terrain = plan.terrain();
        Predicate<Cell> open = cell -> terrain.isWalkable(cell) && !cell.equals(plan.gate());
        requirePath(plan.start(), key, open, "key requires its own gate");
        requirePath(plan.start(), plan.target(), terrain::isWalkable, "direct route blocked");
        for (var boss : plan.bosses()) {
            requirePath(plan.start(), boss.position(), terrain::isWalkable, "boss route blocked");
        }
        // Every crossing from the far side must enter this single-cell bottleneck.
        int width = 1;
        for (int y = plan.gate().y() - 1; terrain.isWalkable(new Cell(plan.gate().x(), y)); y--) {
            width++;
        }
        for (int y = plan.gate().y() + 1; terrain.isWalkable(new Cell(plan.gate().x(), y)); y++) {
            width++;
        }
        if (width < clearance) {
            throw new IllegalArgumentException("helper clearance");
        }
    }

    /**
     * Use the real path search and keep search limit distinct from a blocked route.
     * @param start starting cell
     * @param target goal cell
     * @param open actual occupancy predicate for the tested geometry
     * @param blocked diagnostic for an unreachable target
     * @throws IllegalArgumentException if the target is unreachable or search exhausts its budget
     */
    static void requirePath(Cell start, Cell target, Predicate<Cell> open, String blocked) {
        var route = GridMovement.route(start, target, open)
                .orElseThrow(() -> new IllegalArgumentException("search budget"));
        if (!start.equals(target) && route.isEmpty()) {
            throw new IllegalArgumentException(blocked);
        }
    }

    /**
     * Write a disposable ordinary authoring folder for renderer comparison with this exact plan.
     * @param root previously absent preview directory
     * @param plan original generated plan
     * @param template confirmed fixture NPC definition
     * @throws IOException if the export cannot be written
     */
    static void preview(Path root, Plan plan, NpcTemplate template) throws IOException {
        Files.createDirectory(root);
        var definitions = Files.createDirectory(root.resolve("definitions"));
        JsonAttributeStore.writeAttributes(definitions.resolve("map~fortress-probe.json"), plan.map("fortress-probe").attributes());
        JsonAttributeStore.writeAttributes(definitions.resolve("npc~ork-soldat.json"), template.attributes());
        var manifest = new AttributeMap(java.util.Map.of("format", 1, "uuid", UUID.randomUUID().toString(),
                "media", List.of(), "definitions", List.of(entry("map:fortress-probe"), entry("npc:ork-soldat"))));
        JsonAttributeStore.writeAttributes(root.resolve("World.json"), manifest);
    }

    /**
     * Describe a synthetic project-owned preview definition.
     * @param address typed content address
     * @return fresh manifest entry
     */
    private static AttributeMap entry(String address) {
        return new AttributeMap(java.util.Map.of("id", address, "uuid", UUID.randomUUID().toString(),
                "origin", "JAdventure synthetic timed-run probe", "license", "MIT", "media", List.of()));
    }

    /**
     * The immutable canonical data of the small fixture.
     * @param chunks exact V2 chunk masks
     * @param start protected admission cell
     * @param gate blocking cell on the principal route
     * @param key approachable key location used by validation
     * @param target walkable approach to the terminal occupant
     * @param bosses stable original placements
     */
    record Plan(List<Chunk> chunks, Cell start, Cell gate, Cell key, Cell target, List<NpcPlacement> bosses) {
        /** Freeze collections before comparing plans or creating an independent map. */
        Plan {
            chunks = List.copyOf(chunks);
            bosses = List.copyOf(bosses);
        }

        /** @return real immutable V2 geometry shared only with this plan's maps */
        Terrain terrain() {
            return new Terrain(WIDTH, HEIGHT, chunks);
        }

        /**
         * Materialize a V2 map under an activation-local technical address.
         * @param key technical map key
         * @return real map suitable for visits and immutable instancing
         */
        Map map(String key) {
            return new Map(key, terrain(), start, java.util.Map.of(GATE, gate), bosses,
                    java.util.Map.of("arrive", start), List.of(new ProtectionZone(1, start.y() - 2, 5, 5)));
        }
    }
}
