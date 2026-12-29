package de.jadventure.world.content;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks effective authoring values, provenance and diagnostics over disposable project files. */
@Tag("JADV-179") @Tag("JADV-180")
final class ContentGraphTest {
    /** Temporary project directory with no account data. */
    @TempDir Path directory;

    /** Creates no state outside the temporary directory. */
    ContentGraphTest() {}

    /** Writes the root manifest and its fixture profile.
     * @throws IOException if a temporary fixture cannot be prepared
     */
    @BeforeEach
    void writeWorld() throws IOException {
        write("World.json", 1, """
                "name":{"de":"Probewelt"}, "defaultLocale":"de",
                "balance":"balancing:Start", "currency":"COPPER"
                """);
        write("Balancing/Start.json", 2, """
                "combat":{"damageStep":0.05,"cap":0.3},
                "experience":{"perLevel":5,"partyBonus":0.2,"step":0.1,"cap":1.5,"gapFree":5,"gapStep":0.1},
                "partyRadius":30, "spawn":{"lookbackSeconds":300,"restSeconds":3,"divisor":"HUNTING_UNITS"},
                "returnHome":{"healthFractionPerSecond":0.25,"blockedSeconds":1},
                "items":{"pointsPerLevel":10,"slotFactor":{"ONE_HAND":1},"blockPointsPerBudgetUnit":0.25,
                         "intrinsicCount":{"GRAY":0,"WHITE":0,"GREEN":1,"BLUE":2,"SILVER":3,"GOLD":4},"additionalLimit":1}
                """);
    }

    /** Preserves the winning source after each layer of resolution and finds indirect uses.
     * @throws IOException if a temporary fixture cannot be written or read
     */
    @Test
    void resolvesLayersAndReportsTransitiveUses() throws IOException {
        write("NPCs/Animals/Base.json", 10, """
                "abstract":true, "behavior":"ROAM_MELEE", "range":1, "radius":8, "roam":2
                """);
        write("Features/Pursuit.json", 11, """
                "kind":"npc", "values":{"radius":10, "chase":16}
                """);
        write("Features/Alert.json", 12, """
                "kind":"npc", "values":{"radius":12, "range":3}
                """);
        write("NPCs/Animals/Rabbit.json", 13, """
                "extends":"npc:Animals/Base", "features":["feature:Pursuit", "Alert"], "abstract":false,
                "name":{"de":"Testhase"}, "range":4
                """);
        writeMap();
        write("Levels/Glade.json", 15, """
                "name":{"de":"Lichtung"}, "map":"map:Glade", "visibility":"PUBLIC",
                "points":{"Arrival":[4,6], "Revival":[4,7]}, "reviveAt":"Revival",
                "areas":[{"key":"meadow", "npc":"npc:Animals/Rabbit", "center":[18,19], "radius":5,
                          "count":2, "levels":[1], "respawn":{"dynamic":false,"seconds":30}, "overrides":{"range":5}}]
                """);

        var graph = graph();
        assertTrue(graph.problems().isEmpty(), () -> graph.problems().toString());
        var rabbit = graph.effective(id(13));
        assertField(rabbit, "helpers", 0, "defaults");
        assertField(rabbit, "roam", 2, "NPCs/Animals/Base.json");
        assertField(rabbit, "chase", 16, "Features/Pursuit.json");
        assertField(rabbit, "radius", 12, "Features/Alert.json");
        assertField(rabbit, "range", 4, "NPCs/Animals/Rabbit.json");
        var placed = graph.placement(id(15), "meadow").orElseThrow();
        assertField(placed, "range", 5, "Levels/Glade.json areas[0].overrides");
        assertField(placed, "radius", 12, "Features/Alert.json");
        assertTrue(graph.uses(id(10)).stream().anyMatch(use -> use.contains("NPCs/Animals/Rabbit.json")));
        assertTrue(graph.uses(id(10)).stream().anyMatch(use -> use.contains("Levels/Glade.json")));
    }

    /** Replacing, appending and removing affect only the targeted inherited list.
     * @throws IOException if a temporary fixture cannot be written or read
     */
    @Test
    void appliesListOperationsIndependently() throws IOException {
        write("Terrain/Base.json", 20, """
                "walkable":true, "speedFactor":1, "blocksVision":false, "noise":1, "surface":"FIRM",
                "allowedDecoration":["PEBBLE","TWIG"]
                """);
        write("Terrain/Replace.json", 21, """
                "extends":"terrain:Base", "lists":{"allowedDecoration":{"replace":["STONE"]}}
                """);
        write("Terrain/Append.json", 22, """
                "extends":"terrain:Base", "lists":{"allowedDecoration":{"append":["LEAF","PINE"]}}
                """);
        write("Terrain/Remove.json", 23, """
                "extends":"terrain:Base", "lists":{"allowedDecoration":{"remove":["PEBBLE"]}}
                """);

        var graph = graph();
        assertTrue(graph.problems().isEmpty(), () -> graph.problems().toString());
        assertEquals(List.of("PEBBLE", "TWIG"), decoration(graph.effective(id(20))));
        assertEquals(List.of("STONE"), decoration(graph.effective(id(21))));
        assertEquals(List.of("PEBBLE", "TWIG", "LEAF", "PINE"), decoration(graph.effective(id(22))));
        assertEquals(List.of("TWIG"), decoration(graph.effective(id(23))));
    }

    /** Reciprocal travel does not count as a cyclic inheritance relation.
     * @throws IOException if a temporary fixture cannot be written or read
     */
    @Test
    void allowsReciprocalLevelLinks() throws IOException {
        writeMap();
        write("Levels/Glade.json", 15, """
                "name":{"de":"Lichtung"}, "map":"map:Glade", "visibility":"PUBLIC",
                "points":{"Arrival":[4,6], "Revival":[4,7]}, "reviveAt":"Revival",
                "exit":{"rect":[29,8,31,9], "to":"level:Second#Arrival", "trigger":"OWN_ENTRY"}
                """);
        write("Levels/Second.json", 16, """
                "name":{"de":"Zweite Lichtung"}, "map":"map:Glade", "visibility":"PUBLIC",
                "points":{"Arrival":[5,7], "Revival":[4,7]}, "reviveAt":"Revival",
                "exit":{"rect":[29,8,31,9], "to":"level:Glade#Arrival", "trigger":"OWN_ENTRY"}
                """);

        var graph = graph();
        assertTrue(graph.problems().isEmpty(), () -> graph.problems().toString());
        assertTrue(graph.uses(id(15)).stream().anyMatch(use -> use.contains("Levels/Second.json")));
        assertTrue(graph.uses(id(16)).stream().anyMatch(use -> use.contains("Levels/Glade.json")));
    }

    /** Reports independent invalid dependencies in one read while preserving the original files.
     * @throws IOException if a temporary fixture cannot be written or read
     */
    @Test
    void aggregatesInvalidGraphWithoutChangingSource() throws IOException {
        write("NPCs/CycleA.json", 30, """
                "name":{"de":"Test A"}, "extends":"npc:CycleB", "behavior":"ROAM_MELEE"
                """);
        write("NPCs/CycleB.json", 31, """
                "name":{"de":"Test B"}, "extends":"npc:CycleA", "behavior":"ROAM_MELEE"
                """);
        write("NPCs/BadBehavior.json", 32, """
                "name":{"de":"Test C"}, "behavior":"UNREGISTERED"
                """);
        write("NPCs/Abstract.json", 33, """
                "abstract":true, "behavior":"ROAM_MELEE"
                """);
        writeMap();
        var level = write("Levels/Glade.json", 15, """
                "name":{"de":"Lichtung"}, "map":"map:Glade", "visibility":"PUBLIC",
                "points":{"Arrival":[4,6], "Revival":[4,7]}, "reviveAt":"Revival",
                "areas":[{"key":"abstract", "npc":"npc:Abstract", "center":[9,10], "radius":2,
                          "count":1, "levels":[1], "respawn":{"dynamic":false,"seconds":30}},
                         {"key":"missing", "npc":"npc:Missing", "center":[18,19], "radius":3,
                          "count":1, "levels":[1], "respawn":{"dynamic":false,"seconds":30}}]
                """);
        var original = Files.readAllBytes(level);

        var problems = graph().problems();
        assertTrue(problems.stream().anyMatch(message -> message.contains("CycleA") && message.contains("CycleB")),
                problems::toString);
        assertProblem(problems, "NPCs/BadBehavior.json", "behavior");
        assertProblem(problems, "Levels/Glade.json", "areas[0]");
        assertProblem(problems, "Levels/Glade.json", "areas[1]");
        assertArrayEquals(original, Files.readAllBytes(level));
    }

    /** Loads and analyzes the current fixture files.
     * @return the checked graph
     * @throws IOException if a definition cannot be loaded
     */
    private ContentGraph graph() throws IOException {
        return ContentGraph.check(WorldProject.read(directory));
    }

    /** Asserts the integer value and the identifying part of its declaration source.
     * @param effective evaluated definition or placement
     * @param field field under test
     * @param number expected integer value
     * @param source expected declaration path or default source
     */
    private static void assertField(ContentGraph.Effective effective, String field, int number, String source) {
        assertEquals(number, effective.values().path(field).asInt(Integer.MIN_VALUE), field);
        assertTrue(effective.origins().getOrDefault(field, "").contains(source), effective.origins()::toString);
    }

    /** Reads the ordered decoration list from an evaluated terrain definition.
     * @param effective evaluated terrain
     * @return decorations in application order
     */
    private static List<String> decoration(ContentGraph.Effective effective) {
        var decorations = new ArrayList<String>();
        effective.values().path("allowedDecoration").forEach(value -> decorations.add(value.asText()));
        return decorations;
    }

    /** Asserts that a diagnostic identifies an exact source and its field.
     * @param problems collected diagnostics
     * @param path expected definition path
     * @param field expected field down to the placement index when applicable
     */
    private static void assertProblem(List<String> problems, String path, String field) {
        assertTrue(problems.stream().anyMatch(message -> message.contains(path) && message.contains(field)),
                problems::toString);
    }

    /** Writes a shared map for the level fixtures.
     * @throws IOException if the map fixture cannot be written
     */
    private void writeMap() throws IOException {
        write("Maps/Glade.json", 14, """
                "size":[32,32], "cellMeters":1, "chunkSize":32, "seed":9, "theme":"Test"
                """);
    }

    /** Constructs a unique, reproducible fixture identity.
     * @param number sequential fixture number
     * @return definition UUID
     */
    private static UUID id(int number) {
        return new UUID(0xa119000000004000L, Long.MIN_VALUE | number);
    }

    /** Writes a fixture definition with the common metadata envelope.
     * @param path relative project path
     * @param number identity suffix of the definition
     * @param fields the authored object properties
     * @return the written file
     * @throws IOException if the directory or file cannot be written
     */
    private Path write(String path, int number, String fields) throws IOException {
        var file = directory.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "{\"format\":1, \"id\":\"%s\", \"revision\":1, %s}".formatted(id(number), fields));
    }
}
