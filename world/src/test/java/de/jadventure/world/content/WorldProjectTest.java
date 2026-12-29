package de.jadventure.world.content;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static de.jadventure.world.content.WorldProject.Kind.LEVELS;
import static de.jadventure.world.content.WorldProject.Kind.NPCS;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises file discovery, stable identities and structural diagnostics of an authoring project. */
@Tag("JADV-179")
final class WorldProjectTest {
    /** A disposable project root with no real game state or assets. */
    @TempDir Path directory;

    /** Stable identity of the synthetic rabbit. */
    private static final UUID RABBIT = UUID.fromString("a1180000-0000-4000-8000-000000000103");

    /** Original relative path of the synthetic rabbit. */
    private static final String RABBIT_PATH = "NPCs/Animals/Rabbit.json";

    /** Compact fixture with intentionally unordered properties. */
    private static final String RABBIT_JSON = """
            {"roam": 4, "revision": 1, "name": {"de": "Testhase"},
             "format": 1, "id": "%s", "behavior": "ROAM_MELEE",
             "chase": 10, "range": 1, "aggro": "RETALIATE"}
            """.formatted(RABBIT);

    /** Tests construct a new temporary project for each case. */
    WorldProjectTest() {}

    /** Writes the minimum world header and its local reference profile.
     * @throws IOException if a temporary fixture cannot be written
     */
    @BeforeEach
    void writeWorld() throws IOException {
        write("World.json", """
                {"format":1, "id":"a1180000-0000-4000-8000-000000000101", "revision":1,
                 "name":{"de":"Probewelt"}, "defaultLocale":"de",
                 "balance":"balancing:Start", "currency":"COPPER"}
                """);
        write("Balancing/Start.json", """
                {"format":1, "id":"a1180000-0000-4000-8000-000000000102", "revision":1,
                 "combat":{"damageStep":0.05,"cap":0.3},
                 "experience":{"perLevel":5,"partyBonus":0.2,"step":0.1,"cap":1.5,"gapFree":5,"gapStep":0.1},
                 "partyRadius":30, "spawn":{"lookbackSeconds":300,"restSeconds":3,"divisor":"HUNTING_UNITS"},
                 "returnHome":{"healthFractionPerSecond":0.25,"blockedSeconds":1},
                 "items":{"pointsPerLevel":10,"slotFactor":{"ONE_HAND":1},"blockPointsPerBudgetUnit":0.25,
                          "intrinsicCount":{"GRAY":0,"WHITE":0,"GREEN":1,"BLUE":2,"SILVER":3,"GOLD":4},"additionalLimit":1}}
                """);
    }

    /** Source path and definition identity remain independent when an author moves the file.
     * @throws IOException if a fixture cannot be written, moved or read
     */
    @Test
    void discoversNewAndMovedFilesByIdentity() throws IOException {
        assertTrue(WorldProject.read(directory).definition(RABBIT).isEmpty());
        var source = write(RABBIT_PATH, RABBIT_JSON);
        var original = WorldProject.read(directory).definition(RABBIT).orElseThrow();
        assertEquals(NPCS, original.kind());
        assertEquals(RABBIT_PATH, original.path());

        var movedPath = "NPCs/Glade/MeadowRabbit.json";
        var target = directory.resolve(movedPath);
        Files.createDirectories(target.getParent());
        Files.move(source, target);

        var movedProject = WorldProject.read(directory);
        var moved = movedProject.definition(RABBIT).orElseThrow();
        assertEquals(original.id(), moved.id());
        assertEquals(original.revision(), moved.revision());
        assertEquals(movedPath, moved.path());
        assertEquals(original.data(), moved.data());
        assertTrue(movedProject.definitions().stream().noneMatch(definition -> definition.path().equals(RABBIT_PATH)));
        assertThrows(IllegalArgumentException.class, () -> movedProject.resolve(NPCS, "npc:Animals/Rabbit"));
    }

    /** Both conflicting file paths are visible when two definitions share an identity.
     * @throws IOException if either fixture cannot be written
     */
    @Test
    void reportsBothPathsForDuplicateIdentity() throws IOException {
        var duplicatePath = "NPCs/Meadow/Copy.json";
        write(RABBIT_PATH, RABBIT_JSON);
        write(duplicatePath, RABBIT_JSON);

        var problem = assertThrows(IOException.class, () -> WorldProject.read(directory)).getMessage();
        assertTrue(problem.contains(RABBIT_PATH), () -> problem);
        assertTrue(problem.contains(duplicatePath), () -> problem);
    }

    /** Context and an explicit prefix resolve to the same target, including an opaque level fragment.
     * @throws IOException if the fixture cannot be written or read
     */
    @Test @Tag("JADV-183")
    void resolvesTypedReferencesAndPreservesLevelFragments() throws IOException {
        write(RABBIT_PATH, RABBIT_JSON);
        write("Maps/West/Glade.json", """
                {"format":1, "id":"a1180000-0000-4000-8000-000000000104", "revision":1,
                 "size":[32,32], "cellMeters":1, "chunkSize":32, "seed":9, "theme":"Test"}
                """);
        write("Levels/West/Glade.json", """
                {"format":1, "id":"a1180000-0000-4000-8000-000000000105", "revision":1,
                 "name":{"de":"Lichtung"}, "map":"map:West/Glade", "visibility":"PUBLIC",
                 "points":{"Arrival":[4,6], "Revival":[4,7]}, "reviveAt":"Revival"}
                """);
        var project = WorldProject.read(directory);

        assertEquals(RABBIT, project.resolve(NPCS, "Animals/Rabbit").definition().id());
        assertEquals(RABBIT, project.resolve(NPCS, "npc:Animals/Rabbit").definition().id());
        assertThrows(IllegalArgumentException.class, () -> project.resolve(NPCS, "map:Animals/Rabbit"));

        var explicit = project.resolve(LEVELS, "level:West/Glade#Arrival");
        var contextual = project.resolve(LEVELS, "West/Glade#Arrival");
        var meters = project.resolve(LEVELS, "level:West/Glade#4,6");
        assertEquals("Levels/West/Glade.json", explicit.definition().path());
        assertEquals(explicit.definition().id(), contextual.definition().id());
        assertEquals(explicit.definition().id(), meters.definition().id());
        assertEquals("Arrival", explicit.fragment());
        assertEquals("Arrival", contextual.fragment());
        assertEquals("4,6", meters.fragment());
    }

    /** A single read locates format, type and required default-language violations across files.
     * @throws IOException if a temporary fixture cannot be written
     */
    @Test
    void reportsStructuralErrorsWithFileAndField() throws IOException {
        write("NPCs/BadFormat.json", RABBIT_JSON.replace("\"format\": 1", "\"format\": 2"));
        write("NPCs/BadType.json", RABBIT_JSON.replace(RABBIT.toString(), "a1180000-0000-4000-8000-000000000106")
                .replace("\"revision\": 1", "\"revision\": \"one\""));
        write("NPCs/MissingGerman.json", RABBIT_JSON.replace(RABBIT.toString(), "a1180000-0000-4000-8000-000000000107")
                .replace("\"de\": \"Testhase\"", "\"en\": \"Test rabbit\""));

        var error = assertThrows(IOException.class, () -> WorldProject.read(directory));
        assertDiagnostic(error, "NPCs/BadFormat.json", "format");
        assertDiagnostic(error, "NPCs/BadType.json", "revision");
        assertDiagnostic(error, "NPCs/MissingGerman.json", "name");
    }

    /** After one canonical save the reloaded definition renders to the same bytes and values.
     * @throws IOException if a temporary fixture cannot be written, saved or read
     */
    @Test @Tag("JADV-180")
    void savesStableBytesAcrossRereads() throws IOException {
        var file = write(RABBIT_PATH, RABBIT_JSON);
        var project = WorldProject.read(directory);
        var first = project.definition(RABBIT).orElseThrow();
        project.save(first);
        var canonical = Files.readAllBytes(file);

        var reopened = WorldProject.read(directory);
        var second = reopened.definition(RABBIT).orElseThrow();
        reopened.save(second);

        assertArrayEquals(canonical, Files.readAllBytes(file));
        assertEquals(first.data(), second.data());
        var detached = second.data();
        detached.remove("name");
        assertFalse(second.data().path("name").isMissingNode());
    }

    /** The bundled draft is readable and discovers additions in a disposable copy.
     * @throws IOException if a file cannot be copied, added or read
     */
    @Test
    void opensBundledAuthoringDirectory() throws IOException {
        var sample = Path.of("..", "content", "JAdventure");
        try (var files = Files.walk(sample)) {
            for (var file : files.filter(Files::isRegularFile).toList()) {
                var target = directory.resolve(sample.relativize(file));
                Files.createDirectories(target.getParent());
                Files.copy(file, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
        var original = WorldProject.read(directory);
        write(RABBIT_PATH, RABBIT_JSON);
        var expanded = WorldProject.read(directory);
        assertEquals(original.definitions().size() + 1, expanded.definitions().size());
        assertEquals(RABBIT, expanded.resolve(NPCS, "npc:Animals/Rabbit").definition().id());
    }

    /** Retains the settings for the future reset modes as authoring data.
     * @throws IOException if an encounter cannot be written or read
     */
    @Test @Tag("JADV-204")
    void readsEncounterSettings() throws IOException {
        write("Encounters/Test.json", """
                {"format":1, "id":"a1180000-0000-4000-8000-000000000108", "revision":1,
                 "lock":"INSTANCE_WHILE_ACTIVE", "reset":"RECREATE", "summonReward":"NONE"}
                """);
        var encounter = WorldProject.read(directory).resolve(WorldProject.Kind.ENCOUNTERS, "encounter:Test");
        assertEquals("INSTANCE_WHILE_ACTIVE", encounter.definition().data().path("lock").asText());
        assertEquals("RECREATE", encounter.definition().data().path("reset").asText());
    }

    /** Saving a stale snapshot cannot replace an external edit or reuse a revision.
     * @throws IOException if a temporary project cannot be prepared
     */
    @Test @Tag("JADV-180")
    void refusesStaleSourcesAndReusedRevisions() throws IOException {
        var file = write(RABBIT_PATH, RABBIT_JSON);
        var project = WorldProject.read(directory);
        var definition = project.definition(RABBIT).orElseThrow();
        var changed = definition.data().put("roam", 5);
        var sameRevision = new WorldProject.Definition(NPCS, RABBIT, 1, RABBIT_PATH, changed);
        assertDiagnostic(assertThrows(IOException.class, () -> project.save(sameRevision)), RABBIT_PATH, "revision");

        var updated = new WorldProject.Definition(NPCS, RABBIT, 2, RABBIT_PATH, changed.put("revision", 2));
        String external = RABBIT_JSON.replace("\"roam\": 4", "\"roam\": 7");
        Files.writeString(file, external);
        assertDiagnostic(assertThrows(IOException.class, () -> project.save(updated)), RABBIT_PATH, "source changed");
        assertEquals(external, Files.readString(file));
    }

    /** Dialogue lines use a localized object and retain their default language.
     * @throws IOException if a temporary project cannot be prepared
     */
    @Test @Tag("JADV-179")
    void readsLocalizedDialogue() throws IOException {
        var file = write("Dialogs/Cook.json", """
                {"format":1, "id":"a1180000-0000-4000-8000-000000000109", "revision":1,
                 "quest":"quest:Soup", "texts":{"de":{"offer":"Hasensuppe", "complete":"Danke"}}}
                """);
        var dialog = WorldProject.read(directory).resolve(WorldProject.Kind.DIALOGS, "Cook");
        assertEquals("Hasensuppe", dialog.definition().data().at("/texts/de/offer").asText());
        Files.writeString(file, Files.readString(file).replace("\"de\":", "\"en\":"));
        assertDiagnostic(assertThrows(IOException.class, () -> WorldProject.read(directory)), "Dialogs/Cook.json", "texts.de");
    }

    /** Asserts that a diagnostic identifies one offending field in its source file.
     * @param error failed aggregate read
     * @param path expected relative source path
     * @param field expected name of the offending field
     */
    private static void assertDiagnostic(IOException error, String path, String field) {
        assertTrue(error.getMessage().lines().anyMatch(line -> line.contains(path) && line.contains(field)),
                error::getMessage);
    }

    /** Adds one file under the temporary project root.
     * @param path relative project path
     * @param json original fixture text
     * @return the resulting file
     * @throws IOException if the directory or file cannot be written
     */
    private Path write(String path, String json) throws IOException {
        var file = directory.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, json);
    }
}
