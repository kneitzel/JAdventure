package de.jadventure.application.world.authoring;

import de.jadventure.application.world.Persistence;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.quest.QuestCatalog;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise transactional editing, history and isolated balance probes.
 *
 * <p>Validate edits to authored levels and references before publishing the new draft. The simulation probes create
 * fresh worlds and exercise ordinary spawn or combat behavior.</p>
 */
final class WorldEditorTest {
    /** Original data-only world fixture. */
    private static final Path SOURCE = Path.of("src/test/resources/editor-world");
    /** Same exact map for editing and gameplay. */
    private static final WorldAddress MAP = new WorldAddress("map:river-yard");
    /** Checked multi-definition edit with original dialogue text and balance changes. */
    private static final Path CHANGES = Path.of("src/test/resources/editor-changes.json");
    /** Publish only in the per-test directory. */
    @TempDir
    Path output;

    /**
     * Change terrain, gate, placement, dialogue and balance together, then restore and publish independently.
     * @throws IOException if a test world cannot be loaded or saved
     */
    @Test
    @Tag("JADV-239")
    @Tag("JADV-239/A")
    void editsUndoAndPublishesTheSameDefinitionIds() throws IOException {
        var source = WorldFolder.read(SOURCE);
        var draft = new WorldDraft(source);
        draft.apply(CHANGES);
        var changed = draft.catalog();
        var map = changed.open(MAP).map();
        assertFalse(map.terrain().isWalkable(new Cell(2, 3)));
        assertEquals(new Cell(1, 2), map.gates().get("garden"));
        assertEquals(new Cell(6, 2), map.npcPlacements().stream().filter(npc -> npc.id().equals("fox")).findFirst().orElseThrow().position());
        assertEquals(2, quests(changed).definitions().getFirst().version());
        assertTrue(draft.undo());
        assertSame(source, draft.catalog());
        assertTrue(draft.redo());
        assertSame(changed, draft.catalog());
        Path saved = output.resolve("saved");
        WorldFolder.publish(changed, saved, List.of(WorldFolder.inputRoot(SOURCE)));
        var reopened = WorldFolder.read(saved.resolve("World.json"));
        assertEquals(changed.identity(), reopened.identity());
        assertTrue(changed.differences(reopened).isEmpty());
        assertTrue(source.differences(WorldFolder.read(SOURCE)).isEmpty());
    }

    /**
     * Reject a broken quest reference and an invalid budget without changing the last checked state.
     * @throws IOException if synthetic author input cannot be written
     */
    @Test
    @Tag("JADV-239")
    @Tag("JADV-239/B")
    void rejectsBrokenReferencesAndBudgetsWithoutChangingHistory() throws IOException {
        var source = WorldFolder.read(SOURCE);
        var draft = new WorldDraft(source);
        var invalid = output.resolve("invalid.json");
        Files.writeString(invalid, """
                {"changes":[{"id":"map:river-yard","path":"/gates/garden/x","value":1},
                 {"id":"quest-catalog:world","path":"/definitions/0/objective/supplier","value":"npc:missing"}]}
                """);
        assertTrue(assertThrows(IOException.class, () -> draft.apply(invalid)).getMessage().contains("Quest watch-the-bank"));
        assertSame(source, draft.catalog());
        assertFalse(draft.undo());
        Files.writeString(invalid, """
                {"changes":[{"id":"npc:fox","path":"/balance/health","value":35}]}
                """);
        assertTrue(assertThrows(IOException.class, () -> draft.apply(invalid)).getMessage().contains("balance.health"));
        assertSame(source, draft.catalog());
        Files.writeString(invalid, """
                {"changes":[{"id":"npc:fox","path":"/balance"},
                 {"id":"npc:fox","path":"/maxHealth","value":9999}]}
                """);
        assertTrue(assertThrows(IOException.class, () -> draft.apply(invalid)).getMessage().contains("checked budget: npc:fox"));
        assertSame(source, draft.catalog());
        Files.writeString(invalid, """
                {"changes":[{"id":"map:river-yard","path":"/npcPlacements/-","value":
                 {"id":"second-keeper","position":{"x":1,"y":0},"template":"npc:keeper"}}]}
                """);
        assertTrue(assertThrows(IOException.class, () -> draft.apply(invalid)).getMessage().contains("second-keeper npc:keeper"));
        assertSame(source, draft.catalog());
        assertTrue(source.open(MAP).npcs().stream().anyMatch(npc -> npc.templateId().equals("npc:keeper") && npc.balance().isEmpty()));
        var rewrites = new ArrayList<String>();
        var renamed = source.rename(new WorldAddress("npc:fox"), new WorldAddress("npc:marsh-fox"), rewrites);
        assertEquals("npc:marsh-fox", quests(renamed).definitions().getFirst().objective().supplier());
        assertTrue(rewrites.stream().anyMatch(change -> change.contains("objective.supplier")));
    }

    /**
     * Draw both authorized levels and observe the effective profile on the real actor and its snapshot.
     * @throws IOException if a checked definition cannot be loaded
     */
    @Test
    @Tag("JADV-239")
    @Tag("JADV-239/C")
    void spawnUsesAndPersistsTheDrawnLevel() throws IOException {
        var source = WorldFolder.read(SOURCE);
        var draft = new WorldDraft(source);
        draft.apply(CHANGES);
        var map = source.open(MAP).map();
        var placement = map.npcPlacements().stream().filter(npc -> npc.id().equals("fox")).findFirst().orElseThrow();
        NpcTemplate original = new Persistence(source.newIsolatedStore()).load("npc/fox");
        NpcTemplate candidate = new Persistence(draft.catalog().newIsolatedStore()).load("npc/fox");
        for (int level = 2; level <= 3; level++) {
            var id = new UUID(0, level - 2);
            var npc = Npc.atPlacement(candidate, placement, id);
            assertEquals(level, npc.level());
            var stats = candidate.assess(level).orElseThrow().effective();
            assertNotEquals(original.assess(level).orElseThrow().effective().health(), stats.health());
            assertEquals(stats.health(), npc.maxHealth());
            assertEquals(stats, new Persistence(source.newIsolatedStore()).copy(npc).balance().orElseThrow());
        }
    }

    /**
     * Run all five classes twice from identical inputs and preserve the source bytes.
     * @throws IOException if a real combat or reward operation fails
     */
    @Test
    @Tag("JADV-239")
    @Tag("JADV-239/D")
    void repeatsClassFightsInFreshWorlds() throws IOException {
        Path sourceMap = SOURCE.resolve("definitions/map~river-yard.json");
        String before = Files.readString(sourceMap);
        var source = WorldFolder.read(SOURCE);
        var setup = new WorldBalance.Setup(MAP, "lookout", "fox", 5, 770, 1, "item:practice-blade");
        String first = fight(source, setup);
        assertEquals(first, fight(source, setup));
        assertTrue(first.contains("WARRIOR run=1") && first.contains("PALADIN run=1"));
        assertTrue(first.contains("outcome=VICTORY") || first.contains("outcome=DEFEAT"), first);
        assertTrue(first.lines().anyMatch(line -> line.startsWith("WARRIOR run") && line.contains("WARRIOR_STRIKE=")), first);
        assertTrue(first.lines().anyMatch(line -> line.startsWith("MAGE run") && line.contains("FIREBALL=")), first);
        assertTrue(first.lines().anyMatch(line -> line.startsWith("ROGUE run") && line.contains("QUICK_STRIKE=")), first);
        assertTrue(first.lines().anyMatch(line -> line.startsWith("PRIEST run") && line.contains("RENEWAL=")), first);
        assertTrue(first.lines().anyMatch(line -> line.startsWith("PALADIN run") && line.contains("LAY_HANDS=")), first);
        assertEquals(before, Files.readString(sourceMap));
    }

    /**
     * Load the effective quest catalogue through the ordinary persistence route.
     * @param world validated authoring package
     * @return independently restored world catalogue
     * @throws IOException if the fixture does not include that catalogue
     */
    private static QuestCatalog quests(WorldCatalog world) throws IOException {
        return new Persistence(world.newIsolatedStore()).load(QuestCatalog.ADDRESS);
    }

    /**
     * Collect one complete controlled combat report.
     * @param catalog current authoring candidate
     * @param setup exact source and reproducible inputs
     * @return UTF-8 comparison text
     * @throws IOException if any normal gameplay operation fails
     */
    private static String fight(WorldCatalog catalog, WorldBalance.Setup setup) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var stream = new PrintStream(bytes, false, StandardCharsets.UTF_8)) {
            WorldBalance.fight(catalog, setup, stream);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
