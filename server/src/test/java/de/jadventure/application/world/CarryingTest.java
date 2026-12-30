package de.jadventure.application.world;

import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.ItemPlacement;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.combat.CombatRatings;
import de.jadventure.business.world.item.EquipmentValue;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.ItemTemplate.Kind;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Action;
import de.jadventure.business.world.item.PossessionReceipt.Order;
import de.jadventure.business.world.player.CarryingRules;
import de.jadventure.business.world.player.EquippedBag.Slot;
import de.jadventure.business.world.player.EquipmentSet;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions;
import de.jadventure.business.world.player.Possessions.Hand;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static de.jadventure.business.world.item.PossessionReceipt.Result.APPLIED;
import static de.jadventure.business.world.item.PossessionReceipt.Result.REJECTED;
import static de.jadventure.business.world.item.PossessionReceipt.Result.STALE;
import static de.jadventure.business.world.item.PossessionReceipt.Result.UNAVAILABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise carrying, clothing and storage under current area authority.
 *
 * <p>Use isolated snapshots and attributable inventory revisions. The cases check prospective carrying limits, named
 * equipment sets, and original piece identities. Ground expiry and recovery remain tied to the original confirmed
 * ownership transaction.</p>
 */
@Tag("JADV-244")
class CarryingTest {
    /** First test contact and player start. */
    private static final Cell CONTACT = new Cell(1, 1);
    /** Adjacent ground find position. */
    private static final Cell FIND = new Cell(2, 1);
    /** Test map's stable shared area. */
    private static final AreaId AREA = new AreaId("zone:carrying");
    /** Real-time decisions anchored to a fixed instant. */
    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");
    /** Flat test terrain wide enough to leave the contact and confirm several moves. */
    private static final Terrain TERRAIN = new Terrain(8, 5, List.of(new Chunk(new ChunkPosition(0, 0),
            List.of("........", "........", "........", "........", "........"))));
    /** Dedicated snapshot path reused only by the explicit restart stages. */
    @TempDir
    Path folder;

    /**
     * Fill existing stacks before claiming a slot and preserve the original target and the incoming remainder.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-244/A")
    void fillsStacksBeforeSlotsAndPreservesBothSurvivingIdentities() throws IOException {
        var world = newWorld();
        var beads = new ItemTemplate("beads", "Beads", Kind.MATERIAL, "2/8", 10);
        var bigger = new ItemTemplate("more-beads", "More beads", Kind.MATERIAL, "6/8", 10);
        var filler = new ItemTemplate("filler", "Filler", Kind.MATERIAL, "", 1);
        var area = map(world, List.of(beads, bigger, filler), false, false);
        var first = new ItemPiece(beads).withQuantity(UUID.randomUUID(), BigInteger.valueOf(6));
        var regular = new ArrayList<ItemPiece>();
        regular.add(first);
        for (int i = 1; i < Possessions.CARRY_SLOTS; i++) {
            regular.add(new ItemPiece(filler));
        }
        var owner = player("Scout", regular);
        var visit = world.visits().enter(owner, AREA, "start");
        var ground = area.findSites().getFirst().piece().orElseThrow().pieceId();
        var take = new Order(UUID.randomUUID(), Action.PICKUP, ground);
        var receipt = world.possessions().submit(visit, take, NOW);
        assertEquals(APPLIED, receipt.result());
        assertEquals(first.pieceId(), receipt.affectedPiece());
        assertEquals("8/8", owner.ownership().possessions().carriedPiece(first.pieceId()).stackSize());
        assertEquals(Possessions.CARRY_SLOTS, owner.ownership().possessions().carried().size());
        assertEquals(receipt.attributes(), world.possessions().submit(visit, take, NOW.plusSeconds(8)).attributes());
        assertTrue(area.groundCell(ground).isEmpty());

        var remainingTarget = first.withQuantity(UUID.randomUUID(), BigInteger.valueOf(6));
        var incoming = first.withQuantity(UUID.randomUUID(), BigInteger.valueOf(6));
        var stage = new Possessions().receive(remainingTarget).receivePickup(incoming);
        assertEquals(incoming.pieceId(), stage.affected());
        assertEquals("8/8", stage.possessions().carriedPiece(remainingTarget.pieceId()).stackSize());
        assertEquals("4/8", stage.possessions().carriedPiece(incoming.pieceId()).stackSize());
        assertEquals("6/8", incoming.stackSize());
    }

    /**
     * Apply changing effective strength before the next due cardinal step with the same inventory.
     * @throws IOException if the test visit cannot be admitted
     */
    @Test
    @Tag("JADV-244/B")
    void usesCurrentStrengthBetweenEveryQueuedStep() throws IOException {
        var world = newWorld();
        map(world, List.of(), false, false);
        var weight = new ItemPiece(new ItemTemplate("stones", "Training weight", Kind.MATERIAL, "", 37_500));
        var player = new TrainingPlayer(weight);
        var visit = world.visits().enter(player, AREA, "start");
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, world.visits().requestMove(visit, new Cell(6, 1), Gait.RUN, 0));
        player.strength = 10;
        assertEquals(CarryingRules.Load.SLOW, player.carryingLoad());
        assertEquals(CONTACT, world.visits().advance(visit, 250_000_000L).cell());
        assertEquals(FIND, world.visits().advance(visit, 312_500_000L).cell());
        player.strength = 8;
        assertEquals(CarryingRules.Load.HEAVY, player.carryingLoad());
        assertEquals(FIND, world.visits().advance(visit, 1_562_499_999L).cell());
        assertEquals(new Cell(3, 1), world.visits().advance(visit, 1_562_500_000L).cell());
        player.strength = 6;
        assertEquals(CarryingRules.Load.IMMOBILE, player.carryingLoad());
        assertEquals(new Cell(3, 1), world.visits().advance(visit, 10_000_000_000L).cell());
        assertEquals(weight.pieceId(), player.ownership().possessions().carried().getFirst().pieceId());
        player.strength = 20;
        assertEquals(new Cell(4, 1), world.visits().advance(visit, 10_000_000_001L).cell());
        assertEquals(0, player.ownership().possessions().revision());
    }

    /**
     * Hold specialized contents in distinct equipped bags and switch an exact saved outfit atomically.
     * @throws IOException if the test inventory cannot be committed or reloaded
     */
    @Test
    @Tag("JADV-244/C")
    void validatesBagTypeCyclesFilledRemovalAndCompleteNamedSet() throws IOException {
        var world = newWorld();
        map(world, List.of(), false, false);
        var bag = piece("bag", Kind.BAG);
        var quiver = piece("quiver", Kind.QUIVER);
        var pack = piece("pack", Kind.PACK);
        var looping = piece("looping", Kind.BAG);
        var ore = new ItemPiece(new ItemTemplate("ore", "Ore", Kind.MATERIAL, "3/6", 101));
        var shaft = new ItemPiece(new ItemTemplate("shaft", "Arrow", Kind.AMMUNITION, "7/12", 25));
        var shield = piece("shield", Kind.SHIELD);
        var sword = piece("sword", Kind.SWORD);
        var great = piece("greatsword", Kind.TWO_HANDED);
        var player = player("Tana", List.of(bag, quiver, pack, looping, ore, shaft, shield, sword, great));
        var visit = world.visits().enter(player, AREA, "start");

        assertEquals(APPLIED, order(world, visit, player, Action.EQUIP_BAG, bag, null, Slot.BAG_1, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, player, Action.EQUIP_BAG, quiver, null, Slot.BAG_2, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, player, Action.EQUIP_BAG, pack, null, Slot.BAG_3, "", false, NOW).result());
        assertEquals(REJECTED, order(world, visit, player, Action.PACK, ore, quiver, null, "", false, NOW).result());
        assertEquals(REJECTED, order(world, visit, player, Action.PACK, looping, bag, null, "", false, NOW).result());
        assertEquals(REJECTED, order(world, visit, player, Action.PACK, bag, bag, null, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, player, Action.PACK, shaft, quiver, null, "", false, NOW).result());
        BigInteger before = player.ownership().possessions().carriedGrams();
        assertEquals(APPLIED, order(world, visit, player, Action.PACK, ore, pack, null, "", false, NOW).result());
        assertEquals(before.subtract(BigInteger.valueOf(227)), player.ownership().possessions().carriedGrams());
        assertEquals(REJECTED, order(world, visit, player, Action.UNEQUIP_BAG, quiver, null, null, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, player, Action.EQUIP, sword, null, null, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, player, Action.EQUIP, shield, null, null, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, player, Action.SAVE_SET, null, null, null, "Reisewache", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, player, Action.EQUIP, great, null, null, "", false, NOW).result());
        var history = player.ownership().possessions();
        assertFalse(history.matches(history.equipmentSets().getFirst()));
        var stale = new Order(UUID.randomUUID(), Action.APPLY_SET, null, null, 0, "",
                history.revision() - 1, "Reisewache", null, false);
        assertEquals(STALE, world.possessions().submit(visit, stale, NOW).result());
        var applied = order(world, visit, player, Action.APPLY_SET, null, null, null, "Reisewache", false, NOW);
        assertEquals(APPLIED, applied.result());
        assertEquals(applied.attributes(), world.possessions().submit(visit, applied.order(), NOW.plusSeconds(1)).attributes());
        var restored = newWorld();
        var after = restored.persistence().<Player>load("player/tana");
        var owned = after.ownership().possessions();
        assertEquals(sword.pieceId(), owned.hands().get(Hand.MAIN).pieceId());
        assertEquals(shield.pieceId(), owned.hands().get(Hand.OFF).pieceId());
        assertTrue(owned.matches(owned.equipmentSets().getFirst()));
        assertEquals(shaft.pieceId(), owned.bags().stream().filter(container -> container.slot() == Slot.BAG_2)
                .findFirst().orElseThrow().contents().getFirst().pieceId());
        var restoredVisit = restored.visits().restore(after);
        assertEquals(APPLIED, order(restored, restoredVisit, after, Action.UNPACK, shaft, quiver, null, "", false, NOW).result());
        assertEquals(APPLIED, order(restored, restoredVisit, after, Action.UNEQUIP_BAG, quiver, null, null, "", false, NOW).result());
        var afterRemoval = after.ownership().possessions();
        assertEquals(REJECTED, order(restored, restoredVisit, after, Action.DESTROY, quiver, null, null, "", false, NOW).result());
        assertEquals(afterRemoval.revision(), after.ownership().possessions().revision());
        assertEquals(APPLIED, order(restored, restoredVisit, after, Action.DESTROY, quiver, null, null, "", true, NOW).result());
        assertEquals(REJECTED, order(restored, restoredVisit, after, Action.APPLY_SET, null, null, null, "Reisewache", false, NOW).result());
        assertEquals(sword.pieceId(), after.ownership().possessions().hands().get(Hand.MAIN).pieceId());
    }

    /**
     * Load legacy material pieces, equip and exchange apparel, and restore an outfit without changing combat values.
     * @throws IOException if a test snapshot cannot be read or committed
     */
    @Test
    @Tag("JADV-222")
    @Tag("JADV-244/I")
    void clothesUseExactSlotsAndKeepTheirOriginalAttributesOnRestart() throws IOException {
        var first = newWorld();
        map(first, List.of(), false, false);
        var ratedRobe = new ItemPiece(first.persistence().<ItemTemplate>load("item/starter-robe"))
                .withValue(new EquipmentValue("item:starter-robe", 1, EquipmentValue.Slot.CHEST,
                        EquipmentValue.Quality.GREEN, 3, BigDecimal.TEN, java.util.Map.of("STRENGTH", BigDecimal.TEN)));
        var boots = new ItemPiece(first.persistence().<ItemTemplate>load("item/starter-boots"));
        ItemTemplate cloakTemplate = first.persistence().load("item/travel-cloak");
        var cloak = new ItemPiece(cloakTemplate);
        var spareCloak = new ItemPiece(cloakTemplate);
        var sword = piece("dress-sword", Kind.SWORD);
        var original = player("Walker", List.of(ratedRobe, boots, cloak, spareCloak, sword));
        first.visits().enter(original, AREA, "start");
        first.persistence().save(original);

        var world = newWorld();
        var owner = world.persistence().<Player>load("player/walker");
        var visit = world.visits().restore(owner);
        var legacy = owner.ownership().possessions();
        assertTrue(legacy.equipped().isEmpty());
        assertEquals(Kind.MATERIAL, legacy.carriedPiece(boots.pieceId()).kind());
        assertEquals(boots.attributes(), legacy.carriedPiece(boots.pieceId()).attributes());
        var availability = world.possessions().inventory(visit, NOW);
        assertEquals(Set.of(sword.pieceId()), availability.handEquipAvailable());
        assertEquals(Set.of(ratedRobe.pieceId(), boots.pieceId(), cloak.pieceId(), spareCloak.pieceId()),
                availability.clothingEquipAvailable());
        assertEquals(APPLIED, order(world, visit, owner, Action.EQUIP, sword, null, null, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, owner, Action.SAVE_SET, null, null, null, "Klinge", false, NOW).result());
        var before = owner.ownership().possessions();
        for (var item : List.of(ratedRobe, boots, cloak)) {
            var receipt = order(world, visit, owner, Action.EQUIP, item, null, null, "", false, NOW);
            assertEquals(APPLIED, receipt.result());
            assertEquals(item.pieceId(), receipt.affectedPiece());
        }
        var dressed = owner.ownership().possessions();
        assertEquals(java.util.Map.of("MAIN", sword.pieceId(), "CHEST", ratedRobe.pieceId(), "FEET", boots.pieceId(),
                "BACK", cloak.pieceId()), dressed.equipmentSlots());
        assertEquals(before.hands().keySet(), dressed.hands().keySet());
        assertEquals(before.hands().get(Hand.MAIN).attributes(), dressed.hands().get(Hand.MAIN).attributes());
        assertEquals(legacy.carriedGrams(), dressed.carriedGrams());
        assertEquals(CombatRatings.rate(owner.career(), before.equipped()).values(),
                CombatRatings.rate(owner.career(), dressed.equipped()).values());
        assertEquals(APPLIED, order(world, visit, owner, Action.APPLY_SET, null, null, null, "Klinge", false, NOW).result());
        assertEquals(dressed.equipmentSlots(), owner.ownership().possessions().equipmentSlots());
        assertEquals(APPLIED, order(world, visit, owner, Action.SAVE_SET, null, null, null, "Reisekleidung", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, owner, Action.EQUIP, spareCloak, null, null, "", false, NOW).result());
        assertEquals(spareCloak.pieceId(), owner.ownership().possessions().equipmentSlots().get("BACK"));
        assertEquals(cloak.attributes(), owner.ownership().possessions().carriedPiece(cloak.pieceId()).attributes());
        assertEquals(APPLIED, order(world, visit, owner, Action.UNEQUIP, ratedRobe, null, null, "", false, NOW).result());
        assertFalse(owner.ownership().possessions().equipmentSlots().containsKey("CHEST"));
        assertEquals(APPLIED, order(world, visit, owner, Action.APPLY_SET, null, null, null, "Reisekleidung", false, NOW).result());
        var persisted = newWorld().persistence().<Player>load("player/walker").ownership().possessions();
        assertEquals(dressed.equipmentSlots(), persisted.equipmentSlots());
        assertEquals(ratedRobe.attributes(), persisted.findPiece(ratedRobe.pieceId()).orElseThrow().attributes());
        assertEquals(spareCloak.attributes(), persisted.carriedPiece(spareCloak.pieceId()).attributes());
        assertThrows(IllegalArgumentException.class, () -> new EquipmentSet("Mixed",
                java.util.Map.of("BACK", cloak.pieceId(), "CHEST", cloak.pieceId())));
    }

    /**
     * Filter clothing candidates by the same individual, trade and revision rules as booking the change.
     * @throws IOException if a test snapshot or trade cannot be booked
     */
    @Test
    @Tag("JADV-244/I")
    void excludesReservedClothingStacksAndKeysFromExactEligibility() throws IOException {
        var world = newWorld();
        map(world, List.of(), false, false);
        ItemTemplate cloakTemplate = world.persistence().load("item/travel-cloak");
        var heldCloak = new ItemPiece(cloakTemplate);
        var freeCloak = new ItemPiece(cloakTemplate);
        var plain = new ItemPiece(world.persistence().<ItemTemplate>load("item/plain-key"));
        var ornate = new ItemPiece(world.persistence().<ItemTemplate>load("item/ornate-key"));
        var stacked = new ItemPiece(new ItemTemplate("starter-boots", "Stacked boots", Kind.MATERIAL, "1/4"));
        var owner = player("Dresser", List.of(heldCloak, freeCloak, plain, ornate, stacked));
        var visit = world.visits().enter(owner, AREA, "start");
        var partner = world.visits().enter(player("Witness", List.of()), AREA, "witness");
        var before = world.possessions().inventory(visit, NOW);
        assertTrue(before.handEquipAvailable().isEmpty());
        assertEquals(Set.of(heldCloak.pieceId(), freeCloak.pieceId()), before.clothingEquipAvailable());
        var swap = world.trades().openSwap(visit, partner, NOW);
        world.trades().offer(visit, swap.id(), new TradeService.Terms(List.of(heldCloak.pieceId()), 0), NOW);
        assertEquals(Set.of(freeCloak.pieceId()), world.possessions().inventory(visit, NOW).clothingEquipAvailable());
        assertTrue(world.possessions().inventory(partner, NOW).clothingEquipAvailable().isEmpty());
        for (var rejected : List.of(heldCloak, plain, ornate, stacked)) {
            assertEquals(REJECTED, order(world, visit, owner, Action.EQUIP, rejected, null, null, "", false, NOW).result());
        }
        assertEquals(before.possessions().revision(), owner.ownership().possessions().revision());
        assertEquals(APPLIED, order(world, visit, owner, Action.EQUIP, freeCloak, null, null, "", false, NOW).result());
        assertEquals(freeCloak.pieceId(), owner.ownership().possessions().equipmentSlots().get("BACK"));
        assertEquals(heldCloak.attributes(), owner.ownership().possessions().carriedPiece(heldCloak.pieceId()).attributes());
    }

    /**
     * Preserve bags and sets across actual class and trade commits while preventing indirect changes to reserved pieces.
     * @throws IOException if a catalogued starter kit, trade or possession transaction cannot commit
     */
    @Test
    @Tag("JADV-244/F")
    void keepsBagsAndOutfitsAcrossClassAndTradeAndProtectsReservedPieces() throws IOException {
        var world = newWorld();
        map(world, List.of(), false, false);
        var bag = piece("joint-bag", Kind.BAG);
        var ore = piece("joint-ore", Kind.MATERIAL);
        var sword = piece("joint-sword", Kind.SWORD);
        var owner = player("Carrier", List.of(bag, ore, sword));
        var visit = world.visits().enter(owner, AREA, "start");
        var other = player("Partner", List.of());
        var peer = world.visits().enter(other, AREA, "witness");
        assertEquals(APPLIED, order(world, visit, owner, Action.EQUIP_BAG, bag, null, Slot.BAG_1, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, owner, Action.PACK, ore, bag, null, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, owner, Action.EQUIP, sword, null, null, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, owner, Action.SAVE_SET, null, null, null, "Reisesatz", false, NOW).result());
        var before = owner.ownership().possessions();
        assertEquals(25_000, owner.carryingCapacityGrams());
        var chosen = world.careers().choose(visit, Profession.MAGE, NOW);
        assertEquals(20_000, chosen.carryingCapacityGrams());
        assertEquals(chosen.carryingCapacityGrams(), owner.carryingCapacityGrams());
        var personal = world.views().frame(world.views().open(visit), 0, true, NOW);
        assertEquals(100, personal.getActorsList().stream().filter(actor -> actor.getOwn())
                .findFirst().orElseThrow().getInspection().getLifePercent());
        assertEquals(before.bags().getFirst().attributes(), owner.ownership().possessions().bags().getFirst().attributes());
        assertEquals(before.equipmentSets().getFirst().attributes(), owner.ownership().possessions().equipmentSets().getFirst().attributes());
        assertEquals(APPLIED, order(world, visit, owner, Action.UNEQUIP, sword, null, null, "", false, NOW).result());

        var proposal = world.trades().openSwap(visit, peer, NOW);
        var bound = owner.ownership().possessions().carried().stream().filter(item -> item.starter() != null).findFirst().orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> world.trades().offer(visit, proposal.id(),
                new TradeService.Terms(List.of(bound.pieceId()), 0), NOW));
        world.trades().offer(peer, proposal.id(), new TradeService.Terms(List.of(), 0), NOW);
        var accepted = world.trades().offer(visit, proposal.id(), new TradeService.Terms(List.of(sword.pieceId()), 0), NOW);
        var hold = order(world, visit, owner, Action.APPLY_SET, null, null, null, "Reisesatz", false, NOW);
        assertEquals(REJECTED, hold.result());
        assertEquals(sword.pieceId(), owner.ownership().possessions().carriedPiece(sword.pieceId()).pieceId());
        world.trades().consent(visit, accepted.id(), accepted.revision(), NOW);
        world.trades().consent(peer, accepted.id(), accepted.revision(), NOW);
        world.trades().confirmSwap(visit, accepted.id(), accepted.revision(), UUID.randomUUID(), NOW);
        var stored = newWorld().persistence().<Player>load("player/carrier").ownership().possessions();
        assertEquals(before.bags().getFirst().attributes(), stored.bags().getFirst().attributes());
        assertEquals(before.equipmentSets().getFirst().attributes(), stored.equipmentSets().getFirst().attributes());
        assertEquals(sword.pieceId(), other.ownership().possessions().carriedPiece(sword.pieceId()).pieceId());
        assertFalse(stored.matches(stored.equipmentSets().getFirst()));
    }

    /**
     * Reject a starter kit that would immediately exceed the new class's real weight limit.
     * @throws IOException if the class snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-244/F")
    void checksTheProspectiveCareerStrengthBeforeStarterPublication() throws IOException {
        var world = newWorld();
        map(world, List.of(), false, false);
        var mass = new ItemPiece(new ItemTemplate("weighted-crate", "Weighted crate", Kind.MATERIAL, "", 29_700));
        var owner = player("Preloaded", List.of(mass));
        var visit = world.visits().enter(owner, AREA, "start");
        var failure = assertThrows(CareerService.Rejected.class, () -> world.careers().choose(visit, Profession.MAGE, NOW));
        assertEquals(CareerService.Refusal.CAPACITY, failure.reason());
        assertTrue(owner.career().isEmpty());
        assertEquals(0, owner.ownership().possessions().revision());
        assertEquals(29_700, owner.ownership().possessions().carriedGrams().longValueExact());
        assertEquals(mass.pieceId(), owner.ownership().possessions().carried().getFirst().pieceId());
    }

    /**
     * Restore the exact protected item, move it across player authority and expire a second drop at its original deadline.
     * @throws IOException if the synthetic zone or its confirmed inventories cannot be reopened
     */
    @Test
    @Tag("JADV-244/D")
    void protectsUntilTheExactBoundaryAndExpiresWithoutChangingIdentity() throws IOException {
        var world = newWorld();
        var area = map(world, List.of(), true, false);
        var coin = piece("token", Kind.MATERIAL);
        var spare = piece("second-token", Kind.MATERIAL);
        var owner = player("Owner", List.of(coin, spare));
        var visit = world.visits().enter(owner, AREA, "start");
        var observer = world.visits().enter(player("Witness", List.of()), AREA, "witness");
        var ownerView = world.views().open(visit);
        var otherView = world.views().open(observer);
        assertEquals(REJECTED, order(world, visit, owner, Action.DROP, coin, null, null, "", false, NOW).result());
        assertEquals(APPLIED, order(world, visit, owner, Action.DROP, coin, null, null, "", true, NOW).result());
        assertEquals(APPLIED, order(world, visit, owner, Action.DROP, spare, null, null, "", true, NOW).result());
        assertEquals(2, world.views().frame(ownerView, 0, true, NOW).getItemsCount());
        assertEquals(0, world.views().frame(otherView, 0, true, NOW.plusSeconds(29)).getItemsCount());
        assertEquals(UNAVAILABLE, world.possessions().submit(observer, new Order(UUID.randomUUID(), Action.PICKUP, coin.pieceId()), NOW).result());
        assertEquals(coin.pieceId(), area.drops().getFirst().piece().pieceId());

        var restarted = newWorld();
        var current = restarted.visits().enter(player("Witness", List.of()), AREA, "witness");
        var loaded = restarted.maps().openZone("map:carrying");
        assertEquals(NOW.plusSeconds(30), loaded.drops().getFirst().publicAt());
        assertEquals(NOW.plusSeconds(900), loaded.drops().getFirst().expiresAt());
        var observed = restarted.views().open(current);
        assertEquals(2, restarted.views().frame(observed, 0, true, NOW.plusSeconds(30)).getItemsCount());
        var booking = new Order(UUID.randomUUID(), Action.PICKUP, coin.pieceId());
        assertEquals(coin.pieceId(), restarted.possessions().submit(current, booking, NOW.plusSeconds(30)).affectedPiece());
        assertEquals(0, restarted.views().frame(observed, 0, true, NOW.plusSeconds(900)).getItemsCount());
        assertEquals(UNAVAILABLE, restarted.possessions().submit(current,
                new Order(UUID.randomUUID(), Action.PICKUP, spare.pieceId()), NOW.plusSeconds(900)).result());
        assertTrue(restarted.possessions().expireDrops(current, NOW.plusSeconds(900)));
        assertTrue(newWorld().maps().openZone("map:carrying").drops().isEmpty());
    }

    /**
     * A failed expiry write retains the old ground snapshot until a successful retry.
     * @throws IOException if setup or the later retry fails
     */
    @Test
    @Tag("JADV-244/D")
    void keepsAuthoritativeGroundUntilExpiryCanCommit() throws IOException {
        var store = new ExpiryStore(folder);
        var world = newWorld(store);
        var area = map(world, List.of(), false, false);
        var item = piece("letter", Kind.MATERIAL);
        var owner = player("Owner", List.of(item));
        var visit = world.visits().enter(owner, AREA, "start");
        assertEquals(APPLIED, order(world, visit, owner, Action.DROP, item, null, null, "", true, NOW).result());
        var exact = area.drops().getFirst().attributes();
        store.failExpiry = true;
        assertThrows(IOException.class, () -> world.possessions().expireDrops(visit, NOW.plusSeconds(900)));
        assertEquals(exact, area.drops().getFirst().attributes());
        assertTrue(area.visibleDrops(visit.playerId(), NOW.plusSeconds(900)).isEmpty());
        assertEquals(exact, newWorld().maps().openZone("map:carrying").drops().getFirst().attributes());
        store.failExpiry = false;
        store.loseExpiryConfirmation = true;
        assertTrue(world.possessions().expireDrops(visit, NOW.plusSeconds(901)));
        assertTrue(area.drops().isEmpty());
        assertTrue(newWorld().maps().openZone("map:carrying").drops().isEmpty());
    }

    /**
     * An exact first expiration is reconciled before using the later second deadline.
     * @throws IOException if a test snapshot cannot be read or committed
     */
    @Test
    @Tag("JADV-244/D")
    void retriesAmbiguousGroundCommitWhenASecondDropExpires() throws IOException {
        var store = new ExpiryStore(folder);
        var world = newWorld(store);
        var area = map(world, List.of(), false, false);
        var early = piece("early", Kind.MATERIAL);
        var late = piece("late", Kind.MATERIAL);
        var owner = player("Owner", List.of(early, late));
        var visit = world.visits().enter(owner, AREA, "start");
        assertEquals(APPLIED, order(world, visit, owner, Action.DROP, early, null, null, "", true, NOW).result());
        assertEquals(APPLIED, order(world, visit, owner, Action.DROP, late, null, null, "", true, NOW.plusSeconds(1)).result());
        store.loseExpiryConfirmation = true;
        store.loseExpiryReadback = true;
        assertThrows(IOException.class, () -> world.possessions().expireDrops(visit, NOW.plusSeconds(900)));
        assertEquals(2, area.drops().size());
        assertEquals(1, newWorld().maps().openZone("map:carrying").drops().size());
        store.loseExpiryConfirmation = false;
        store.loseExpiryReadback = false;
        assertTrue(world.possessions().expireDrops(visit, NOW.plusSeconds(901)));
        assertTrue(area.drops().isEmpty());
    }

    /**
     * Offline terrain changes hide obstructed timed ground until the expiry can be committed.
     * @throws IOException if a test snapshot cannot be read or committed
     */
    @Test
    @Tag("JADV-244/D")
    void expiredDropDoesNotBlockLoadingAnOfflineMapChange() throws IOException {
        var world = newWorld();
        map(world, List.of(), false, false);
        var item = piece("former", Kind.MATERIAL);
        var owner = player("Owner", List.of(item));
        var visit = world.visits().enter(owner, AREA, "start");
        var expiredAt = Instant.now().minusSeconds(1_000);
        assertEquals(APPLIED, order(world, visit, owner, Action.DROP, item, null, null, "", true, expiredAt).result());
        var rows = new ArrayList<>(List.of("........", "........", "........", "........", "........"));
        var row = new StringBuilder(rows.get(CONTACT.y()));
        row.setCharAt(CONTACT.x(), '#');
        rows.set(CONTACT.y(), row.toString());
        var terrain = new Terrain(8, 5, List.of(new Chunk(new ChunkPosition(0, 0), rows)));
        world.persistence().save(new Map("carrying", terrain, new Cell(0, 0), java.util.Map.of(), List.of(),
                java.util.Map.of(), List.of(), List.of(), List.of(), java.util.Map.of()));
        var restarted = newWorld().maps().openZone("map:carrying");
        assertTrue(restarted.visibleDrops("", Instant.now()).isEmpty());
        var environment = newWorld();
        var current = environment.visits().enter(player("Other", List.of()), AREA, "start");
        assertTrue(environment.possessions().expireDrops(current, Instant.now()));
        assertTrue(newWorld().maps().openZone("map:carrying").drops().isEmpty());
    }

    /**
     * A proven pickup receipt also reconciles the originally removed ground piece in the active area.
     * @throws IOException if a test snapshot cannot be read or committed
     */
    @Test
    @Tag("JADV-244/D")
    void reconcilesTheGroundWhenReadingAnOriginallyConfirmedPickup() throws IOException {
        var store = new ExpiryStore(folder);
        var world = newWorld(store);
        var area = map(world, List.of(), false, false);
        var item = piece("original", Kind.MATERIAL);
        var owner = player("Owner", List.of(item));
        var visit = world.visits().enter(owner, AREA, "start");
        assertEquals(APPLIED, order(world, visit, owner, Action.DROP, item, null, null, "", true, NOW).result());
        var pickup = new Order(UUID.randomUUID(), Action.PICKUP, item.pieceId());
        store.losePossessionConfirmation = true;
        assertThrows(IOException.class, () -> world.possessions().submit(visit, pickup, NOW.plusSeconds(1)));
        assertTrue(area.groundCell(item.pieceId()).isPresent());
        store.losePossessionConfirmation = false;
        var confirmed = world.possessions().receipt(visit, pickup.id()).orElseThrow();
        assertTrue(area.groundCell(item.pieceId()).isEmpty());
        assertEquals(confirmed.attributes(), world.possessions().submit(visit, pickup, NOW.plusSeconds(2)).attributes());
        assertEquals(item.pieceId(), owner.ownership().possessions().carried().getFirst().pieceId());
    }

    /**
     * Grant storage only at an authored contact and after the authoritative combat lock expires.
     * @throws IOException if the test area's combat or ownership snapshot is unavailable
     */
    @Test
    @Tag("JADV-244/E")
    void deniesStorageOutsideContactAndDuringARealCombatTail() throws IOException {
        var world = newWorld();
        var zone = map(world, List.of(), false, true);
        var piece = piece("tool", Kind.MATERIAL);
        var owner = player("Scout", List.of(piece));
        var visit = world.visits().enter(owner, AREA, "start");
        assertTrue(world.possessions().inventory(visit).storageOpen());
        assertEquals(APPLIED, order(world, visit, owner, Action.STORE, piece, null, null, "", false, NOW).result());
        assertEquals(BigInteger.ZERO, owner.ownership().possessions().carriedGrams());
        var far = new Cell(1, 4);
        world.visits().requestMove(visit, far, Gait.WALK, 0);
        for (long step = 1; step <= 3; step++) {
            world.visits().advance(visit, step * Gait.WALK.stepNanos());
        }
        assertEquals(far, visit.location().cell());
        assertFalse(world.possessions().inventory(visit).storageOpen());
        assertTrue(world.possessions().inventory(visit).availableStorage().isEmpty());
        assertEquals(REJECTED, order(world, visit, owner, Action.RETRIEVE, piece, null, null, "", false, NOW).result());
        world.visits().requestMove(visit, CONTACT, Gait.WALK, 0);
        for (long step = 1; step <= 3; step++) {
            world.visits().advance(visit, step * Gait.WALK.stepNanos());
        }
        world.combat().advance(visit, 0);
        var target = new CombatService.NpcTarget(zone.npcs().getFirst().npcId());
        var order = new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, target);
        var accepted = world.combat().submit(visit, order);
        assertEquals(CombatService.Decision.ACCEPTED, accepted.decision());
        for (long step = 1; step <= accepted.dueStep(); step++) {
            world.combat().advance(visit, step);
        }
        assertTrue(world.combat().inCombat(visit));
        assertEquals(REJECTED, order(world, visit, owner, Action.RETRIEVE, piece, null, null, "", false, NOW).result());
        assertTrue(world.possessions().inventory(visit).availableStorage().isEmpty());
        for (long step = accepted.dueStep() + 1; step <= accepted.dueStep() + 8; step++) {
            world.combat().advance(visit, step);
        }
        assertFalse(world.combat().inCombat(visit));
        assertEquals(APPLIED, order(world, visit, owner, Action.RETRIEVE, piece, null, null, "", false, NOW).result());
    }

    /**
     * The area gate refuses to obstruct a live drop but can close at the exact expiry timestamp.
     * @throws IOException if the test area cannot be opened
     */
    @Test
    @Tag("JADV-244/D")
    void preservesAnAvailableDropOnAGateCell() throws IOException {
        var world = newWorld();
        var area = map(world, List.of(), true, false);
        area.setGateOpen("gate", true, NOW);
        area.dropPiece(FIND, piece("marker", Kind.MATERIAL), "player:owner", NOW);
        assertThrows(IllegalArgumentException.class, () -> area.setGateOpen("gate", false, NOW.plusSeconds(899)));
        area.setGateOpen("gate", false, NOW.plusSeconds(900));
        assertFalse(area.isCellOpen(FIND));
    }

    /**
     * Submit a fully parameterized order based on the exact current revision.
     * @param world test service graph
     * @param visit current authorized visit
     * @param player exact player in the visit
     * @param action independent requested operation
     * @param item original piece or null for a named set
     * @param target merge or bag destination
     * @param slot requested bag slot
     * @param label named outfit or empty
     * @param confirmation explicit acceptance of loss
     * @param now fixed real-time instant
     * @return committed or declined decision
     * @throws IOException if the order cannot commit
     */
    private static PossessionReceipt order(World world, PlayerVisits.Visit visit, Player player, Action action,
                                           ItemPiece item, ItemPiece target, Slot slot, String label,
                                           boolean confirmation, Instant now) throws IOException {
        var request = new Order(UUID.randomUUID(), action, item == null ? null : item.pieceId(),
                target == null ? null : target.pieceId(), 0, "", player.ownership().possessions().revision(),
                label, slot, confirmation);
        return world.possessions().submit(visit, request, now);
    }

    /**
     * Prepare the same explicit authoring map through disk persistence.
     * @param world isolated current services
     * @param templates reusable templates to place adjacent to start
     * @param gate whether to install the test gate
     * @param npc whether to place the exercise opponent
     * @return activated shared area
     * @throws IOException when authored data cannot be saved or loaded
     */
    private static Area map(World world, List<ItemTemplate> templates, boolean gate, boolean npc) throws IOException {
        var items = new ArrayList<ItemPlacement>();
        for (var template : templates) {
            world.persistence().save(template);
            items.add(new ItemPlacement("find-" + items.size(), FIND, template.id(), 60));
        }
        world.persistence().save(new Map("carrying", TERRAIN, CONTACT, gate ? java.util.Map.of("gate", FIND) : java.util.Map.of(),
                npc ? List.of(new Map.NpcPlacement("resident", FIND, "npc:ork-soldat")) : List.of(),
                java.util.Map.of("witness", new Cell(1, 2)), List.of(), items, List.of(),
                java.util.Map.of("locker", CONTACT)));
        return world.maps().openZone("map:carrying");
    }

    /**
     * Create one item of the specified released category for an isolated test.
     * @param key authoring key of the synthetic template
     * @param kind desired category
     * @return exact independent piece
     */
    private static ItemPiece piece(String key, Kind kind) {
        return new ItemPiece(new ItemTemplate(key, key, kind, ""));
    }

    /**
     * Build a player with the stated known and regular items.
     * @param name test character identity
     * @param carried exact already-carried pieces
     * @return independent player
     */
    private static Player player(String name, List<ItemPiece> carried) {
        return Player.builder().name(name).inventory(new Inventory(new ArrayList<>(carried))).build();
    }

    /** @return an independent service graph for the test's snapshot directory */
    private World newWorld() {
        return newWorld(new JsonAttributeStore(folder));
    }

    /**
     * Construct the isolated world on the selected test store.
     * @param store injected durable store or failure fixture
     * @return complete world service graph
     */
    private World newWorld(Store store) {
        var persistence = new Persistence(store);
        var objects = new ObjectManagement(persistence);
        var maps = new WorldMaps(objects);
        var visits = new PlayerVisits(objects, maps);
        var combatAuthority = new java.util.concurrent.atomic.AtomicReference<CombatService>();
        var possessions = new PossessionService(visits, persistence, combatAuthority::get);
        var rewards = new RewardService(visits, persistence, possessions);
        var combat = new CombatService(visits, rewards);
        combatAuthority.set(combat);
        return new World(persistence, maps, visits, possessions, new PersonalViews(visits, persistence, combat),
                combat, new CareerService(visits, combat, possessions, rewards, persistence),
                new TradeService(visits, combat, persistence));
    }

    /** Store fixture that fails only the separate, single-area expiry transaction. */
    private static final class ExpiryStore implements Store {
        /** Normal durable storage used during the other transactions. */
        private final JsonAttributeStore real;
        /** Test-controlled refusal of one-area updates. */
        private boolean failExpiry;
        /** Test-controlled loss of one-area confirmation after the commit. */
        private boolean loseExpiryConfirmation;
        /** Test-controlled temporary outage when rereading a committed area image. */
        private boolean loseExpiryReadback;
        /** Test-controlled loss of a combined player and area confirmation. */
        private boolean losePossessionConfirmation;

        /**
         * Prepare an adapter over the isolated snapshot folder.
         * @param folder disposable snapshot directory
         */
        private ExpiryStore(Path folder) {
            real = new JsonAttributeStore(folder);
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            real.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            if (loseExpiryReadback && id.equals("zone/carrying")) {
                throw new IOException("Synthetic unreadable expiry commit");
            }
            return real.load(id);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            boolean expiry = snapshots.size() == 1 && snapshots.containsKey("zone/carrying");
            if (expiry && failExpiry) {
                throw new IOException("Synthetic expiry storage failure");
            }
            real.saveAll(snapshots);
            if (!expiry && losePossessionConfirmation && snapshots.containsKey("zone/carrying")) {
                throw new IOException("Synthetic possession confirmation loss");
            }
            if (expiry && loseExpiryConfirmation) {
                throw new IOException("Synthetic expiry confirmation loss");
            }
        }
    }

    /**
     * Runtime-only fixture publishing a current derived strength independently of inventory revision.
     */
    private static final class TrainingPlayer extends Player {
        /** Most recent simulated effective strength. */
        private int strength = 20;

        /**
         * Use one unchanged piece as the reference mass.
         * @param weight carried piece with exact gram weight
         */
        private TrainingPlayer(ItemPiece weight) {
            super("Training-carrier", new Inventory(List.of(weight)));
        }

        /** {@inheritDoc} */
        @Override
        public long carryingCapacityGrams() {
            return CarryingRules.capacity(strength);
        }
    }

    /**
     * Test visit and possession authority backed by the same isolated adapter.
     * @param persistence snapshot store
     * @param maps world creation
     * @param visits active area registry
     * @param possessions authoritative bookings
     * @param views personal projections
     * @param combat fixed clock access restrictions
     * @param careers confirmed class and starter authority
     * @param trades confirmed direct trade authority
     */
    private record World(Persistence persistence, WorldMaps maps, PlayerVisits visits, PossessionService possessions,
                         PersonalViews views, CombatService combat, CareerService careers, TradeService trades) { }
}
