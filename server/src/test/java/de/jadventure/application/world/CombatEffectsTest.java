package de.jadventure.application.world;

import de.jadventure.application.world.CombatService.NpcTarget;
import de.jadventure.application.world.CombatService.Order;
import de.jadventure.application.world.CombatService.PlayerTarget;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Map.Transition;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.area.Terrain.Elevation;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.combat.CombatEffects;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.combat.NpcDefense;
import de.jadventure.business.world.item.EquipmentValuation;
import de.jadventure.business.world.item.EquipmentValue;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.ItemTemplate.Kind;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.travel.TravelJournal;
import de.jadventure.data.world.JsonAttributeStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static de.jadventure.application.world.CombatService.Decision.*;
import static de.jadventure.business.world.combat.CombatActionId.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verify combat effects using controlled simulation steps and persistent arrivals.
 *
 * <p>Exercise the release effects through actual terrain and authorization. The cases check resources, effect timing
 * and visibility, and preservation of original provenance across travel, refresh and reload.</p>
 */
@Tag("JADV-245")
class CombatEffectsTest {
    /** Common wall-clock origin for effect deadlines and deterministic pulses. */
    private static final Instant NOW = Instant.parse("2026-01-03T08:00:00Z");
    /** Snapshot directory reused when a scene is reopened. */
    @TempDir Path directory;

    /** Actual damage after hand-specific mitigation, absorption, diversion and simultaneous reflection/healing. */
    @Test
    @Tag("JADV-245/C")
    void appliesDefenseAndTwoConfirmedHandsInOneLiveStep() throws IOException {
        var scene = new Scene(directory);
        var defender = new NpcTemplate("shielded", "Shielded", 30, new NpcDefense(0, 2500, 5000, 3, 5000, "protector", 5000));
        var protector = new NpcTemplate("protector", "Protector", 30);
        scene.persistence.save(defender);
        scene.persistence.save(protector);
        var map = new Map("defense", field(), new Cell(1, 1), java.util.Map.of(),
                List.of(new NpcPlacement("target", new Cell(2, 1), defender.id()),
                        new NpcPlacement("protector", new Cell(2, 2), protector.id())),
                java.util.Map.of("support", new Cell(1, 2)), List.of());
        scene.persistence.save(map);
        var area = scene.worlds.openZone(map.id());
        AreaId id = new AreaId("zone:defense");
        ItemPiece sword = new ItemPiece(new ItemTemplate("test-sword", "Test sword", Kind.SWORD, ""));
        ItemPiece off = new ItemPiece(new ItemTemplate("test-side", "Test side blade", Kind.OFF_HAND_BLADE, ""));
        var fighter = new Player("Fighter", new Inventory(List.of(sword, off)));
        fighter.publishCombatVitals(new CombatVitals(20, 12));
        var attacker = scene.visits.enter(fighter, id, "start");
        var helper = scene.visits.enter(new Player("Helper", new Inventory(List.of())), id, "support");
        for (var item : List.of(sword, off)) {
            var equip = new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP, item.pieceId());
            assertEquals(PossessionReceipt.Result.APPLIED, scene.possessions.submit(attacker, equip, NOW).result());
        }
        var target = area.npcs().getFirst();
        scene.advance(attacker, 0, 0);
        var strike = new Order(UUID.randomUUID(), ATTACK, new NpcTarget(target.npcId()));
        assertEquals(ACCEPTED, scene.combat.submit(attacker, strike).decision());
        scene.advance(attacker, 1, 50);
        assertEquals(ACCEPTED, scene.combat.submit(helper,
                new Order(UUID.randomUUID(), HEAL, new PlayerTarget(attacker.playerId(), attacker.token()))).decision());
        var combined = scene.advance(attacker, 2, 100);
        assertEquals(26, target.health());
        assertEquals(25, area.npcs().get(1).health());
        assertEquals(0, target.defense().absorption());
        assertEquals(26, fighter.combatVitals().health());
        assertEquals(9, fighter.combatVitals().energy());
        assertEquals(9, combined.releases().stream().filter(release -> release.order().equals(strike)).findFirst().orElseThrow().damage());

        scene.persistence.save(area);
        var reopened = new Scene(directory);
        var loaded = reopened.worlds.openZone(map.id());
        assertEquals(target.npcId(), loaded.npcs().getFirst().npcId());
        assertEquals(0, loaded.npcs().getFirst().defense().absorption());
        assertEquals(26, loaded.npcs().getFirst().health());
    }

    /** A timed effect keeps its precise original deadlines when the recipient travels and a new process loads the arrival. */
    @Test
    @Tag("JADV-245/E")
    void restoresTheOriginalAuraAfterTravelWithoutMakingTheCasterCurrentAgain() throws IOException {
        var scene = new Scene(directory);
        AreaId sourceId = new AreaId("zone:aura-source");
        AreaId targetId = new AreaId("zone:aura-destination");
        var sourceMap = new Map("aura-source", field(), new Cell(0, 1), java.util.Map.of(),
                List.of(), java.util.Map.of("caster", new Cell(1, 1)), List.of(), List.of(),
                List.of(new Transition("across", new Cell(0, 1), targetId, "start")));
        var targetMap = new Map("aura-destination", 4, 3, new Cell(0, 1), java.util.Map.of());
        scene.persistence.save(sourceMap);
        scene.persistence.save(targetMap);
        scene.worlds.openZone(sourceMap.id());
        scene.worlds.openZone(targetMap.id());
        var priest = new Player("Priest", new Inventory(List.of()));
        var career = new Career(Profession.PRIEST);
        priest.publishCareer(career, career.fullVitals());
        var caster = scene.visits.enter(priest, sourceId, "caster");
        var recipient = new Player("Recipient", new Inventory(List.of()));
        recipient.publishCombatVitals(new CombatVitals(1, 12));
        var before = scene.visits.enter(recipient, sourceId, "start");
        scene.advance(caster, 0, 0);
        var action = new Order(UUID.randomUUID(), RESTORING_AURA, new PlayerTarget(before.playerId(), before.token()));
        assertEquals(1, scene.combat.submit(caster, action).dueStep());
        scene.advance(caster, 1, 50);
        assertEquals(1, recipient.combatVitals().health());
        assertEquals(career.fullVitals().energy() - 3, priest.combatVitals().energy());
        var retry = new Order(UUID.randomUUID(), RESTORING_AURA, new PlayerTarget(before.playerId(), before.token()));
        assertEquals(COOLDOWN, scene.combat.submit(caster, retry).decision());
        var travel = new TravelService(scene.visits, scene.combat, scene.persistence);
        var arrival = travel.submit(before, new TravelJournal.Order(UUID.randomUUID(), sourceId, "across"), 1,
                NOW.plusMillis(50)).visit();
        assertEquals(targetId, arrival.location().areaId());

        var reopened = new Scene(directory);
        Player restored = reopened.persistence.load(PersistenceId.getId(recipient));
        var after = reopened.visits.restoreArrival(restored);
        reopened.advance(after, 0, 149);
        assertEquals(1, restored.combatVitals().health());
        reopened.advance(after, 1, 150);
        assertEquals(5, restored.combatVitals().health());
        reopened.persistence.save(restored);

        var finalProcess = new Scene(directory);
        Player continued = finalProcess.persistence.load(PersistenceId.getId(recipient));
        var last = finalProcess.visits.restoreArrival(continued);
        finalProcess.advance(last, 0, 650);
        assertEquals(25, continued.combatVitals().health());
        assertTrue(continued.combatEffects().inactive());
    }

    /** A stronger source suppresses a weaker pulse only where their exact active durations overlap. */
    @Test
    @Tag("JADV-245/E")
    void appliesSuppressionAtTheOriginalDeadlineAndCarriesTheWeakAuraForward() throws IOException {
        UUID light = UUID.randomUUID();
        UUID strong = UUID.randomUUID();
        var effects = CombatEffects.empty()
                .install(new CombatEffects.Aura(light, CombatEffects.Kind.RESTORATION, "player:light", UUID.randomUUID(),
                        3, NOW, 100, 4))
                .install(new CombatEffects.Aura(strong, CombatEffects.Kind.RESTORATION, "player:strong", UUID.randomUUID(),
                        6, NOW.plusMillis(50), 100, 2));
        var first = effects.advance(NOW.plusMillis(150));
        assertEquals(List.of(strong), first.pulses().stream().map(CombatEffects.Pulse::id).toList());
        var carrier = new Player("Timeline", new Inventory(List.of()));
        carrier.publishCombat(carrier.combatVitals(), first.remaining());
        var store = new Persistence(new JsonAttributeStore(directory));
        store.save(carrier);
        Player restored = store.load(PersistenceId.getId(carrier));
        var rest = restored.combatEffects().advance(NOW.plusMillis(400));
        assertEquals(List.of(strong, light, light), rest.pulses().stream().map(CombatEffects.Pulse::id).toList());
        assertEquals(List.of(250L, 300L, 400L), rest.pulses().stream().map(pulse -> pulse.due().toEpochMilli() - NOW.toEpochMilli()).toList());
        assertTrue(rest.remaining().inactive());
    }

    /** The owner sees the effective aura only for its active duration and without another source's identity. */
    @Test
    @Tag("JADV-245/E")
    void projectsOnlyCurrentlyEffectiveAuraAndItsDeadline() {
        var kind = CombatEffects.Kind.RESTORATION;
        var effects = CombatEffects.empty()
                .install(new CombatEffects.Aura(UUID.randomUUID(), kind, "player:owner", UUID.randomUUID(),
                        3, NOW, 100, 4))
                .install(new CombatEffects.Aura(UUID.randomUUID(), kind, "player:other", UUID.randomUUID(),
                        6, NOW.plusMillis(50), 100, 2));
        var self = new CombatEffects.ActiveEffect(kind, true, NOW.plusMillis(400));
        var external = new CombatEffects.ActiveEffect(kind, false, NOW.plusMillis(250));
        assertTrue(effects.activeFor("player:owner", NOW.minusMillis(1)).isEmpty());
        assertEquals(List.of(self), effects.activeFor("player:owner", NOW));
        assertEquals(List.of(external), effects.activeFor("player:owner", NOW.plusMillis(50)));
        assertEquals(List.of(self), effects.activeFor("player:owner", NOW.plusMillis(250)));
        assertTrue(effects.activeFor("player:owner", NOW.plusMillis(400)).isEmpty());
    }

    /** A ground ledge and a ridge have different effects through the ordinary weapon validation path. */
    @Test
    @Tag("JADV-245/B")
    void checksGroundElevationAndRidgeOcclusionFromStoredTerrain() throws IOException {
        var scene = new Scene(directory);
        var terrain = new Terrain(4, 3, List.of(new Chunk(new ChunkPosition(0, 0), List.of("....", "....", "...."))),
                List.of(new Elevation(new Cell(2, 0), 3), new Elevation(new Cell(0, 0), 3),
                        new Elevation(new Cell(1, 0), 8), new Elevation(new Cell(2, 1), 2)));
        var npc = new NpcTemplate("ledge-npc", "Ledge opponent", 30);
        scene.persistence.save(npc);
        var map = new Map("ledges", terrain, new Cell(3, 0), java.util.Map.of(),
                List.of(new NpcPlacement("target", new Cell(2, 0), npc.id())),
                java.util.Map.of("path", new Cell(0, 0), "ledge", new Cell(2, 1)), List.of());
        scene.persistence.save(map);
        var loaded = scene.worlds.openZone(map.id());
        assertEquals(8, loaded.map().terrain().elevation(new Cell(1, 0)));
        var area = new AreaId("zone:ledges");
        var wand = new ItemPiece(new ItemTemplate("starter-wand", "Test wand", Kind.SWORD, ""));
        var figure = new Player("Wizard", new Inventory(List.of(wand)));
        var victim = new NpcTarget(loaded.npcs().getFirst().npcId());
        var low = scene.visits.enter(figure, area, "start");
        assertEquals(PossessionReceipt.Result.APPLIED, scene.possessions.submit(low,
                new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP, wand.pieceId()), NOW).result());
        scene.advance(low, 0, 0);
        assertEquals(HEIGHT, scene.combat.submit(low, new Order(UUID.randomUUID(), ATTACK, victim)).decision());
        var across = scene.visits.enter(figure, area, "path");
        scene.advance(across, 1, 50);
        assertEquals(BLOCKED, scene.combat.submit(across, new Order(UUID.randomUUID(), ATTACK, victim)).decision());
        var close = scene.visits.enter(figure, area, "ledge");
        scene.advance(close, 2, 100);
        assertEquals(4, scene.combat.submit(close, new Order(UUID.randomUUID(), ATTACK, victim)).dueStep());
        scene.advance(close, 3, 150);
        assertEquals(9, scene.advance(close, 4, 200).releases().getFirst().damage());
        assertEquals(12, figure.combatVitals().energy());
    }

    /** At the scheduled release both pools must permit payment, then a confirmed release starts its own cooldown. */
    @Test
    @Tag("JADV-245/F")
    void paysBothPoolsAtReleaseAndRecoversOnlyOutsideCombat() throws IOException {
        var scene = new Scene(directory);
        var npc = new NpcTemplate("training-npc", "Training opponent", 100);
        scene.persistence.save(npc);
        var map = new Map("training", field(), new Cell(0, 1), java.util.Map.of(),
                List.of(new NpcPlacement("target", new Cell(1, 1), npc.id())), java.util.Map.of(), List.of());
        scene.persistence.save(map);
        var area = scene.worlds.openZone(map.id());
        var sword = new ItemPiece(new ItemTemplate("known-blade", "Confirmed blade", Kind.SWORD, ""));
        var fighter = new Player("Warrior", new Inventory(List.of(sword)));
        var warrior = new Career(Profession.WARRIOR);
        fighter.publishCareer(warrior, warrior.fullVitals().withValues(20, 12));
        var visit = scene.visits.enter(fighter, new AreaId("zone:training"), "start");
        assertEquals(PossessionReceipt.Result.APPLIED, scene.possessions.submit(visit,
                new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP, sword.pieceId()), NOW).result());
        var victim = new NpcTarget(area.npcs().getFirst().npcId());
        scene.advance(visit, 0, 0);
        var denied = new Order(UUID.randomUUID(), RECKLESS_STRIKE, victim);
        assertEquals(1, scene.combat.submit(visit, denied).dueStep());
        scene.visits.publishCombat(visit, warrior.fullVitals().withValues(3, 12));
        assertEquals(RESOURCE, scene.advance(visit, 1, 50).releases().getFirst().result());
        assertEquals(12, fighter.combatVitals().energy());
        assertEquals(3, fighter.combatVitals().health());
        assertEquals(100, area.npcs().getFirst().health());

        scene.visits.publishCombat(visit, warrior.fullVitals().withValues(50, 5));
        assertEquals(RESOURCE, scene.combat.submit(visit, new Order(UUID.randomUUID(), RECKLESS_STRIKE, victim)).decision());
        assertEquals(50, fighter.combatVitals().health());
        scene.visits.publishCombat(visit, warrior.fullVitals().withValues(50, 12));
        assertEquals(2, scene.combat.submit(visit, new Order(UUID.randomUUID(), RECKLESS_STRIKE, victim)).dueStep());
        assertEquals(14, scene.advance(visit, 2, 100).releases().getFirst().damage());
        assertEquals(47, fighter.combatVitals().health());
        assertEquals(6, fighter.combatVitals().energy());
        assertEquals(COOLDOWN, scene.combat.submit(visit, new Order(UUID.randomUUID(), RECKLESS_STRIKE, victim)).decision());
        for (long step = 3; step < 20; step++) {
            scene.advance(visit, step, 50 * step);
        }
        assertEquals(6, fighter.combatVitals().energy());
        scene.advance(visit, 20, 1_000);
        assertEquals(7, fighter.combatVitals().energy());
        for (long step = 21; step <= 37; step++) {
            scene.advance(visit, step, 50 * step);
        }
        assertEquals(39, scene.combat.submit(visit, new Order(UUID.randomUUID(), ATTACK, victim)).dueStep());
        scene.advance(visit, 38, 1_900);
        scene.advance(visit, 39, 1_950);
        scene.advance(visit, 40, 2_000);
        assertEquals(5, fighter.combatVitals().energy());
        assertTrue(scene.combat.inCombat(visit));
        scene.advance(visit, 41, 2_050);
        assertEquals(COOLDOWN, scene.combat.submit(visit, new Order(UUID.randomUUID(), RECKLESS_STRIKE, victim)).decision());
        scene.advance(visit, 42, 2_100);
        scene.visits.publishCombat(visit, warrior.fullVitals().withValues(50, 12));
        assertEquals(43, scene.combat.submit(visit, new Order(UUID.randomUUID(), RECKLESS_STRIKE, victim)).dueStep());
    }

    /** A valid crafted allocation contributes to real combat only while its exact piece remains equipped. */
    @Test
    @Tag("JADV-245/A")
    void appliesAConfirmedCraftedBudgetAndRejectsADifferentOriginalPiece() throws IOException {
        var scene = new Scene(directory);
        var target = new NpcTemplate("rated-npc", "Rated opponent", 50);
        scene.persistence.save(target);
        var map = new Map("rated-field", field(), new Cell(0, 1), java.util.Map.of(),
                List.of(new NpcPlacement("target", new Cell(1, 1), target.id())), java.util.Map.of(), List.of());
        scene.persistence.save(map);
        var area = scene.worlds.openZone(map.id());
        var sword = new ItemTemplate("budget-blade", "Rated blade", Kind.SWORD, "");
        var rating = EquipmentValuation.rate(sword, 1, EquipmentValue.Slot.MAIN_HAND, EquipmentValue.Quality.WHITE, 4,
                java.util.Map.of("STRENGTH", 100));
        var rated = new ItemPiece(sword).withValue(rating);
        var other = new ItemPiece(sword);
        var player = new Player("RatedPlayer", new Inventory(List.of(rated, other)));
        var actor = scene.visits.enter(player, new AreaId("zone:rated-field"), "start");
        var opponent = new NpcTarget(area.npcs().getFirst().npcId());
        for (var item : List.of(rated, other)) {
            var equip = new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP, item.pieceId());
            assertEquals(PossessionReceipt.Result.APPLIED, scene.possessions.submit(actor, equip, NOW).result());
            if (item == rated) {
                scene.advance(actor, 0, 0);
                assertEquals(2, scene.combat.submit(actor, new Order(UUID.randomUUID(), ATTACK, opponent)).dueStep());
                scene.advance(actor, 1, 50);
                assertEquals(12 + rating.budget().intValueExact() / 5,
                        scene.advance(actor, 2, 100).releases().getFirst().damage());
                assertEquals(4, scene.combat.submit(actor, new Order(UUID.randomUUID(), ATTACK, opponent)).dueStep());
            }
        }
        scene.advance(actor, 3, 150);
        assertEquals(EQUIPMENT, scene.advance(actor, 4, 200).releases().getFirst().result());
    }

    /** Refresh a source once its old due pulse settled and recover the same original cursor and source after restoring. */
    @Test
    @Tag("JADV-245/E")
    void refreshKeepsTheOriginalProvenanceAcrossSave() throws IOException {
        UUID firstId = UUID.randomUUID();
        UUID firstVisit = UUID.randomUUID();
        var original = new CombatEffects.Aura(firstId, CombatEffects.Kind.RESTORATION, "player:source", firstVisit,
                3, NOW, 100, 4);
        var firstPulse = CombatEffects.empty().install(original).advance(NOW.plusMillis(100));
        var refresh = new CombatEffects.Aura(UUID.randomUUID(), CombatEffects.Kind.RESTORATION, "player:source", UUID.randomUUID(),
                5, NOW.plusMillis(150), 100, 4);
        var actor = new Player("Refresh", new Inventory(List.of()));
        actor.publishCombat(actor.combatVitals(), firstPulse.remaining().install(refresh));
        var store = new Persistence(new JsonAttributeStore(directory));
        store.save(actor);
        Player restored = store.load(PersistenceId.getId(actor));
        var next = restored.combatEffects().advance(NOW.plusMillis(200)).pulses().getFirst();
        assertEquals(firstId, next.id());
        assertEquals(firstVisit, next.visit());
        assertEquals(NOW.plusMillis(200), next.due());
        assertEquals(5, next.amount());
    }

    /**
     * Supply an open surface for cases without occlusion or elevation.
     * @return fixed four-by-three test terrain
     */
    private static Terrain field() {
        return new Terrain(4, 3, List.of(new Chunk(new ChunkPosition(0, 0), List.of("....", "....", "...."))));
    }

    /** Reopen the same real persistence with a fresh runtime and explicit wall clock. */
    private static final class Scene {
        /** Ordinary persistence used to create and reload weapon and player snapshots. */
        private final Persistence persistence;
        /** World entry points used to create separate scenes against the same snapshot source. */
        private final WorldMaps worlds;
        /** Visit registry for this exact scene and its players. */
        private final PlayerVisits visits;
        /** Actual effect advance and combat release logic under test. */
        private final CombatService combat;
        /** Authority for confirmed equipment changes within the scene. */
        private final PossessionService possessions;

        /**
         * Start an independent scene over the supplied snapshots.
         * @param path directory whose saved state may already exist
         */
        private Scene(Path path) {
            persistence = new Persistence(new JsonAttributeStore(path));
            var objects = new ObjectManagement(persistence);
            worlds = new WorldMaps(objects);
            visits = new PlayerVisits(objects, worlds);
            combat = new CombatService(visits);
            possessions = new PossessionService(visits, persistence, combat);
        }

        /**
         * Advance the actual simulation at a controlled wall-clock offset.
         * @param anchor current visit authorizing the area step
         * @param step simulation step to process
         * @param millis milliseconds since the fixture's wall-clock origin
         * @return resulting movement and combat decisions
         * @throws IOException if a confirmed effect cannot be read or stored
         */
        private CombatService.SimulationStep advance(PlayerVisits.Visit anchor, long step, long millis) throws IOException {
            return combat.advance(anchor, step, NOW.plusMillis(millis), java.util.Map.of());
        }
    }
}
