package de.jadventure.application.world.authoring;

import de.jadventure.business.world.career.Profession;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Check every draft operation used by the graphical definition and comparison views.
 * The fixture and its export never open an active account or saved game.
 */
@Tag("JADV-239")
final class DefinitionWorkbenchTest {
    /** Stable ID of the fixture's original weapon. */
    private static final UUID BLADE = UUID.fromString("00000000-0000-0000-0000-000000000244");
    /** Stable ID of the linked definition created only inside this test. */
    private static final UUID CHILD = UUID.fromString("00000000-0000-0000-0000-000000000246");
    /** Fixture's balanced animal placement template. */
    private static final UUID FOX = UUID.fromString("00000000-0000-0000-0000-000000000243");

    /**
     * Follow inherited values and their origin before and after a typed rename, undo and redo.
     * @throws Exception if the checked test project cannot be constructed
     */
    @Test
    void resetsAnOverrideAndPreservesTabAndTypedLinkIdentity() throws Exception {
        var world = new WorldDraft(linkedCatalog());
        var editor = new DefinitionDraft(world);
        var local = field(editor, CHILD, "name");
        assertEquals("Custom Blade", local.local());
        assertEquals("Custom Blade", local.effective());
        assertEquals("Local V2 test exercise", local.origin());
        editor.reset(CHILD, "name");
        var inherited = field(editor, CHILD, "name");
        assertNull(inherited.local());
        assertEquals("Practice Blade", inherited.effective());
        assertEquals("item:practice-blade", inherited.owner());
        assertEquals("JAdventure V2 synthetic editor exercise", inherited.origin());

        var references = editor.rename(BLADE, "item:renamed-blade");
        assertTrue(references.stream().anyMatch(path -> path.contains("extends")), references.toString());
        assertTrue(references.stream().anyMatch(path -> path.contains("itemPlacements")), references.toString());
        assertEquals("item:renamed-blade", editor.definition(BLADE).address().value());
        assertEquals("item:renamed-blade", field(editor, CHILD, "name").owner());
        assertTrue(world.undo());
        assertEquals("item:practice-blade", field(editor, CHILD, "name").owner());
        assertTrue(world.undo());
        assertEquals("Custom Blade", field(editor, CHILD, "name").effective());
        assertTrue(world.redo());
        assertTrue(world.redo());
        assertEquals("item:renamed-blade", field(editor, CHILD, "name").owner());

        var current = world.catalog();
        assertThrows(IllegalArgumentException.class, () -> editor.set(CHILD, "key", "\"foreign\""));
        assertThrows(IOException.class, () -> editor.set(CHILD, "name", "\"valid\"} {\"ignored\": 0"));
        assertSame(current, world.catalog());
    }

    /**
     * Refuse export after an external source edit, without altering the checked draft or history.
     * @param directory isolated local source and destination parent
     * @throws Exception if test fixture files cannot be restored or written
     */
    @Test
    void externalConflictRetainsDraftAndBlocksPublication(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("source");
        Path output = directory.resolve("export");
        var original = linkedCatalog();
        WorldFolder.publish(original, input, java.util.List.of());
        var world = new WorldDraft(WorldFolder.read(input));
        var editor = new DefinitionDraft(world);
        editor.set(CHILD, "name", "\"Locally authored\"");
        var checked = world.catalog();
        var external = input.resolve("definitions/item~practice-blade.json");
        var changed = JsonAttributeStore.readAttributes(external);
        var values = new java.util.LinkedHashMap<>(changed.values());
        values.put("name", "Externally authored");
        JsonAttributeStore.writeAttributes(external, new AttributeMap(values));
        byte[] sourceBytes = Files.readAllBytes(external);

        IOException failure = assertThrows(IOException.class, () -> editor.export(Map.of(input, original), Set.of(input), output));
        assertTrue(failure.getMessage().contains("External conflict"));
        assertTrue(failure.getMessage().contains("item:practice-blade"));
        assertFalse(Files.exists(output));
        assertSame(checked, world.catalog());
        assertEquals("Locally authored", field(editor, CHILD, "name").local());
        assertTrue(world.undo());
        org.junit.jupiter.api.Assertions.assertArrayEquals(sourceBytes, Files.readAllBytes(external));
        assertEquals("Custom Blade", field(editor, CHILD, "name").effective());
    }

    /**
     * Treat only current imported definitions as source dependencies and keep path protection.
     * @param directory isolated import and export directories
     * @throws Exception if a fixture cannot be published or restored
     */
    @Test
    void importDependencyTracksUndoRedoAndNoOp(@TempDir Path directory) throws Exception {
        var original = linkedCatalog();
        var incoming = WorldFolder.read(Path.of(getClass().getResource("/graphical-world/World.json").toURI()));
        Path canonical = directory.toRealPath();
        Path source = canonical.resolve("import");
        Path duplicate = canonical.resolve("duplicate");
        WorldFolder.publish(incoming, source, java.util.List.of());
        WorldFolder.publish(incoming, duplicate, java.util.List.of());
        var world = new WorldDraft(original);
        world.merge(incoming, source);
        var combined = world.catalog();
        world.merge(incoming, duplicate);
        assertSame(combined, world.catalog());
        assertEquals(Map.of(source, incoming), world.importedInputs());

        var map = source.resolve("definitions/map~lantern-yard.json");
        var attributes = JsonAttributeStore.readAttributes(map);
        var changed = new java.util.LinkedHashMap<>(attributes.values());
        changed.remove("entries");
        JsonAttributeStore.writeAttributes(duplicate.resolve("definitions/map~lantern-yard.json"), new AttributeMap(changed));
        var editor = new DefinitionDraft(world);
        var protectedPaths = Set.of(source, duplicate);
        editor.export(world.importedInputs(), protectedPaths, directory.resolve("with-unchanged-required-import"));
        JsonAttributeStore.writeAttributes(map, new AttributeMap(changed));
        assertTrue(world.undo());
        assertTrue(world.importedInputs().isEmpty());
        var output = directory.resolve("without-import");
        editor.export(world.importedInputs(), protectedPaths, output);
        assertTrue(Files.exists(output.resolve("World.json")));
        assertThrows(IOException.class, () -> editor.export(world.importedInputs(), protectedPaths, source.resolve("nested")));
        assertTrue(world.redo());
        assertEquals(Map.of(source, incoming), world.importedInputs());
        assertThrows(IOException.class, () -> editor.export(world.importedInputs(), protectedPaths, directory.resolve("with-import")));
        assertSame(combined, world.catalog());
    }

    /**
     * Keep locks exact, report limits, and pass an accepted balanced candidate to real combat.
     * @param directory private export parent
     * @throws Exception if the fixture or isolated gameplay cannot start
     */
    @Test
    void comparesAnExportedBudgetGearAndActualTechnique(@TempDir Path directory) throws Exception {
        var original = linkedCatalog();
        var world = new WorldDraft(original);
        var editor = new DefinitionDraft(world);
        var initial = editor.allocation(FOX);
        var locks = Set.of("behavior", "attackSpeed");
        var proposal = DefinitionDraft.allocate(initial, locks, "health", 21);
        assertEquals(100, proposal.shares().values().stream().mapToInt(Integer::intValue).sum());
        for (String lock : locks) {
            assertEquals(initial.shares().get(lock), proposal.shares().get(lock));
        }
        var all = new HashSet<>(initial.shares().keySet());
        all.remove("health");
        var rejected = assertThrows(IllegalArgumentException.class, () -> DefinitionDraft.allocate(initial, all, "health", 21));
        assertTrue(rejected.getMessage().contains("Locked axes"));
        assertSame(original, world.catalog());
        editor.setBudget(FOX, proposal);
        editor.set(FOX, "species", "\"wolf\"");
        Path copy = directory.resolve("checked");
        editor.export(Map.of(), Set.of(), copy);
        var exported = WorldFolder.read(copy);
        var input = new WorldBalance.Setup(new WorldAddress("map:river-yard"), "lookout", "fox", 5, 770, 1, WorldBalance.CLASS_STARTER);
        String report = report(exported, input);
        assertTrue(report.contains("main=item:starter-sword · off=item:starter-shield"), report);
        assertTrue(report.contains("Resolved technique: combat-action:warrior-strike"), report);
        assertTrue(report.contains("WARRIOR_STRIKE="), report);
        assertEquals(report, report(exported, input));
        assertEquals(proposal, new DefinitionDraft(new WorldDraft(exported)).allocation(FOX));
    }

    /**
     * Resolve the original animal and let the normal NPC supply contact for the hit and corpse.
     * @throws Exception if the synthetic template fixture cannot be read
     */
    @Test
    void usesServerOccupancyForTheSelectedAnimalPhase() throws Exception {
        var world = new WorldDraft(linkedCatalog());
        var editor = new DefinitionDraft(world);
        var address = editor.definition(FOX).address();
        assertThrows(IllegalArgumentException.class, () -> AnimalDraftPreview.sample(world.catalog(), address, AnimalDraftPreview.Phase.HIT));
        editor.set(FOX, "species", "\"wolf\"");
        assertEquals(new AnimalDraftPreview.Sample("wolf", true),
                AnimalDraftPreview.sample(world.catalog(), address, AnimalDraftPreview.Phase.HIT));
        assertEquals(new AnimalDraftPreview.Sample("wolf", false),
                AnimalDraftPreview.sample(world.catalog(), address, AnimalDraftPreview.Phase.DEAD));
    }

    /**
     * Load the original exercise with linked item and opponent definitions.
     * @return complete checked project with the linked definitions
     * @throws IOException if the fixture is invalid
     * @throws URISyntaxException if its classpath URL cannot be represented as a path
     */
    private static WorldCatalog linkedCatalog() throws IOException, URISyntaxException {
        var root = Path.of(DefinitionWorkbenchTest.class.getResource("/editor-world/World.json").toURI());
        return WorldFolder.read(root);
    }

    /**
     * Locate the requested inspector row from the checked definition.
     * @param editor shared definition workbench model
     * @param identity selected manifest entry
     * @param key exact original field
     * @return local and effective checked values and their source
     */
    private static DefinitionDraft.Field field(DefinitionDraft editor, UUID identity, String key) {
        return editor.fields(identity).stream().filter(field -> field.key().equals(key)).findFirst().orElseThrow();
    }

    /**
     * Run the selected checked authoring replay through the real V2 combat path.
     * @param world reopened checked export
     * @param input encounter, exact class kit and seed
     * @return complete ordinary confirmed player trial report
     * @throws IOException if an ordinary gameplay service rejected storage or setup
     */
    private static String report(WorldCatalog world, WorldBalance.Setup input) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new PrintStream(bytes, false, StandardCharsets.UTF_8)) {
            WorldBalance.selectedTrial(world, input, Profession.WARRIOR, output);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
