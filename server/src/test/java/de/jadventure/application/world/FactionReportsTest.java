package de.jadventure.application.world;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.quest.FactionProtection;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Prove that the ordinary combat tick records only confirmed, recognized local offences. */
class FactionReportsTest {
    /** Independent store used by combat and the verification read. */
    @TempDir
    Path directory;

    /**
     * A pending fist order is harmless until release. Two actual hits in one fight produce one report.
     * A new fight after a quiet interval books a second report. Only the attacker can read either.
     * @throws IOException if the ordinary V2 area or player snapshots cannot be read or written
     */
    @Test
    @Tag("JADV-236")
    void booksOnlyTheActualRecognizedOffenceOnceForThisFight() throws IOException {
        var persistence = new Persistence(new JsonAttributeStore(directory));
        var objects = new ObjectManagement(persistence);
        var maps = new WorldMaps(objects);
        var visits = new PlayerVisits(objects, maps);
        var combat = new CombatService(visits, null, null, new FactionReports(persistence));
        var original = new NpcTemplate("ward-resident", "Ward resident", 30);
        var attributes = new LinkedHashMap<>(original.attributes().values());
        attributes.put("factionProtection", new FactionProtection("watch", 20, 6).attributes());
        var template = persistence.restoreDetached(new AttributeMap(attributes), NpcTemplate.class);
        persistence.save(template);
        var terrain = new Terrain(4, 3, List.of(new Terrain.Chunk(new Terrain.ChunkPosition(0, 0),
                List.of("....", "....", "...."))));
        var definition = new Map("ward", terrain, new Cell(1, 1), java.util.Map.of(),
                List.of(new NpcPlacement("resident", new Cell(2, 1), original.id())),
                java.util.Map.of("other", new Cell(3, 2)), List.of(), List.of());
        persistence.save(definition);
        var area = maps.openZone(definition.id());
        var resident = area.npcs().getFirst();
        var attacker = new Player("Edda", new Inventory(List.of()));
        var other = new Player("Mira", new Inventory(List.of()));
        persistence.save(attacker);
        persistence.save(other);
        var id = new AreaId("zone:ward");
        var active = visits.enter(attacker, id, "start");
        var witness = visits.enter(other, id, "other");
        var target = new CombatService.NpcTarget(resident.npcId());
        Instant now = Instant.parse("2026-01-03T11:00:00Z");
        combat.advance(active, 0, now, java.util.Map.of());
        var first = new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, target);
        var receipt = combat.submit(active, first);
        assertEquals(CombatService.Decision.ACCEPTED, receipt.decision());
        assertTrue(persistence.questBook(active.playerId()).incidents().isEmpty());
        for (long step = 1; step <= receipt.dueStep(); step++) {
            combat.advance(active, step, now.plusMillis(50 * step), java.util.Map.of());
        }
        var booked = persistence.questBook(active.playerId());
        assertEquals(1, booked.incidents().size());
        assertEquals(-20, booked.standing("watch"));
        assertEquals(resident.npcId(), booked.incidents().getFirst().target());
        assertEquals(id, booked.incidents().getFirst().area());
        assertTrue(persistence.questBook(witness.playerId()).incidents().isEmpty());
        assertEquals(receipt, combat.submit(active, first));
        long later = receipt.dueStep() + 4;
        for (long step = receipt.dueStep() + 1; step <= later; step++) {
            combat.advance(active, step, now.plusMillis(50 * step), java.util.Map.of());
        }
        var second = combat.submit(active, new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, target));
        assertEquals(CombatService.Decision.ACCEPTED, second.decision());
        for (long step = later + 1; step <= second.dueStep(); step++) {
            combat.advance(active, step, now.plusMillis(50 * step), java.util.Map.of());
        }
        assertEquals(booked.attributes(), persistence.questBook(active.playerId()).attributes());
        long quiet = second.dueStep() + 200;
        for (long step = second.dueStep() + 1; step <= quiet; step++) {
            combat.advance(active, step, now.plusMillis(50 * step), java.util.Map.of());
        }
        var third = combat.submit(active, new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, target));
        assertEquals(CombatService.Decision.ACCEPTED, third.decision());
        for (long step = quiet + 1; step <= third.dueStep(); step++) {
            combat.advance(active, step, now.plusMillis(50 * step), java.util.Map.of());
        }
        var newFight = persistence.questBook(active.playerId());
        assertEquals(2, newFight.incidents().size());
        assertEquals(-40, newFight.standing("watch"));
        assertTrue(persistence.questBook(witness.playerId()).incidents().isEmpty());
    }
}
