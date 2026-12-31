package de.jadventure.application.world;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify movement correction thresholds and aggregate reporting through actual due NPC steps.
 *
 * <p>Distinguish a denied access decision from a failed movement attempt and assert correction timing. The export tests
 * check deduplication and absence of raw actor identifiers.</p>
 */
final class NpcMovementCorrectionTest {
    /** Eliminates shared snapshot state across the real movement cases. */
    @TempDir
    Path saves;
    /** Exact public one-cell-wide test corridor. */
    private static final AreaId CORRIDOR = new AreaId("zone:choke");

    /**
     * Count only attempts after a target has left range, then repair a body-blocked route after 20 failures.
     * @throws IOException if a test definition or initial area cannot be opened
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/D")
    void repairsOnTwentiethFailedOpportunityAndExportsNoActorIdentity() throws IOException {
        var setup = battle(java.util.Map.of());
        var target = setup.visits().enter(player("runner"), CORRIDOR, "start");
        for (int step = 0; step < 29; step++) {
            setup.combat().advance(target, step);
        }
        assertEquals(new Cell(1, 0), setup.visits().currentArea(target).npcs().getFirst().placement().orElseThrow().position());
        assertEquals(NpcMovementCorrections.HEADER + "\n", setup.combat().corrections(target));
        setup.visits().enter(player("blocker"), CORRIDOR, "choke");
        assertEquals(PlayerVisits.MoveResult.ACCEPTED,
                setup.visits().requestMove(target, new Cell(4, 0), Gait.RUN, 29 * CombatService.STEP_NANOS));
        for (int step = 29; step < 53; step++) {
            setup.combat().advance(target, step);
        }
        var npc = setup.visits().currentArea(target).npcs().getFirst();
        assertEquals(new Cell(4, 0), target.location().cell());
        assertEquals(new Cell(1, 0), npc.placement().orElseThrow().position());
        setup.combat().advance(target, 53);
        assertEquals(new Cell(2 + 1, 0), npc.placement().orElseThrow().position());
        String report = setup.combat().corrections(target);
        assertTrue(report.contains("0,0,1,0,chase,1,0,1"), report);
        assertFalse(report.contains(npc.npcId().toString()));
    }

    /**
     * Keep a closed gate authoritative even after many expected steps and deduplicate exported hour totals.
     * @throws IOException if a test definition or area cannot be opened
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/D")
    void deniedAccessIsNotAMovementCorrectionAndReportsDeduplicate() throws IOException {
        var setup = battle(java.util.Map.of("closed", new Cell(2, 0)));
        var target = setup.visits().enter(player("runner"), CORRIDOR, "start");
        for (int step = 0; step <= 50; step++) {
            setup.combat().advance(target, step);
        }
        assertEquals(NpcMovementCorrections.HEADER + "\n", setup.combat().corrections(target));
        var corrections = new NpcMovementCorrections();
        var exact = new UUID(8, 8);
        corrections.record(0, new Cell(2, 3), exact, true, true);
        corrections.record(1_200, new Cell(2, 3), exact, false, false);
        corrections.record(1_200, new Cell(3, 3), exact, false, false);
        String report = corrections.export(72_000);
        assertTrue(report.contains("0,,,,,1,2,1"), report);
        assertTrue(report.contains("0,,2,3,all,1,1,1"), report);
        assertFalse(report.contains(exact.toString()));
        assertEquals(NpcMovementCorrections.HEADER + "\n", corrections.export(144_000));
    }

    /**
     * Use a narrow corridor in which a living stationary participant can block a legitimate pursuit.
     * @param gates doors applying normal movement and line-of-sight checks
     * @return ordinary services connected to the same actual map and visits
     * @throws IOException if the fixture definitions cannot be saved or loaded
     */
    private Battle battle(java.util.Map<String, Cell> gates) throws IOException {
        var store = new JsonAttributeStore(saves);
        var persistence = new Persistence(store);
        var behavior = new AttributeMap(java.util.Map.of("id", "npc-behavior:patrol-guard", "parameters",
                new AttributeMap(java.util.Map.of("interval", 1, "sight", 8))));
        store.save("npc/block-guard", AttributeMap.of(NpcTemplate.class, java.util.Map.of("name", "Guard", "key", "block-guard",
                "maxHealth", 80, "behavior", behavior)));
        var terrain = new Terrain(7, 1, List.of(new Terrain.Chunk(new Terrain.ChunkPosition(0, 0), List.of("......."))));
        var map = new Map("choke", terrain, new Cell(3, 0), gates,
                List.of(new NpcPlacement("guard", new Cell(1, 0), "npc:block-guard")),
                java.util.Map.of("choke", new Cell(2, 0)), List.of());
        persistence.save(map);
        var directory = new ObjectManagement(persistence);
        var maps = new WorldMaps(directory);
        var visits = new PlayerVisits(directory, maps);
        return new Battle(visits, new CombatService(visits));
    }

    /**
     * Supply an unequipped original synthetic character for this controlled test.
     * @param name unique character name in the isolated registry
     * @return available visitor
     */
    private static Player player(String name) {
        return new Player(name, new Inventory(List.of()));
    }

    /**
     * Active services for one disposable live corridor.
     * @param visits ordinary confirmed player movement
     * @param combat actual authoritative NPC steps
     */
    private record Battle(PlayerVisits visits, CombatService combat) { }
}
