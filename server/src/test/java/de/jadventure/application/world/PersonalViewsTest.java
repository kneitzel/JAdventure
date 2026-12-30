package de.jadventure.application.world;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.ItemPlacement;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.item.EquipmentValue;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.PossessionReceipt.Action;
import de.jadventure.business.world.item.PossessionReceipt.Order;
import de.jadventure.business.world.item.PossessionReceipt.Result;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise personal observation using exact visits and generated response frames.
 *
 * <p>Check terrain memory, occlusion and chunk coordinates as well as actor, equipment and artwork projection. Personal
 * observations are compared across different viewers and across restoration.</p>
 */
class PersonalViewsTest {
    /** Canonical shared area for the test terrain. */
    private static final AreaId ZONE = new AreaId("zone:sight-fixture");
    /** Confirmed source location just before a real chunk edge. */
    private static final Cell WEST_START = new Cell(31, 3);
    /** Empty walkable next cell in a separate chunk. */
    private static final Cell ACROSS = new Cell(32, 3);
    /** Cell east of the closed ray boundary, visible when it opens. */
    private static final Cell EAST_SIDE = new Cell(37, 3);
    /** Millisecond-independent movement clock reading for the first route. */
    private static final long NOW = 0;
    /** Isolated fixture definition, zone and private memory. */
    @TempDir
    Path snapshots;

    /**
     * Verify different own grants, one confirmed chunk crossing, target revocation and durable private memory.
     * @throws Exception if a snapshot, generated frame or opt-in cross-module fixture cannot be read or written
     */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-227/A")
    @Tag("JADV-227/B")
    @Tag("JADV-227/C")
    void observesChunkCrossingAndRestoresPrivateMemoryThroughGeneratedFrames() throws Exception {
        var world = world();
        world.persistence().save(definition());
        var zone = world.maps().openZone("map:sight-fixture");
        Player west = player("West");
        Player east = player("East");
        var westVisit = world.visits().enter(west, ZONE, "start");
        var eastVisit = world.visits().enter(east, ZONE, "east");
        world.visits().enter(player("Distant"), ZONE, "distant");
        var westView = world.views().open(westVisit);
        var eastView = world.views().open(eastVisit);

        Play first = capture(world.views().frame(westView, 0, true), 7, "west-baseline");
        Play other = capture(world.views().frame(eastView, 0, true), 12, "east-baseline");
        assertEquals(List.of("West"), first.getActorsList().stream().map(VisibleActor::getName).toList());
        assertTrue(other.getActorsList().stream().anyMatch(actor -> "East".equals(actor.getName())));
        assertTrue(other.getActorsList().stream().noneMatch(actor -> "West".equals(actor.getName())));
        assertEquals(0, first.getItemsCount());
        assertEquals(1, other.getItemsCount());
        assertTrue(other.getItems(0).getId().startsWith("view-"));
        assertFalse(contains(first, EAST_SIDE, false));
        assertTrue(contains(other, EAST_SIDE, false));
        assertEquals(129, ViewWire.x(first.getTerrain().getExtent()));
        assertEquals(0, ViewWire.x(first.getTerrain().getOrigin()));
        assertFalse(world.views().approach(westView, other.getActorsList().stream()
                .filter(actor -> "East".equals(actor.getName())).findFirst().orElseThrow().getReference(), NOW));

        assertTrue(world.views().walk(westView, ACROSS, NOW));
        assertEquals(ACROSS, world.visits().advance(westVisit, Duration.ofMillis(500).toNanos()).cell());
        assertEquals(0, WEST_START.x() / Terrain.CHUNK_SIZE);
        assertEquals(1, westVisit.location().cell().x() / Terrain.CHUNK_SIZE);
        var crossed = capture(world.views().frame(westView, first.getSequence(), false), 7, "west-step");
        assertEquals(first.getSequence(), crossed.getBase());
        assertEquals(32.5, crossed.getTerrain().getEyeX());
        assertFalse(world.views().walk(westView, new Cell(33, 2), NOW));
        assertFalse(world.views().walk(westView, EAST_SIDE, NOW));

        zone.setGateOpen("border", true);
        var open = capture(world.views().frame(westView, crossed.getSequence(), false), 7, "west-lost");
        assertEquals(crossed.getSequence(), open.getBase());
        assertTrue(contains(open, EAST_SIDE, false));
        var target = open.getActorsList().stream().filter(actor -> "East".equals(actor.getName())).findFirst().orElseThrow();
        assertTrue(open.getActorsList().stream().anyMatch(actor -> "outline".equals(actor.getForm())
                && actor.getReference() == 0 && actor.getName().isEmpty() && actor.getEquipmentCount() == 0));
        assertTrue(world.views().approach(westView, target.getReference(), NOW));
        world.visits().stop(westVisit);
        String piece = open.getItems(0).getId();
        assertTrue(world.views().groundTarget(westView, piece).isPresent());
        assertTrue(world.views().groundTarget(eastView, piece).isEmpty());

        zone.setGateOpen("border", false);
        assertFalse(world.views().approach(westView, target.getReference(), NOW));
        assertTrue(world.views().groundTarget(westView, piece).isEmpty());
        var closed = capture(world.views().frame(westView, open.getSequence(), false), 7, "west-gap");
        assertTrue(closed.getRemovedList().contains("actor:" + target.getReference()));
        assertTrue(closed.getRemovedList().contains("item:" + piece));
        assertTrue(ViewWire.mask(closed.getTerrain().getHide()).get(EAST_SIDE.y() * ViewWire.SIDE + EAST_SIDE.x()));
        var rebuilt = capture(world.views().frame(westView, 0, true), 7, "west-rebuild");
        assertEquals(0, rebuilt.getBase());
        assertTrue(rebuilt.getSequence() > closed.getSequence());
        assertTrue(contains(rebuilt, EAST_SIDE, true));
        assertFalse(contains(rebuilt, EAST_SIDE, false));
        assertEquals(0, rebuilt.getItemsCount());
        assertEquals(List.of("West"), rebuilt.getActorsList().stream().map(VisibleActor::getName).toList());

        world.persistence().save(west);
        world.persistence().save(east);
        world.persistence().save(zone);
        var restarted = world();
        var reopenedWest = restarted.visits().restore(restarted.persistence().load("player/west"));
        var reopenedEast = restarted.visits().restore(restarted.persistence().load("player/east"));
        assertTrue(contains(restarted.views().frame(restarted.views().open(reopenedWest), 0, true), EAST_SIDE, true));
        assertFalse(contains(restarted.views().frame(restarted.views().open(reopenedEast), 0, true), WEST_START, true));
        var instance = restarted.maps().createInstance("map:sight-fixture");
        var newVisit = restarted.visits().enter(restarted.persistence().load("player/west"),
                new AreaId("instance:" + instance.instanceId()), "start");
        assertFalse(contains(restarted.views().frame(restarted.views().open(newVisit), 0, true), EAST_SIDE, true));
        var newer = world.visits().enter(west, ZONE, "start");
        assertNotEquals(westVisit, newer);
        assertThrows(IllegalStateException.class, () -> world.views().frame(westView, 0, true));
        assertThrows(IllegalStateException.class, () -> world.views().approach(westView, target.getReference(), NOW));
        world.objects().unload("zone:sight-fixture");
        assertThrows(IllegalStateException.class, () -> world.views().frame(eastView, 0, true));
    }

    /**
     * Project a real window on the fifth chunk without clamping the map to the viewport.
     * @throws IOException if the fixture or private terrain cannot be written
     */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-227/D")
    void positionsAWindowAtTheFarEndOfALargerMap() throws IOException {
        var world = world();
        world.persistence().save(definition());
        var visit = world.visits().enter(player("Scout"), ZONE, "far");
        var play = world.views().frame(world.views().open(visit), 0, true);
        assertEquals(129, ViewWire.x(play.getTerrain().getExtent()));
        assertEquals(34, ViewWire.x(play.getTerrain().getOrigin()));
        assertTrue(contains(play, new Cell(129, 3), false));
        assertFalse(contains(play, WEST_START, false));
    }

    /**
     * Transparent collision differs from opaque sight, and an opaque start or touched corner prevents observation.
     */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-227/F")
    void checksEveryCellOfTheLineIncludingAnOpaqueOriginAndCorner() {
        var terrain = new Terrain(3, 3, List.of(new Chunk(new ChunkPosition(0, 0), List.of(".#.", "~..", "..."))));
        Map map = new Map("ray-fixture", terrain, new Cell(0, 0), java.util.Map.of(), List.of(),
                java.util.Map.of(), List.of());
        var zone = new de.jadventure.business.world.area.Zone(map);
        var sight = new TerrainSight(zone, new Cell(0, 0));
        assertTrue(sight.visible().containsKey(ViewWire.pair(1, 0)));
        assertFalse(sight.sees(new Cell(2, 0), 30));
        assertFalse(sight.sees(new Cell(1, 1), 30));
        assertTrue(sight.sees(new Cell(0, 2), 30));
        assertFalse(zone.isCellOpen(new Cell(0, 1)));
        assertEquals(java.util.Map.of(ViewWire.pair(1, 0), (int) '#'),
                new TerrainSight(zone, new Cell(1, 0)).visible());
    }

    /**
     * Exercise the shipped rat definition, display-only corpse and exact personal artwork filtering.
     * @throws IOException if the local map or view cannot be loaded
     */
    @Test
    @Tag("JADV-249")
    void projectsOriginalRatAndOnlyVisibleArtwork() throws IOException {
        var world = world();
        var meadow = world.maps().openZone("map:drachenwiese");
        var rat = meadow.npcs().stream().filter(npc -> npc.templateId().equals("npc:muehlenratte")).findFirst().orElseThrow();
        var visit = world.visits().enter(player("MillWitness"), new AreaId("zone:drachenwiese"), "start");
        var view = world.views().open(visit);
        var first = world.views().frame(view, 0, true);
        var live = first.getActorsList().stream().filter(actor -> actor.getName().equals(rat.name())).findFirst().orElseThrow();
        assertEquals("rat", live.getAnimal());
        assertTrue(live.getReference() > 0);
        rat.setHealth(0);
        var next = world.views().frame(view, first.getSequence(), false);
        assertTrue(next.getRemovedList().contains("actor:" + live.getReference()));
        var corpse = next.getActorsList().stream().filter(VisibleActor::hasCorpseAnimal).findFirst().orElseThrow();
        assertEquals("rat", corpse.getCorpseAnimal());
        assertEquals(0, corpse.getReference());
        assertEquals("DEAD", corpse.getAnimation());

        var map = world.maps().openZone("map:uebungsplatz");
        var authorVisit = world.visits().enter(player("CourtyardWitness"), new AreaId("zone:uebungsplatz"), "start");
        var authorView = world.views().open(authorVisit);
        var courtyard = world.views().frame(authorView, 0, true);
        var parts = courtyard.getTerrain().getDecorationsList();
        assertEquals(map.map().terrain().decorations().size(), parts.size());
        assertFalse(parts.stream().filter(part -> part.getArtwork().equals("door")).findFirst().orElseThrow().getOpen());
        assertTrue(parts.stream().anyMatch(part -> part.getArtwork().equals("planks")));
        map.setGateOpen("nordtor", true);
        var opened = world.views().frame(authorView, courtyard.getSequence(), false);
        assertTrue(opened.getTerrain().getDecorationsList().stream()
                .filter(part -> part.getArtwork().equals("door")).findFirst().orElseThrow().getOpen());
    }

    /**
     * Build a graph using only the isolated test filesystem across simulated restarts.
     * @return local world fixture services
     */
    private World world() {
        var persistence = new Persistence(new JsonAttributeStore(snapshots));
        var objects = new ObjectManagement(persistence);
        var maps = new WorldMaps(objects);
        var visits = new PlayerVisits(objects, maps);
        var combat = new CombatService(visits);
        return new World(persistence, objects, maps, visits, new PersonalViews(visits, persistence, combat), combat);
    }

    /**
     * Lay out five explicit real chunks, including a partial final page and a transparent obstruction.
     * @return immutable authored terrain
     */
    private Map definition() {
        var chunks = new ArrayList<Chunk>();
        for (int page = 0; page < 5; page++) {
            var rows = new ArrayList<String>();
            for (int y = 0; y < 8; y++) {
                var row = new StringBuilder(".".repeat(page == 4 ? 2 : 32));
                if (page == 1) {
                    if (y != 3) {
                        row.setCharAt(2, '#');
                    }
                    if (y == 2) {
                        row.setCharAt(1, '~');
                    }
                }
                rows.add(row.toString());
            }
            chunks.add(new Chunk(new ChunkPosition(page, 0), rows));
        }
        return new Map("sight-fixture", new Terrain(130, 8, chunks), WEST_START,
                java.util.Map.of("border", new Cell(34, 3)), List.of(),
                java.util.Map.of("east", new Cell(39, 3), "distant", new Cell(55, 3), "far", new Cell(129, 3)),
                List.of(), List.of(new ItemPlacement("shield", EAST_SIDE, "item:uebungsschild", 30)));
    }

    /**
     * Project an activated shared-zone NPC and withhold another NPC waiting for the same home.
     * @throws IOException if a fixture or the personal projection cannot be persisted
     */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-227/J")
    void projectsOnlyActivatedNpcsInASharedZone() throws IOException {
        var world = world();
        var entry = new Cell(1, 2);
        var home = new Cell(3, 2);
        var anonymousHome = new Cell(16, 2);
        var definition = new Map("zone-actors", 20, 5, entry, java.util.Map.of(),
                List.of(new NpcPlacement("first", home, "npc:ork-soldat"),
                        new NpcPlacement("waiting", home, "npc:ork-soldat"),
                        new NpcPlacement("anonymous", anonymousHome, "npc:ork-soldat")));
        world.persistence().save(definition);
        world.maps().openZone(definition.id());
        var visit = world.visits().enter(player("Reader"), new AreaId("zone:zone-actors"), "start");
        var view = world.views().open(visit);
        world.combat().advance(visit, 0);
        var scene = world.views().frame(view, 0, true);
        var npcs = scene.getActorsList().stream().filter(actor -> "Ork-Soldat".equals(actor.getName())).toList();
        assertEquals(1, npcs.size());
        assertEquals(3.5, npcs.getFirst().getX());
        assertTrue(world.views().approach(view, npcs.getFirst().getReference(), NOW));
        var anonymous = scene.getActorsList().stream().filter(actor -> actor.getX() == 16.5).findFirst().orElseThrow();
        assertEquals("npc", anonymous.getForm());
        assertEquals(0, anonymous.getReference());
        assertTrue(anonymous.getName().isEmpty());
        assertFalse(anonymous.hasAnimationStartStep());
        assertFalse(anonymous.hasAnimationDuration());
    }

    /**
     * Project actual combat state only for its owner while retaining publicly identified body presentation.
     * @throws IOException if a test world or projection cannot be persisted
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/C")
    @Tag("JADV-245")
    @Tag("JADV-245/K")
    void exposesCombatTailAndConfirmedBodyOnlyAtAuthorizedDetail() throws IOException {
        var world = world();
        var areaId = new AreaId("zone:appearance");
        var map = new Map("appearance", 9, 6, new Cell(1, 2), java.util.Map.of(),
                List.of(new NpcPlacement("resident", new Cell(2, 2), "npc:ork-soldat")));
        world.persistence().save(map);
        var zone = world.maps().openZone(map.id());
        var member = world.visits().enter(player("Scout"), areaId, "start");
        var observer = world.visits().enter(player("Witness"), areaId, "start");
        var ownView = world.views().open(member, (visit, name) ->
                Optional.of(new PersonalViews.Appearance(name, "orc", "female")));
        var witnessView = world.views().open(observer, (visit, name) ->
                Optional.of(new PersonalViews.Appearance(name, "orc", "female")));
        var before = world.views().frame(ownView, 0, true);
        assertFalse(before.getActorsList().stream().filter(VisibleActor::getOwn).findFirst().orElseThrow().getCombatLocked());
        world.combat().advance(member, 0);
        var target = new CombatService.NpcTarget(zone.npcs().getFirst().npcId());
        var order = new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, target);
        var accepted = world.combat().submit(member, order);
        assertEquals(CombatService.Decision.ACCEPTED, accepted.decision());
        assertFalse(world.views().frame(witnessView, 0, true).getActorsList().stream()
                .filter(actor -> "Scout".equals(actor.getName())).findFirst().orElseThrow().hasGesture());
        for (long step = 1; step <= accepted.dueStep(); step++) {
            world.combat().advance(member, step);
        }
        var delta = world.views().frame(ownView, before.getSequence(), false);
        var self = delta.getActorsList().stream().filter(VisibleActor::getOwn).findFirst().orElseThrow();
        assertTrue(self.getCombatLocked());
        assertTrue(self.getInspection().hasLifePercent());
        assertEquals("female", self.getBody());
        var other = world.views().frame(witnessView, 0, true).getActorsList().stream()
                .filter(actor -> "Scout".equals(actor.getName())).findFirst().orElseThrow();
        assertEquals("orc", other.getRace());
        assertFalse(other.getOwn());
        assertFalse(other.getCombatLocked());
        assertFalse(other.hasInspection());
        assertEquals(ActorGesture.Kind.ATTACK, other.getGesture().getKind());
        assertEquals(accepted.dueStep(), other.getGesture().getStartStep());
        assertFalse(other.hasTargetX());
        assertFalse(other.hasTargetY());
    }

    /**
     * Keep cosmetic metadata at the identifying tier and carry the same valued piece from ground to hand.
     * @throws IOException if a test world, booking or projection cannot be persisted
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-222/N")
    @Tag("JADV-227")
    @Tag("JADV-227/O")
    @Tag("JADV-232")
    void projectsOnlyIdentifiedClassAndEquipmentWhilePreservingExactPieceIdentity() throws IOException {
        var world = world();
        var areaId = new AreaId("zone:visual-gear");
        var terrain = new Terrain(24, 4, List.of(new Chunk(new ChunkPosition(0, 0),
                java.util.Collections.nCopies(4, ".".repeat(24)))));
        var start = new Cell(1, 2);
        var map = new Map("visual-gear", terrain, start, java.util.Map.of(), List.of(),
                java.util.Map.of("near", new Cell(2, 2), "distant", new Cell(18, 2)), List.of());
        world.persistence().save(map);
        ItemTemplate daggerTemplate = world.persistence().load("item/starter-dagger");
        ItemTemplate bowTemplate = world.persistence().load("item/starter-bow");
        var dagger = new ItemPiece(daggerTemplate).withValue(new EquipmentValue(daggerTemplate.id(), 1,
                EquipmentValue.Slot.MAIN_HAND, EquipmentValue.Quality.GREEN, 3, BigDecimal.TEN,
                java.util.Map.of("PRIMARY", BigDecimal.TEN)));
        var bow = new ItemPiece(bowTemplate);
        var fighter = Player.builder().name("Fighter").inventory(new Inventory(List.of(dagger, bow))).build();
        var mage = new Career(Profession.MAGE);
        fighter.publishCareer(mage, mage.fullVitals());
        world.persistence().save(fighter);
        var owner = world.visits().enter(fighter, areaId, "start");
        var witness = world.visits().enter(player("Witness"), areaId, "near");
        var distant = world.visits().enter(player("Distant"), areaId, "distant");
        var ownView = world.views().open(owner, (visit, name) ->
                Optional.of(new PersonalViews.Appearance(name, "orc", "female")));
        var otherView = world.views().open(witness, (visit, name) ->
                Optional.of(new PersonalViews.Appearance(name, "orc", "female")));
        var distantView = world.views().open(distant, (visit, name) ->
                Optional.of(new PersonalViews.Appearance(name, "orc", "female")));
        var service = new PossessionService(world.visits(), world.persistence(), world.combat());
        var startTime = Instant.parse("2026-01-03T11:00:00Z");
        assertEquals(Result.APPLIED, service.submit(owner, new Order(UUID.randomUUID(), Action.DROP, dagger.pieceId(),
                null, 0, "", 0L, "", null, true), startTime).result());
        var ground = world.views().frame(ownView, 0, true, startTime).getItems(0);
        assertEquals("DAGGER", ground.getModelForm());
        assertEquals(3, ground.getGroundGrade());
        assertTrue(ground.getId().startsWith("view-"));
        assertFalse(ground.getId().contains(dagger.pieceId().toString()));
        assertTrue(world.views().frame(otherView, 0, true, startTime).getItemsList().isEmpty());
        var visibleToOther = world.views().frame(otherView, 0, true, startTime.plusSeconds(31)).getItems(0);
        assertNotEquals(ground.getId(), visibleToOther.getId());
        assertEquals(ground.getModelForm(), visibleToOther.getModelForm());
        assertEquals(ground.getGroundGrade(), visibleToOther.getGroundGrade());
        assertTrue(world.views().groundTarget(otherView, ground.getId(), startTime.plusSeconds(31)).isEmpty());
        var exact = world.views().groundTarget(ownView, ground.getId(), startTime.plusSeconds(31)).orElseThrow();
        assertEquals(dagger.pieceId(), exact);
        var pickup = service.submit(owner, new Order(UUID.randomUUID(), Action.PICKUP, exact, null, 0,
                ground.getId()), startTime.plusSeconds(31));
        assertEquals(Result.APPLIED, pickup.result());
        assertEquals(exact, pickup.affectedPiece());

        for (var item : List.of(dagger, bow, dagger)) {
            assertEquals(Result.APPLIED, service.submit(owner, new Order(UUID.randomUUID(), Action.EQUIP, item.pieceId()),
                    startTime.plusSeconds(32)).result());
            var mine = world.views().frame(ownView, 0, true, startTime.plusSeconds(32)).getActorsList().stream()
                    .filter(VisibleActor::getOwn).findFirst().orElseThrow();
            var theirs = world.views().frame(otherView, 0, true, startTime.plusSeconds(32)).getActorsList().stream()
                    .filter(actor -> "Fighter".equals(actor.getName())).findFirst().orElseThrow();
            assertEquals("female", mine.getBody());
            assertEquals("orc", theirs.getRace());
            assertEquals("MAGE", mine.getVocation());
            assertEquals(mine.getVocation(), theirs.getVocation());
            assertEquals(1, mine.getVisualEquipmentCount());
            var equipped = mine.getVisualEquipment(0);
            assertEquals(item.pieceId().toString(), equipped.getId());
            assertEquals(item == dagger ? List.of("MAIN") : List.of("MAIN", "OFF"), equipped.getSlotsList());
            assertEquals(item == dagger ? "DAGGER" : "SHORTBOW", equipped.getModelForm());
            assertEquals(item == dagger, equipped.hasGrade());
            if (item == dagger) {
                assertEquals(ground.getGroundGrade(), equipped.getGrade());
            }
            assertEquals(List.of(equipped.toBuilder().clearId().build()), theirs.getVisualEquipmentList());
            assertTrue(theirs.getSlotsList().isEmpty());
            assertFalse(theirs.toByteString().toStringUtf8().contains(item.pieceId().toString()));
        }
        var distantFrame = world.views().frame(distantView, 0, true, startTime.plusSeconds(32));
        var appearance = distantFrame.getActorsList().stream().filter(actor -> actor.getX() == 1.5)
                .findFirst().orElseThrow();
        assertEquals(0, appearance.getReference());
        assertTrue(appearance.getVocation().isEmpty());
        assertTrue(appearance.getVisualEquipmentList().isEmpty());
        assertTrue(appearance.getSlotsList().isEmpty());
        assertTrue(distantFrame.getItemsList().isEmpty());
        assertEquals(dagger.value().attributes(), fighter.ownership().possessions().findPiece(exact).orElseThrow()
                .value().attributes());
    }

    /**
     * Create a player with an independent empty inventory.
     * @param name display name
     * @return new player before entry
     */
    private Player player(String name) {
        return Player.builder().name(name).inventory(new Inventory(List.of())).build();
    }

    /**
     * Check for a cell in a released layer at its actual world coordinate.
     * @param play observer's generated frame
     * @param cell absolute map cell
     * @param recall whether to look in memory
     * @return whether the layer reveals this coordinate
     */
    private boolean contains(Play play, Cell cell, boolean recall) {
        var terrain = play.getTerrain();
        int x = cell.x() - ViewWire.x(terrain.getOrigin());
        int y = cell.y() - ViewWire.y(terrain.getOrigin());
        return x >= 0 && x < ViewWire.SIDE && y >= 0 && y < ViewWire.SIDE
                && ViewWire.symbols(recall ? terrain.getRecalled() : terrain.getOwn()).stream()
                        .anyMatch(symbol -> symbol.index() == y * ViewWire.SIDE + x);
    }

    /**
     * Produce the exact v3 binary envelope consumed by the packaged client test.
     * @param play server projection
     * @param visit test account admission scope
     * @param name fixture filename
     * @return only the parse-decoded frame, never the source object
     * @throws IOException if serialization, replay fixture output or parsing fails
     */
    private Play capture(Play play, long visit, String name) throws IOException {
        byte[] binary = Transport.newBuilder().setVisit(visit).setRelease(1)
                .setUpdate(Account.newBuilder().setVersion(ViewWire.VERSION).setOperation(ViewWire.OPERATION)
                        .setPlay(play)).build().toByteArray();
        String root = System.getProperty("jadventure.view.fixture");
        if (root != null) {
            Files.write(Path.of(root).resolve(name + ".bin"), binary);
        }
        return Transport.parseFrom(binary).getUpdate().getPlay();
    }

    /**
     * Server service graph for one activation.
     * @param persistence normal private snapshot store
     * @param objects exact load handle directory
     * @param maps shared and independent world entries
     * @param visits visiting players
     * @param views scoped observation service
     * @param combat fixed clock combat service
     */
    private record World(Persistence persistence, ObjectManagement objects, WorldMaps maps,
                         PlayerVisits visits, PersonalViews views, CombatService combat) { }
}
