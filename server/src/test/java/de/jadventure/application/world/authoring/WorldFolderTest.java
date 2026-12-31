package de.jadventure.application.world.authoring;

import de.jadventure.business.world.area.Map;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise validation, renaming and complete package publication of local world folders.
 *
 * <p>Track stable identities through reference renames and round trips. Corrupt media, incompatible definitions,
 * competing output paths and oversized inputs are rejected without modifying the source.</p>
 */
final class WorldFolderTest {
    /** Original world package used for the authoring examples. */
    private static final Path FIXTURE = Path.of("src/test/resources/world-folder");
    /** Typed map address opened by the example. */
    private static final WorldAddress MAP = new WorldAddress("map:uferprobe");
    /** Definition of a placed NPC and parent of another NPC template. */
    private static final WorldAddress WATCH = new WorldAddress("npc:wache");
    /** Relative media file covered by the manifest. */
    private static final Path IMAGE = Path.of("media/ufer-skizze.svg");
    /** Temporary root for independent source and destination packages. */
    @TempDir
    Path directory;

    /**
     * Load original V2 terrain, behavior and item templates through a private runtime directory.
     * @throws IOException if a world cannot be loaded
     */
    @Test
    @Tag("JADV-223")
    void opensAnIsolatedWorldWithEffectiveNpcAndGroundState() throws IOException {
        var root = copy("source");
        var catalog = WorldFolder.read(root.resolve("World.json"));
        var first = catalog.open(MAP);
        var second = catalog.open(MAP);
        assertEquals(4, first.map().width());
        assertFalse(first.isCellOpen(new Map.Cell(3, 1)));
        assertEquals(2, first.npcs().size());
        assertEquals("Torwache", first.npcs().get(1).name());
        assertEquals(24, first.npcs().get(1).maxHealth());
        assertEquals(BigInteger.valueOf(3), first.npcs().get(1).behavior().orElseThrow().reference()
                .parameters().require("checksBeforeAlert", BigInteger.class));
        var firstPiece = first.findSites().getFirst().piece().orElseThrow();
        assertEquals("3/20", firstPiece.stackSize());
        assertNotEquals(firstPiece.pieceId(), second.findSites().getFirst().piece().orElseThrow().pieceId());
        assertTrue(command("open", root.toString(), MAP.value()).contains("2 NPCs, 1 find sites"));
    }

    /**
     * Diagnose missing and incompatible targets, duplicate declarations and malformed geometry.
     * @throws IOException if a fixture cannot be prepared
     */
    @Test
    @Tag("JADV-223")
    void reportsMissingAmbiguousAndMistypedDefinitions() throws IOException {
        Path missing = copy("missing");
        edit(missing.resolve("definitions/map~uferprobe.json"), map ->
                map.put("itemPlacements", List.of(placement("item:flusskiesel"))));
        assertDiagnostic(missing, "Cannot resolve template item:flusskiesel");

        Path duplicate = copy("duplicate");
        edit(duplicate.resolve("World.json"), manifest -> {
            var entries = new ArrayList<>(new AttributeMap(manifest).requireList("definitions", AttributeMap.class));
            entries.add(entries.getFirst());
            manifest.put("definitions", entries);
        });
        assertDiagnostic(duplicate, "Duplicate definition ID: map:uferprobe");

        Path duplicateUuid = copy("duplicate-uuid");
        edit(duplicateUuid.resolve("World.json"), manifest -> {
            var entries = new ArrayList<>(new AttributeMap(manifest).requireList("definitions", AttributeMap.class));
            var conflicting = new LinkedHashMap<>(entries.getLast().values());
            conflicting.put("uuid", entries.getFirst().require("uuid", String.class));
            entries.set(entries.size() - 1, new AttributeMap(conflicting));
            manifest.put("definitions", entries);
        });
        assertDiagnostic(duplicateUuid, "Duplicate definition UUID");

        Path wrong = copy("wrong-type");
        edit(wrong.resolve("definitions/item~kiesel.json"), item ->
                item.put("class", "de.jadventure.business.world.npc.NpcTemplate"));
        assertDiagnostic(wrong, "Wrong type for item:kiesel");

        Path terrain = copy("invalid-terrain");
        edit(terrain.resolve("definitions/map~uferprobe.json"), map ->
                map.put("terrain", List.of(new AttributeMap(java.util.Map.of("x", 0, "y", 0, "rows", List.of("????"))))));
        assertDiagnostic(terrain, "Invalid terrain chunk rows");

        Path behavior = copy("invalid-behavior");
        edit(behavior.resolve("definitions/npc~wache.json"), npc -> npc.put("behavior",
                new AttributeMap(java.util.Map.of("id", "npc-behavior:unknown", "parameters",
                        new AttributeMap(java.util.Map.of())))));
        assertDiagnostic(behavior, "Unknown NPC behavior: npc-behavior:unknown");
    }

    /**
     * Check effective inheritance errors before the normal server tries to create an area.
     * @throws IOException if a fixture cannot be prepared
     */
    @Test
    @Tag("JADV-223")
    void reportsActualTemplateCyclesAndWrongParentKinds() throws IOException {
        Path cycle = copy("cycle");
        edit(cycle.resolve("definitions/npc~wache.json"), attributes -> attributes.put("extends", "npc:torwache"));
        assertDiagnostic(cycle, "Definition inheritance cycle: npc:torwache -> npc:wache -> npc:torwache");

        Path wrong = copy("wrong-parent");
        edit(wrong.resolve("definitions/npc~torwache.json"), attributes -> attributes.put("extends", "item:kiesel"));
        assertDiagnostic(wrong, "Invalid parent reference in npc:torwache");
        assertDiagnostic(wrong, "found item:kiesel");

        Path absent = copy("missing-parent");
        edit(absent.resolve("definitions/npc~torwache.json"), attributes -> attributes.put("extends", "npc:fehlt"));
        assertDiagnostic(absent, "Missing parent npc:fehlt referenced by npc:torwache");
    }

    /**
     * Reject a dangling destination and keep links valid when renaming the target map.
     * @throws IOException if the fixture or export cannot be written
     */
    @Test
    @Tag("JADV-230")
    @Tag("JADV-230/A")
    void validatesAndRenamesAuthoredPublicLinks() throws IOException {
        var source = copy("travel-source");
        var harbor = new WorldAddress("map:hafen");
        var sourceMap = source.resolve("definitions/map~uferprobe.json");
        var destination = source.resolve("definitions").resolve(harbor.filename());
        var original = JsonAttributeStore.readAttributes(sourceMap);
        edit(sourceMap, body -> body.put("transitions", List.of(new AttributeMap(java.util.Map.of(
                "name", "hafen", "source", original.require("start", AttributeMap.class),
                "destination", "zone:hafen", "entry", "start")))));
        assertDiagnostic(source, "map/hafen");
        var values = new LinkedHashMap<>(original.values());
        values.put("name", harbor.key());
        JsonAttributeStore.writeAttributes(destination, new AttributeMap(values));
        edit(source.resolve("World.json"), manifest -> {
            var definitions = new ArrayList<>(new AttributeMap(manifest).requireList("definitions", AttributeMap.class));
            definitions.add(new AttributeMap(java.util.Map.of("id", harbor.value(), "uuid",
                    "00000000-0000-0000-0000-000000000240", "origin", "JAdventure V2 test harbor",
                    "license", "MIT", "media", List.of())));
            manifest.put("definitions", definitions);
        });
        WorldFolder.read(source);
        var renamed = directory.resolve("travel-renamed");
        command("rename", source.toString(), harbor.value(), "map:anleger", renamed.toString());
        var exits = JsonAttributeStore.readAttributes(renamed.resolve("definitions/map~uferprobe.json"))
                .requireList("transitions", AttributeMap.class);
        assertEquals("zone:anleger", exits.getFirst().require("destination", String.class));
    }

    /**
     * Rename a definition without changing identity, changing both actual typed uses.
     * @throws IOException if a fixture cannot be read or published
     */
    @Test
    @Tag("JADV-223")
    void renamesTypedReferencesAndPreservesUuid() throws IOException {
        Path source = copy("source");
        Path renamed = directory.resolve("renamed");
        var before = WorldFolder.read(source);
        String report = command("rename", source.toString(), WATCH.value(), "npc:dorfwache", renamed.toString());
        assertTrue(report.contains("map:uferprobe.npcPlacements[stegwache].template -> npc:dorfwache"));
        assertTrue(report.contains("npc:torwache.extends -> npc:dorfwache"));
        var after = WorldFolder.read(renamed);
        var old = before.definitions().stream().filter(entry -> entry.address().equals(WATCH)).findFirst().orElseThrow();
        var updated = after.definitions().stream().filter(entry -> entry.address().value().equals("npc:dorfwache"))
                .findFirst().orElseThrow();
        assertEquals(old.identity(), updated.identity());
        assertEquals(old.origin(), updated.origin());
        assertEquals("Stegwache", updated.attributes().require("name", String.class));
        assertEquals(24, after.open(MAP).npcs().get(1).maxHealth());
        assertArrayEquals(Files.readAllBytes(source.resolve(IMAGE)), Files.readAllBytes(renamed.resolve(IMAGE)));
        assertTrue(command("compare", source.toString(), renamed.toString()).contains("npc:wache -> npc:dorfwache"));
        assertTrue(WorldFolder.read(source).differences(before).isEmpty());
    }

    /**
     * Reopen, compare and merge a complete package, retaining media provenance and exact contents.
     * @throws IOException if an authoring command cannot complete
     */
    @Test
    @Tag("JADV-223")
    void roundTripsAnExportAndImportsIndependentDefinitions() throws IOException {
        Path source = copy("target");
        Path exported = directory.resolve("exported");
        command("export", source.toString(), exported.toString());
        assertEquals("World packages match", command("compare", source.toString(), exported.toString()).strip());
        assertEquals(WorldFolder.read(source).media().getFirst().evidence(), WorldFolder.read(exported).media().getFirst().evidence());
        assertArrayEquals(Files.readAllBytes(source.resolve(IMAGE)), Files.readAllBytes(exported.resolve(IMAGE)));

        var incoming = exported;
        var extra = new WorldAddress("item:lehm");
        edit(incoming.resolve("World.json"), manifest -> {
            manifest.put("uuid", "00000000-0000-0000-0000-000000000099");
            var definitions = new ArrayList<>(new AttributeMap(manifest).requireList("definitions", AttributeMap.class));
            definitions.add(new AttributeMap(java.util.Map.of("id", extra.value(), "uuid",
                    "00000000-0000-0000-0000-000000000088", "origin", "JAdventure V2 test clay",
                    "license", "MIT", "media", List.of())));
            manifest.put("definitions", definitions);
        });
        var material = new LinkedHashMap<>(JsonAttributeStore.readAttributes(incoming.resolve("definitions/item~kiesel.json")).values());
        material.put("key", extra.key());
        material.put("name", "Lehm");
        JsonAttributeStore.writeAttributes(incoming.resolve("definitions").resolve(extra.filename()), new AttributeMap(material));

        Path imported = directory.resolve("imported");
        command("import", source.toString(), incoming.toString(), imported.toString());
        UUID targetId = WorldFolder.read(source).identity();
        assertEquals(targetId, WorldFolder.read(imported).identity());
        assertTrue(command("compare", source.toString(), imported.toString()).contains("Added definition item:lehm"));
        assertFalse(Files.exists(source.resolve("definitions").resolve(extra.filename())));
        assertArrayEquals(Files.readAllBytes(source.resolve(IMAGE)), Files.readAllBytes(imported.resolve(IMAGE)));
    }

    /**
     * Two publishers using an absent target race through exactly one complete directory rename.
     * @throws Exception if a fixture, concurrent publication or complete world read fails
     */
    @Test
    @Tag("JADV-223")
    void publishesOnlyOneCompleteWorldWhenTheProviderRequiresAnAbsentTarget() throws Exception {
        Path first = copy("first-staging");
        Path second = copy("second-staging");
        Path target = directory.resolve("new-world");
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var left = executor.submit(() -> tryPublishing(start, first, target));
            var right = executor.submit(() -> tryPublishing(start, second, target));
            start.countDown();
            assertNotEquals(left.get(5, TimeUnit.SECONDS), right.get(5, TimeUnit.SECONDS));
        }
        assertNotEquals(Files.exists(first), Files.exists(second));
        assertEquals(2, WorldFolder.read(target).open(MAP).npcs().size());
        assertArrayEquals(Files.readAllBytes(FIXTURE.resolve(IMAGE)), Files.readAllBytes(target.resolve(IMAGE)));
    }

    /**
     * Attempt the Windows publication strategy on a fixture remaining under the same test parent.
     * @param start releases both competing submissions
     * @param staging complete candidate directory
     * @param target common output that must be absent at the move
     * @return whether the move selected this candidate
     * @throws IOException if publication fails for a reason other than the competing target
     * @throws InterruptedException if the test worker is interrupted before attempting publication
     */
    private static boolean tryPublishing(CountDownLatch start, Path staging, Path target) throws IOException, InterruptedException {
        start.await();
        try {
            WorldFolder.moveToUnoccupiedDestination(staging, target);
            return true;
        } catch (IOException failure) {
            if (!failure.getMessage().contains("World output already exists")) {
                throw failure;
            }
            return false;
        }
    }

    /**
     * A bad package or publication target cannot modify the existing source or publish a partial result.
     * @throws IOException if fixture files cannot be prepared
     */
    @Test
    @Tag("JADV-223")
    void rejectsTamperedMediaAndConflictingProvenanceBeforeWriting() throws IOException {
        Path target = copy("target");
        Path incoming = copy("incoming");
        Path output = directory.resolve("output");
        var original = WorldFolder.read(target);
        byte[] manifest = Files.readAllBytes(target.resolve("World.json"));
        Files.writeString(incoming.resolve(IMAGE), "changed preview");
        assertThrows(IOException.class, () -> command("import", target.toString(), incoming.toString(), output.toString()));
        assertDiagnostic(incoming, "Media digest mismatch: ufer-skizze.svg");
        assertTrue(Files.notExists(output));

        String digest = WorldMedia.sha256(Files.readAllBytes(incoming.resolve(IMAGE)));
        edit(incoming.resolve("World.json"), content -> {
            var evidence = new LinkedHashMap<>(new AttributeMap(content).requireList("media", AttributeMap.class)
                    .getFirst().values());
            evidence.put("sha256", digest);
            content.put("media", List.of(new AttributeMap(evidence)));
        });
        WorldFolder.read(incoming);
        var conflict = assertThrows(IOException.class, () ->
                command("import", target.toString(), incoming.toString(), output.toString()));
        assertTrue(conflict.getMessage().contains("Conflicting media evidence"));
        assertTrue(Files.notExists(output));
        assertThrows(IOException.class, () -> command("export", target.toString(), target.toString()));
        assertArrayEquals(manifest, Files.readAllBytes(target.resolve("World.json")));
        assertTrue(original.differences(WorldFolder.read(target)).isEmpty());
    }

    /**
     * Refuse publication inside either input, also when the destination parent is a symlink.
     * @throws IOException if the test worlds or aliases cannot be created
     */
    @Test
    @Tag("JADV-223")
    void keepsEveryInputWorldUntouchedWhenSelectingAnOutput() throws IOException {
        Path target = copy("target");
        Path incoming = copy("incoming");
        Path alias = Files.createSymbolicLink(directory.resolve("alias"), target.resolve("definitions"));
        Path inputAlias = Files.createSymbolicLink(directory.resolve("input-alias"), target);
        Path nestedExport = alias.resolve("exported");
        Path nestedRename = target.resolve("definitions").resolve("renamed");
        Path nestedImport = incoming.resolve("definitions").resolve("imported");

        assertTrue(assertThrows(IOException.class, () -> command("export", inputAlias.toString(), nestedExport.toString()))
                .getMessage().contains("outside every input folder"));
        assertTrue(assertThrows(IOException.class, () -> command("rename", target.toString(), "npc:wache",
                "npc:dorfwache", nestedRename.toString())).getMessage().contains("outside every input folder"));
        assertTrue(assertThrows(IOException.class, () -> command("import", target.toString(), incoming.toString(),
                nestedImport.toString())).getMessage().contains("outside every input folder"));
        assertTrue(Files.notExists(nestedExport));
        assertTrue(Files.notExists(nestedRename));
        assertTrue(Files.notExists(nestedImport));
        assertTrue(WorldFolder.read(target).differences(WorldFolder.read(incoming)).isEmpty());

        Path existing = Files.createDirectory(directory.resolve("existing-empty"));
        var empty = Files.readAttributes(existing, BasicFileAttributes.class);
        assertThrows(IOException.class, () -> command("export", target.toString(), existing.toString()));
        assertEquals(empty.fileKey(), Files.readAttributes(existing, BasicFileAttributes.class).fileKey());
        try (var entries = Files.list(existing)) {
            assertEquals(0, entries.count());
        }
    }

    /**
     * Reject a file over its individual budget and a collection over its total budget.
     * @throws IOException if a temporary fixture cannot be prepared
     */
    @Test
    @Tag("JADV-223")
    void boundsMediaReadsBeforeCheckingDigests() throws IOException {
        Path oversized = copy("oversized");
        writeZeros(oversized.resolve(IMAGE), WorldMedia.MAX_FILE_BYTES + 1);
        assertDiagnostic(oversized, "Media file exceeds 16 MiB: ufer-skizze.svg");

        Path aggregate = copy("aggregate");
        String zeros = WorldMedia.sha256(new byte[WorldMedia.MAX_FILE_BYTES]);
        var extras = new ArrayList<AttributeMap>();
        for (int i = 0; i < WorldMedia.MAX_TOTAL_BYTES / WorldMedia.MAX_FILE_BYTES; i++) {
            String name = "extra-" + i + ".bin";
            writeZeros(aggregate.resolve("media").resolve(name), WorldMedia.MAX_FILE_BYTES);
            extras.add(new AttributeMap(java.util.Map.of("name", name, "sha256", zeros,
                    "origin", "synthetic zeroes", "license", "MIT", "scope", "offline")));
        }
        edit(aggregate.resolve("World.json"), manifest -> {
            var entries = new ArrayList<>(new AttributeMap(manifest).requireList("media", AttributeMap.class));
            entries.addAll(extras);
            manifest.put("media", entries);
        });
        assertDiagnostic(aggregate, "Total media exceeds 64 MiB");
    }

    /**
     * Create a synthetic file of the requested size without building it in test memory.
     * @param path file inside the test package
     * @param size byte count of the synthetic contents
     * @throws IOException if the file cannot be created
     */
    private static void writeZeros(Path path, int size) throws IOException {
        try (var file = new RandomAccessFile(path.toFile(), "rw")) {
            file.setLength(0);
            file.setLength(size);
        }
    }

    /**
     * Copy the original local fixtures into a disposable world directory.
     * @param name test-specific directory name
     * @return detached copy
     * @throws IOException if the copy fails
     */
    private Path copy(String name) throws IOException {
        Path target = directory.resolve(name);
        try (var files = Files.walk(FIXTURE)) {
            for (Path path : files.toList()) {
                var destination = target.resolve(FIXTURE.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectory(destination);
                } else {
                    Files.copy(path, destination);
                }
            }
        }
        return target;
    }

    /**
     * Change isolated authored attributes using the same codec as the tool.
     * @param path input file inside a disposable world
     * @param change requested mutation
     * @throws IOException if the file cannot be read or written
     */
    private static void edit(Path path, Consumer<java.util.Map<String, Object>> change) throws IOException {
        var attributes = new LinkedHashMap<>(JsonAttributeStore.readAttributes(path).values());
        change.accept(attributes);
        JsonAttributeStore.writeAttributes(path, new AttributeMap(attributes));
    }

    /**
     * Invoke the CLI and capture its human-readable result.
     * @param arguments CLI arguments
     * @return captured stdout
     * @throws IOException if the CLI reports a checked failure
     */
    private static String command(String... arguments) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            WorldFolderCli.run(arguments, output);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    /**
     * Verify that a package failure reports the concrete problem.
     * @param path invalid world folder
     * @param fragment expected detail of the error
     */
    private static void assertDiagnostic(Path path, String fragment) {
        IOException error = assertThrows(IOException.class, () -> WorldFolder.read(path));
        assertTrue(error.getMessage().contains(fragment), error.getMessage());
    }

    /**
     * Make a placement for a test reference to an otherwise unmodified map cell.
     * @param template typed template address
     * @return V2 placement attributes
     */
    private static AttributeMap placement(String template) {
        return new AttributeMap(java.util.Map.of("id", "diagnose", "template", template, "refillSeconds", 10,
                "position", new AttributeMap(java.util.Map.of("x", 0, "y", 2))));
    }
}
