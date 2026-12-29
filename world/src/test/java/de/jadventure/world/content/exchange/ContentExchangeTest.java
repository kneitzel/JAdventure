package de.jadventure.world.content.exchange;

import de.jadventure.world.content.WorldProject;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises offline package exchange, media integrity and three-way merge previews. */
@Tag("JADV-180")
final class ContentExchangeTest {
    /** Original fixture rabbit definition. */
    private static final String RABBIT = "NPCs/Animals/Rabbit.json";
    /** Original fixture level definition. */
    private static final String LEVEL = "Levels/Glade.json";
    /** Relative path of the original generated model fixture. */
    private static final String MODEL_FILE = "Assets/Models/Rabbit.glb";
    /** Relative path of the original generated pixel fixture. */
    private static final String TEXTURE_FILE = "Assets/Textures/Path.png";
    /** An unreferenced item that can be removed or kept independently. */
    private static final String SPARE = "Items/Spare.json";

    /** A disposable location for all projects and packages. */
    @TempDir Path directory;

    /** Creates no state outside the temporary directory. */
    ContentExchangeTest() {}

    /** A selected rabbit pulls its transitive dependencies and only its approved, referenced asset.
     * @throws IOException if a project, package or media fixture cannot be read or written
     */
    @Test
    void exportsRabbitDependenciesAndExcludesPrivateFiles() throws IOException {
        var source = project("source");
        var approved = writeRabbitDependencies(source);
        writeItem(source, SPARE, 20, "Ersatzstück");
        writeLevel(source, 1, 5, 30, true);
        Files.writeString(source.resolve("accounts.mv.db"), "synthetic private data");
        Files.writeString(source.resolve("test-access.txt"), "synthetic test login");
        Files.writeString(source.resolve("Assets/Models/Private.glb"), "unreferenced fixture");

        var destination = directory.resolve("rabbit-package");
        var edition = ContentPackage.export(source, destination, null, Set.of(id(3)), approved);

        assertEquals(ContentPackage.Mode.PARTIAL, edition.mode());
        assertEquals(Set.of("World.json", "Balancing/Start.json", RABBIT, "Models/Rabbit.json",
                "Features/Pursuit.json", "LootTables/Rabbit.json", "Items/Fur.json"),
                edition.definitions().stream().map(WorldProject.Definition::path).collect(Collectors.toSet()));
        assertEquals(List.of(MODEL_FILE), edition.media().stream().map(ContentPackage.Media::path).toList());
        assertArrayEquals(Files.readAllBytes(source.resolve(MODEL_FILE)), Files.readAllBytes(destination.resolve(MODEL_FILE)));
        assertFalse(Files.exists(destination.resolve("accounts.mv.db")));
        assertFalse(Files.exists(destination.resolve("test-access.txt")));
        assertFalse(Files.exists(destination.resolve("Assets/Models/Private.glb")));
        assertFalse(Files.exists(destination.resolve(TEXTURE_FILE)));
        assertEquals(edition.fingerprint(), ContentPackage.read(destination).fingerprint());
    }

    /** Unapproved or missing media blocks export, and a modified payload fails while rereading a valid export.
     * @throws IOException if a project, package or media fixture cannot be read or written
     */
    @Test
    void rejectsUnapprovedMediaAndDigestMismatch() throws IOException {
        var source = project("media-source");
        var approved = writeRabbitDependencies(source);
        writeLevel(source, 1, 5, 30, true);
        var texture = source.resolve(TEXTURE_FILE);
        var textureDigest = digest(texture);
        var destination = directory.resolve("media-package");

        var incomplete = directory.resolve("unapproved-package");
        assertThrows(IOException.class, () -> ContentPackage.export(source, incomplete, null, Set.of(), approved));
        assertFalse(Files.exists(incomplete.resolve("Manifest.json")));

        var edition = ContentPackage.export(source, destination, null, Set.of(),
                Map.of(MODEL_FILE, approved.get(MODEL_FILE), TEXTURE_FILE, textureDigest));
        assertEquals(ContentPackage.Mode.FULL, edition.mode());
        assertEquals(Set.of(MODEL_FILE, TEXTURE_FILE), edition.media().stream().map(ContentPackage.Media::path)
                .collect(Collectors.toSet()));
        assertEquals(edition.fingerprint(), ContentPackage.read(destination).fingerprint());

        Files.delete(texture);
        var missing = directory.resolve("missing-media-package");
        assertThrows(IOException.class, () -> ContentPackage.export(source, missing, null, Set.of(),
                Map.of(MODEL_FILE, approved.get(MODEL_FILE), TEXTURE_FILE, textureDigest)));
        assertFalse(Files.exists(missing.resolve("Manifest.json")));

        var exported = destination.resolve(RABBIT);
        var original = Files.readString(exported);
        var edited = original.replace("Testhase", "TestHase");
        assertFalse(original.equals(edited));
        Files.writeString(exported, edited);
        assertThrows(IOException.class, () -> ContentPackage.read(destination));
    }

    /** Independent branch edits merge and a partial package cannot remove a nonmember.
     * @throws IOException if a temporary project or package cannot be read or written
     */
    @Test
    void mergesIndependentLeavesAndKeepsPartialAbsence() throws IOException {
        var base = levelEdition("merge-base", null, 1, 5, 30, Set.of(), true);
        var current = levelEdition("merge-current", base.fingerprint(), 2, 8, 30, Set.of(), true);
        var incoming = levelEdition("merge-incoming", base.fingerprint(), 2, 5, 45, Set.of(id(11)), false);

        var plan = ContentMerge.compare(base, current, incoming, Set.of());

        assertTrue(plan.ready(), () -> plan.conflicts() + " " + plan.problems());
        var area = definition(plan.definitions(), 11).data().path("areas").path(0);
        assertEquals(8, area.path("radius").asInt());
        assertEquals(45, area.path("respawn").path("seconds").asInt());
        assertEquals(definition(current.definitions(), 20).data(), definition(plan.definitions(), 20).data());
        assertTrue(plan.removals().isEmpty());
    }

    /** Two edits to the same timer expose the authoring base and both proposed values.
     * @throws IOException if a temporary project or package cannot be read or written
     */
    @Test
    void reportsAllThreeValuesWhenSameLeafChanges() throws IOException {
        var base = levelEdition("conflict-base", null, 1, 5, 30, Set.of(), false);
        var current = levelEdition("conflict-current", base.fingerprint(), 2, 5, 40, Set.of(), false);
        var incoming = levelEdition("conflict-incoming", base.fingerprint(), 2, 5, 45, Set.of(id(11)), false);

        var plan = ContentMerge.compare(base, current, incoming, Set.of());

        assertFalse(plan.ready());
        assertEquals(1, plan.conflicts().size(), () -> plan.conflicts().toString());
        var conflict = plan.conflicts().getFirst();
        assertEquals(id(11), conflict.id());
        assertTrue(conflict.field().endsWith(".respawn.seconds"), conflict::field);
        assertEquals(30, conflict.base().asInt());
        assertEquals(40, conflict.current().asInt());
        assertEquals(45, conflict.incoming().asInt());
    }

    /** Full removal is a proposal until confirmed, and comparing retains the baseline package.
     * @throws IOException if a temporary project or package cannot be read or written
     */
    @Test
    void confirmsFullRemovalWithoutChangingHistoricalPackage() throws IOException {
        var source = project("removal-base-source");
        writeItem(source, SPARE, 20, "Ersatzstück");
        var basePath = directory.resolve("removal-base");
        var base = ContentPackage.export(source, basePath, null, Set.of(), Map.of());
        var incoming = ContentPackage.export(project("removal-incoming-source"), directory.resolve("removal-incoming"),
                base.fingerprint(), Set.of(), Map.of());

        var preview = ContentMerge.compare(base, base, incoming, Set.of());
        assertEquals(List.of(SPARE), preview.removals().stream().map(WorldProject.Definition::path).toList());
        assertEquals(SPARE, definition(preview.definitions(), 20).path());

        var confirmed = ContentMerge.compare(base, base, incoming, Set.of(id(20)));
        assertTrue(confirmed.ready(), () -> confirmed.conflicts() + " " + confirmed.problems());
        assertTrue(confirmed.definitions().stream().noneMatch(entry -> entry.id().equals(id(20))));
        assertEquals(base.fingerprint(), ContentPackage.read(basePath).fingerprint());
        assertTrue(Files.isRegularFile(basePath.resolve(SPARE)));
    }

    /** Confirmation cannot remove a definition still used in a newer active level.
     * @throws IOException if a temporary project or package cannot be read or written
     */
    @Test
    void rejectsConfirmedRemovalOfReferencedDefinition() throws IOException {
        var ancestry = project("reference-base-source");
        writeRabbit(ancestry);
        var base = ContentPackage.export(ancestry, directory.resolve("reference-base"), null, Set.of(), Map.of());
        var currentSource = project("reference-current-source");
        writeRabbit(currentSource);
        writeLevel(currentSource, 1, 5, 30, false);
        var current = ContentPackage.export(currentSource, directory.resolve("reference-current"), base.fingerprint(),
                Set.of(), Map.of());
        var incoming = ContentPackage.export(project("reference-incoming-source"), directory.resolve("reference-incoming"),
                base.fingerprint(), Set.of(), Map.of());

        var result = ContentMerge.compare(base, current, incoming, Set.of(id(3)));

        assertFalse(result.ready());
        assertTrue(result.problems().stream().anyMatch(problem -> problem.contains(LEVEL) && problem.contains("npc")),
                result.problems()::toString);
        assertEquals(RABBIT, definition(current.definitions(), 3).path());
    }

    /** Exports one authored branch with a rabbit placement.
     * @param name directory name for the branch and its package
     * @param base base fingerprint or null for a new baseline
     * @param revision level definition revision
     * @param radius placement radius in metres
     * @param seconds respawn interval in seconds
     * @param selection package selection or empty for a full package
     * @param spare whether the project contains an unreferenced definition
     * @return the written package edition
     * @throws IOException on invalid input or temporary file failure
     */
    private ContentPackage.Edition levelEdition(String name, String base, long revision, int radius, int seconds,
                                                 Set<UUID> selection, boolean spare) throws IOException {
        var source = project(name + "-source");
        writeRabbit(source);
        writeLevel(source, revision, radius, seconds, false);
        if (spare) writeItem(source, SPARE, 20, "Ersatzstück");
        return ContentPackage.export(source, directory.resolve(name), base, selection, Map.of());
    }

    /** Creates a project with an identical world identity and reference profile on all branches.
     * @param folder temporary directory name
     * @return the populated root
     * @throws IOException if the fixture cannot be written
     */
    private Path project(String folder) throws IOException {
        var root = Files.createDirectory(directory.resolve(folder));
        write(root, "World.json", 1, 1, """
                "name":{"de":"Probewelt"}, "defaultLocale":"de",
                "balance":"balancing:Start", "currency":"COPPER"
                """);
        write(root, "Balancing/Start.json", 2, 1, """
                "combat":{"damageStep":0.05,"cap":0.3},
                "experience":{"perLevel":5,"partyBonus":0.2,"step":0.1,"cap":1.5,"gapFree":5,"gapStep":0.1},
                "partyRadius":30, "spawn":{"lookbackSeconds":300,"restSeconds":3,"divisor":"HUNTING_UNITS"},
                "returnHome":{"healthFractionPerSecond":0.25,"blockedSeconds":1},
                "items":{"pointsPerLevel":10,"slotFactor":{"ONE_HAND":1},"blockPointsPerBudgetUnit":0.25,
                         "intrinsicCount":{"GRAY":0,"WHITE":0,"GREEN":1,"BLUE":2,"SILVER":3,"GOLD":4},"additionalLimit":1}
                """);
        return root;
    }

    /** Writes the lightweight version of the rabbit fixture without dependencies.
     * @param root project root
     * @throws IOException if the fixture cannot be written
     */
    private static void writeRabbit(Path root) throws IOException {
        write(root, RABBIT, 3, 1, """
                "name":{"de":"Testhase"}, "behavior":"ROAM_MELEE", "range":1
                """);
    }

    /** Writes the rabbit's model, feature and loot dependencies, including a locally generated GLB.
     * @param root project root
     * @return approved path and exact file digest
     * @throws IOException if the fixture cannot be written or hashed
     */
    private static Map<String,String> writeRabbitDependencies(Path root) throws IOException {
        var model = root.resolve(MODEL_FILE);
        Files.createDirectories(model.getParent());
        Files.write(model, emptyScene());
        var digest = digest(model);
        write(root, "Models/Rabbit.json", 4, 1, """
                "file":"%s", "origin":{"creator":"JAdventure test fixture", "license":"MIT",
                "source":"Generated in this test", "sha256":"%s"}
                """.formatted(MODEL_FILE, digest));
        write(root, "Features/Pursuit.json", 5, 1, """
                "kind":"npc", "values":{"behavior":"ROAM_MELEE", "chase":14}
                """);
        write(root, "LootTables/Rabbit.json", 6, 1, """
                "independentRolls":[{"item":"item:Fur", "chanceBp":3300, "count":1}]
                """);
        writeItem(root, "Items/Fur.json", 7, "Testfell");
        write(root, RABBIT, 3, 1, """
                "name":{"de":"Testhase"}, "features":["feature:Pursuit"], "range":1,
                "model":"model:Rabbit", "loot":"loot:Rabbit"
                """);
        return Map.of(MODEL_FILE, digest);
    }

    /** Builds a complete GLB 2.0 container with an empty original scene and no external URI.
     * @return a fresh buffer with the model bytes
     */
    private static byte[] emptyScene() {
        var json = "{\"asset\":{\"version\":\"2.0\"},\"scenes\":[{}],\"scene\":0}".getBytes(StandardCharsets.UTF_8);
        int padding = (4 - json.length % 4) % 4;
        var result = ByteBuffer.allocate(20 + json.length + padding).order(ByteOrder.LITTLE_ENDIAN);
        result.putInt(0x46546C67).putInt(2).putInt(result.capacity());
        result.putInt(json.length + padding).putInt(0x4E4F534A).put(json);
        while (result.hasRemaining()) result.put((byte) ' ');
        return result.array();
    }

    /** Writes one material fixture independent of other definitions.
     * @param root project root
     * @param path relative item path
     * @param number identity suffix
     * @param name German test label
     * @throws IOException if the fixture cannot be written
     */
    private static void writeItem(Path root, String path, int number, String name) throws IOException {
        write(root, path, number, 1, "\"name\":{\"de\":\"%s\"}, \"type\":\"MATERIAL\", \"sellCopper\":1".formatted(name));
    }

    /** Writes a level with an optional original flat-colour texture on its map.
     * @param root project root
     * @param revision level definition revision
     * @param radius placement radius in metres
     * @param seconds replacement interval in seconds
     * @param textured whether this branch includes a physical texture
     * @throws IOException if the map, level or texture cannot be written
     */
    private static void writeLevel(Path root, long revision, int radius, int seconds, boolean textured) throws IOException {
        var mapFields = "\"size\":[32,32], \"cellMeters\":1, \"chunkSize\":32, \"seed\":9, \"theme\":\"Test\"";
        if (textured) {
            var file = root.resolve(TEXTURE_FILE);
            Files.createDirectories(file.getParent());
            var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) image.setRGB(x, y, 0x7d6948);
            }
            if (!ImageIO.write(image, "png", file.toFile())) throw new IOException("No PNG fixture writer");
            write(root, "Terrain/Path.json", 9, 1, """
                    "walkable":true,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"FIRM"
                    """);
            mapFields += ", \"path\":{\"terrain\":\"terrain:Path\",\"texture\":\"%s\"}".formatted(TEXTURE_FILE);
        }
        write(root, "Maps/Glade.json", 10, 1, mapFields);
        write(root, LEVEL, 11, revision, """
                "name":{"de":"Lichtung"}, "map":"map:Glade", "visibility":"PUBLIC",
                "points":{"Arrival":[4,6], "Revival":[4,7]}, "reviveAt":"Revival",
                "areas":[{"key":"meadow", "npc":"npc:Animals/Rabbit", "center":[18,19], "radius":%d,
                          "count":2, "levels":[1], "respawn":{"dynamic":false,"seconds":%d}}]
                """.formatted(radius, seconds));
    }

    /** Retrieves a fixture definition by its stable identity.
     * @param entries candidate or packaged definitions
     * @param number identity suffix expected in the given list
     * @return the matching definition
     */
    private static WorldProject.Definition definition(List<WorldProject.Definition> entries, int number) {
        return entries.stream().filter(entry -> entry.id().equals(id(number))).findFirst().orElseThrow();
    }

    /** Constructs a unique, reproducible fixture identity.
     * @param number sequential fixture number
     * @return definition UUID
     */
    private static UUID id(int number) {
        return new UUID(0xa120000000004000L, Long.MIN_VALUE | number);
    }

    /** Writes a fixture definition with the common metadata envelope.
     * @param root project root
     * @param path relative definition path
     * @param number identity suffix of the definition
     * @param revision positive authored revision
     * @param fields the authored object properties
     * @throws IOException if the directory or file cannot be written
     */
    private static void write(Path root, String path, int number, long revision, String fields) throws IOException {
        var file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"format\":1, \"id\":\"%s\", \"revision\":%d, %s}".formatted(id(number), revision, fields));
    }

    /** Computes the approved digest from the original fixture bytes.
     * @param path exact file to hash
     * @return lowercase SHA-256 digest
     * @throws IOException if the media fixture cannot be read
     */
    private static String digest(Path path) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Required SHA-256 digest unavailable", unavailable);
        }
    }
}
