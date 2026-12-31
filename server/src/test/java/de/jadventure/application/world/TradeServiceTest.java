package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Zone;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.item.EquipmentValue;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.quest.FactionIncident;
import de.jadventure.business.world.quest.FactionProtection;
import de.jadventure.business.world.quest.VisitorCondition;
import de.jadventure.business.world.quest.VisitorCondition.Membership;
import de.jadventure.business.world.trade.Market;
import de.jadventure.business.world.trade.TradeReceipt.Direction;
import de.jadventure.business.world.trade.TradeRules;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.facade.game.client.protocol.MarketExchange;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise merchant carts and direct swaps against actual visits and atomic snapshots.
 *
 * <p>Track exact piece identities through sale, buyback and exchange. Check stock, prices and rights before confirming
 * both sides, then read the original receipt through repeated or recovered requests.</p>
 */
class TradeServiceTest {
    /** First decision time in the controlled wall clock. */
    private static final Instant NOW = Instant.parse("2026-01-03T11:00:00Z");
    /** Shared market area identity. */
    private static final AreaId SQUARE = new AreaId("zone:trade-square");
    /** Separately addressed confirmed stock. */
    private static final String STOCK = "market:square";
    /** One temporary directory per test. */
    @TempDir
    Path directory;
    /** Test adapter that can fail before or after a real commit. */
    private FaultStore store;
    /** Current runtime services. */
    private World world;
    /** Exact living merchant contact. */
    private UUID merchant;
    /** First authorized player. */
    private Player first;
    /** Second authorized player. */
    private Player second;
    /** First active position. */
    private PlayerVisits.Visit buyer;
    /** Second active position. */
    private PlayerVisits.Visit peer;
    /** Physical last shield in public stock. */
    private ItemPiece shield;
    /** Ordinary identified piece carried by the second visitor. */
    private ItemPiece stone;

    /**
     * Construct one authored map, nearby merchant, priced stock and two visitors with private wallets.
     * @throws IOException if a test snapshot cannot be created
     */
    @BeforeEach
    void prepare() throws IOException {
        store = new FaultStore(new JsonAttributeStore(directory));
        world = world(store);
        var terrain = new Terrain(8, 3, List.of(new Chunk(new ChunkPosition(0, 0), List.of("........", "........", "........"))));
        var map = new Map("trade-square", terrain, new Cell(1, 1), java.util.Map.of("market-gate", new Cell(2, 1)),
                List.of(new NpcPlacement("merchant", new Cell(3, 1), "npc:kaufmann")), java.util.Map.of("other", new Cell(1, 2),
                "far", new Cell(7, 1), "near", new Cell(2, 1)), List.of(), List.of());
        world.persistence().save(map);
        world.persistence().save(new NpcTemplate("kaufmann", "Kaufmann", 30));
        ItemTemplate shieldTemplate = world.persistence().load("item/uebungsschild");
        ItemTemplate pebbleTemplate = world.persistence().load("item/flusskiesel");
        shield = new ItemPiece(shieldTemplate, UUID.randomUUID());
        stone = new ItemPiece(pebbleTemplate, UUID.randomUUID());
        Zone zone = world.maps().openZone("map:trade-square");
        zone.setGateOpen("market-gate", true);
        world.persistence().save(zone);
        merchant = zone.npcs().getFirst().npcId();
        world.persistence().save(new Market("square", SQUARE, "merchant",
                List.of(new Market.Rate(shieldTemplate.id(), 12, 4), new Market.Rate(pebbleTemplate.id(), 3, 0)),
                List.of(shield)));
        first = player("Erin");
        second = player("Oren", stone);
        buyer = world.visits().enter(first, SQUARE, "start");
        peer = world.visits().enter(second, SQUARE, "other");
        world.persistence().save(first);
        world.persistence().save(second);
        world.persistence().save(new Wallet("erin", 40));
        world.persistence().save(new Wallet("oren", 20));
    }

    /**
     * Reprice the same private visit on membership changes and distinguish free, excluded and overflow cases.
     * @throws IOException if a test market or membership cannot be saved
     */
    @Test
    @Tag("JADV-231")
    void directionAndRankControlPriceAndInvalidateTheOriginalQuote() throws IOException {
        String faction = "guard-watch";
        var shieldKey = shield.templateId();
        var members = new VisitorCondition(faction, -1000, 3, Membership.MEMBER, false);
        var excluded = new VisitorCondition(faction, -1000, 5, Membership.MEMBER, false);
        var free = new TradeRules.Category(10, members, false, java.util.Map.of(shieldKey, new Market.Rate(shieldKey, 0, -1)));
        var barred = new TradeRules.Category(1, excluded, true, java.util.Map.of());
        world.persistence().save(new Market("square", SQUARE, "merchant", List.of(new Market.Rate(shieldKey, 12, -1)),
                List.of(shield), Optional.of(new TradeRules(faction, List.of(free, barred)))));
        var select = List.of(new TradeService.Selection(Direction.BUY, shield.pieceId()));
        var quote = world.trade().preview(buyer, STOCK, merchant, select, NOW);
        assertEquals(12, quote.paid());
        var book = world.persistence().questBook(buyer.playerId());
        world.persistence().commitQuest(book.withMembership(faction, 3), null);
        assertThrows(IllegalArgumentException.class, () -> world.trade().confirm(buyer, quote.id(), UUID.randomUUID(), NOW));
        var freeQuote = world.trade().preview(buyer, STOCK, merchant, select, NOW);
        assertEquals(0, freeQuote.paid());
        assertEquals(shield.pieceId(), world.trade().comparisonMarket(buyer, STOCK, merchant, shield.pieceId(), false,
                48, NOW).pieceId());
        assertEquals(VisitorCondition.Outcome.ERROR, members.evaluate(new VisitorCondition.Facts("other-watch", 0, 3)));
        world.persistence().commitQuest(world.persistence().questBook(buyer.playerId()).withMembership(faction, 5), null);
        assertEquals(TradeRules.Outcome.EXCLUDED, assertThrows(TradeRules.Rejected.class,
                () -> world.trade().browse(buyer, STOCK, merchant, NOW)).reason());
        assertEquals(TradeRules.Outcome.EXCLUDED, assertThrows(TradeRules.Rejected.class,
                () -> world.trade().comparisonMarket(buyer, STOCK, merchant, shield.pieceId(), false, 48, NOW)).reason());
        var collision = new TradeRules.Category(10, members, false,
                java.util.Map.of(shieldKey, new Market.Rate(shieldKey, 6, -1)));
        assertThrows(IllegalArgumentException.class, () -> new Market("square", SQUARE, "merchant",
                List.of(new Market.Rate(shieldKey, 12, -1)), List.of(shield), Optional.of(new TradeRules(faction, List.of(free, collision)))));
        world.persistence().save(new Market("square", SQUARE, "merchant", List.of(new Market.Rate(shieldKey, -1, -1)), List.of(shield)));
        assertEquals(TradeRules.Outcome.ITEM_UNAVAILABLE, assertThrows(TradeRules.Rejected.class,
                () -> world.trade().preview(buyer, STOCK, merchant, select, NOW)).reason());
        assertThrows(IllegalArgumentException.class,
                () -> world.trade().comparisonMarket(buyer, STOCK, merchant, shield.pieceId(), false, 48, NOW));
        var stack = stone.withQuantity(UUID.randomUUID(), BigInteger.TWO);
        world.persistence().save(new Market("square", SQUARE, "merchant",
                List.of(new Market.Rate(stack.templateId(), Long.MAX_VALUE, -1)), List.of(stack)));
        var expensive = List.of(new TradeService.Selection(Direction.BUY, stack.pieceId()));
        assertThrows(ArithmeticException.class, () -> world.trade().preview(buyer, STOCK, merchant, expensive, NOW));
        assertEquals(40, world.trade().balance(buyer));
    }

    /**
     * Keep an unacknowledged atomic payment private and recoverable without closing any other warrant.
     * @throws IOException if the test store is unavailable
     */
    @Test
    @Tag("JADV-236")
    void settlesOnlyTheSelectedWarrantAndRecoversItsOriginalPrivateOrder() throws IOException {
        var terms = new FactionProtection("guard-watch", 15, 7);
        var earlier = new FactionIncident(UUID.randomUUID(), merchant, UUID.randomUUID(), SQUARE, terms, NOW, Optional.empty());
        var later = new FactionIncident(UUID.randomUUID(), merchant, UUID.randomUUID(), SQUARE, terms, NOW, Optional.empty());
        var rates = List.of(new Market.Rate(shield.templateId(), 12, 4));
        world.persistence().save(new Market("square", SQUARE, "merchant", rates, List.of(shield),
                Optional.of(new TradeRules(terms.faction(), List.of()))));
        var book = world.persistence().questBook(buyer.playerId());
        world.persistence().commitQuest(book.report(earlier), null);
        assertEquals(-15, world.persistence().questBook(buyer.playerId()).standing(terms.faction()));
        var loaded = world.persistence().questBook(buyer.playerId());
        assertEquals(loaded, loaded.report(earlier));
        world.persistence().commitQuest(loaded.report(later), null);
        assertEquals(List.of(earlier, later), world.trade().incidents(buyer, NOW));
        assertTrue(world.trade().incidents(peer, NOW).isEmpty());
        assertThrows(TradeRules.Rejected.class, () -> world.trade().browse(buyer, STOCK, merchant, NOW));
        assertThrows(TradeRules.Rejected.class,
                () -> world.trade().comparisonMarket(buyer, STOCK, merchant, shield.pieceId(), false, 48, NOW));
        var offer = world.trade().previewRestitution(buyer, STOCK, merchant, earlier.identity(), NOW);
        UUID order = UUID.randomUUID();
        store.failure = Failure.AFTER;
        assertThrows(IOException.class, () -> world.trade().confirmRestitution(buyer, offer.id(), order, NOW));
        var original = world.trade().confirmRestitution(buyer, offer.id(), UUID.randomUUID(), NOW);
        assertEquals(order, original.payment().orElseThrow().order());
        assertEquals(33, world.trade().balance(buyer));
        assertEquals(List.of(later), world.trade().incidents(buyer, NOW));
        assertEquals(-30, world.persistence().questBook(buyer.playerId()).standing(terms.faction()));
        assertFalse(world.trade().restitutionReceipt(peer, order).isPresent());
        var views = new PersonalViews(world.visits(), world.persistence(), new CombatService(world.visits()));
        var wire = new TownTrade(views, world.trade());
        var status = MarketExchange.newBuilder().setCommand(MarketExchange.Command.INCIDENTS).build();
        var lookup = MarketExchange.newBuilder().setCommand(MarketExchange.Command.RESTITUTION_RECEIPT)
                .setOrder(order.toString()).build();
        var ownScope = views.open(buyer);
        var otherScope = views.open(peer);
        assertEquals(later.identity().toString(), wire.execute(buyer, ownScope, status, NOW).getIncidents(0).getId());
        assertEquals(order.toString(), wire.execute(buyer, ownScope, lookup, NOW).getRestitution().getOrder());
        assertTrue(wire.execute(peer, otherScope, status, NOW).getIncidentsList().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> wire.execute(peer, otherScope, lookup, NOW));
        var restarted = world(store);
        Player saved = restarted.persistence().load("player/erin");
        var newVisit = restarted.visits().enter(saved, SQUARE, "near");
        assertEquals(original, restarted.trade().restitutionReceipt(newVisit, order).orElseThrow());
        assertTrue(restarted.trade().incidents(newVisit, NOW.plusSeconds(900)).isEmpty());
        assertEquals(-30, restarted.persistence().questBook(newVisit.playerId()).standing(terms.faction()));
    }

    /**
     * Preserve an exact socketed weapon through public stock, private buyback and atomic repurchase.
     * @throws IOException if the authored market or confirmed trade cannot be read or written
     */
    @Test
    @Tag("JADV-237/I")
    void comparesAndBuysBackAWeaponWithItsOriginalStone() throws IOException {
        ItemTemplate template = world.persistence().load("item/schmiedeschwert");
        var gem = new ItemTemplate("test-market-gem", "Market gemstone", ItemTemplate.Kind.MATERIAL, "");
        var stoneValue = new EquipmentValue(gem.id(), 1, EquipmentValue.Slot.GEM, EquipmentValue.Quality.WHITE, 1,
                BigDecimal.valueOf(4), java.util.Map.of("BLOCK", BigDecimal.valueOf(4)));
        var exactGem = new ItemPiece(gem).withValue(stoneValue);
        var rating = new EquipmentValue(template.id(), 1, EquipmentValue.Slot.MAIN_HAND, EquipmentValue.Quality.WHITE, 4,
                BigDecimal.valueOf(40), java.util.Map.of("STRENGTH", BigDecimal.valueOf(40)));
        var sword = new ItemPiece(template).withValue(rating.socket(Optional.of(exactGem)));
        var market = "market:gem-square";
        world.persistence().save(new Market("gem-square", SQUARE, "merchant", List.of(new Market.Rate(template.id(), 12, 4)),
                List.of(sword)));
        assertEquals(sword.attributes(), world.trade().comparisonMarket(buyer, market, merchant, sword.pieceId(), false,
                48, NOW).attributes());
        book(buyer, market, sword, Direction.BUY);
        book(buyer, market, sword, Direction.SELL);
        assertThrows(IllegalArgumentException.class,
                () -> world.trade().comparisonMarket(peer, market, merchant, sword.pieceId(), true, 48, NOW));
        var offered = world.trade().comparisonMarket(buyer, market, merchant, sword.pieceId(), true, 48, NOW);
        assertEquals(exactGem.pieceId(), offered.value().stone().orElseThrow().pieceId());
        var paid = book(buyer, market, sword, Direction.BUYBACK);
        assertEquals(4, paid.statement().paid());
        assertEquals(sword.attributes(), first.ownership().possessions().carriedPiece(sword.pieceId()).attributes());
        assertThrows(IllegalArgumentException.class,
                () -> world.trade().comparisonMarket(buyer, market, merchant, sword.pieceId(), true, 48, NOW));
    }

    /**
     * Book one exact cart line through both ordinary stages in the controlled market fixture.
     * @param owner currently authorized participant
     * @param market exact registered market address
     * @param piece scanned equipment identity
     * @param direction checked ownership direction
     * @return original confirmed payment
     * @throws IOException when the normal cart or atomic store cannot finish
     */
    private TradeService.Result book(PlayerVisits.Visit owner, String market, ItemPiece piece, Direction direction) throws IOException {
        var cart = world.trade().preview(owner, market, merchant, List.of(new TradeService.Selection(direction, piece.pieceId())), NOW);
        return world.trade().confirm(owner, cart.id(), UUID.randomUUID(), NOW);
    }

    /**
     * Validate last-unit contention, expiry, blocked sight, a failed atomic write and a private buyback after restart.
     * @throws IOException if live snapshot access fails
     */
    @Test
    @Tag("JADV-231")
    @Tag("JADV-231/A")
    @Tag("JADV-231/B")
    void checksPriceStockAndRightsAndReturnsTheExactSoldPiece() throws IOException {
        var zone = world.maps().openZone("map:trade-square");
        assertThrows(IllegalArgumentException.class, () -> world.trade().browse(buyer, STOCK, UUID.randomUUID(), NOW));
        zone.setGateOpen("market-gate", false);
        assertThrows(IllegalArgumentException.class, () -> world.trade().browse(buyer, STOCK, merchant, NOW));
        zone.setGateOpen("market-gate", true);
        var buy = List.of(new TradeService.Selection(Direction.BUY, shield.pieceId()));
        var expires = world.trade().preview(buyer, STOCK, merchant, buy, NOW);
        assertEquals(12, expires.paid());
        assertEquals(shield.name(), expires.lines().getFirst().label());
        assertEquals(40, world.trade().balance(buyer));
        assertThrows(IllegalArgumentException.class, () -> world.trade().confirm(buyer, expires.id(), UUID.randomUUID(),
                expires.until()));
        var quote = world.trade().preview(buyer, STOCK, merchant, buy, NOW);
        var rival = world.visits().enter(second, SQUARE, "near");
        var rivalQuote = world.trade().preview(rival, STOCK, merchant, buy, NOW);
        UUID buyQuote = quote.id();
        UUID order = UUID.randomUUID();
        zone.setGateOpen("market-gate", false);
        assertThrows(IllegalArgumentException.class, () -> world.trade().confirm(buyer, buyQuote, order, NOW));
        zone.setGateOpen("market-gate", true);
        store.failure = Failure.BEFORE;
        assertThrows(IOException.class, () -> world.trade().confirm(buyer, buyQuote, order, NOW));
        assertEquals(40, world.trade().balance(buyer));
        assertTrue(first.ownership().possessions().carried().isEmpty());
        assertTrue(world.trade().receipt(buyer, order).isEmpty());

        store.failure = Failure.AFTER;
        assertThrows(IOException.class, () -> world.trade().confirm(buyer, buyQuote, order, NOW));
        UUID buyRetry = UUID.randomUUID();
        var after = world.trade().confirm(buyer, buyQuote, buyRetry, NOW);
        assertEquals(order, after.order());
        assertTrue(world.trade().receipt(buyer, buyRetry).isEmpty());
        assertEquals(28, after.statement().balance());
        assertEquals(shield.pieceId(), first.ownership().possessions().carried().getFirst().pieceId());
        assertThrows(IllegalArgumentException.class, () -> world.trade().confirm(rival, rivalQuote.id(), UUID.randomUUID(), NOW));
        assertEquals(20, world.trade().balance(rival));
        assertEquals(after, world.trade().confirm(buyer, buyQuote, order, NOW.plusSeconds(50)));
        assertThrows(IllegalArgumentException.class, () -> world.trade().confirmSwap(buyer, buyQuote, 0, order, NOW));
        assertThrows(IllegalArgumentException.class, () -> world.trade().confirm(buyer, UUID.randomUUID(), order, NOW));
        assertThrows(IllegalArgumentException.class, () -> world.trade().preview(buyer, STOCK, merchant, buy, NOW));

        var sale = world.trade().preview(buyer, STOCK, merchant,
                List.of(new TradeService.Selection(Direction.SELL, shield.pieceId())), NOW);
        assertEquals(4, sale.received());
        var sold = world.trade().confirm(buyer, sale.id(), UUID.randomUUID(), NOW);
        assertEquals(32, sold.statement().balance());
        assertTrue(world.trade().browse(rival, STOCK, merchant, NOW).buybacks().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> world.trade().preview(rival, STOCK, merchant,
                List.of(new TradeService.Selection(Direction.BUYBACK, shield.pieceId())), NOW));
        var next = world(store);
        var restored = next.visits().restore(next.persistence().load("player/erin"));
        var nextZone = next.maps().openZone("map:trade-square");
        assertEquals(merchant, nextZone.npcs().getFirst().npcId());
        assertEquals(sold, next.trade().receipt(restored, sold.order()).orElseThrow());
        var buyback = List.of(new TradeService.Selection(Direction.BUYBACK, shield.pieceId()));
        var recovered = next.trade().browse(restored, STOCK, merchant, NOW.plusSeconds(15)).buybacks().getFirst();
        assertEquals(4, recovered.line().price());
        assertEquals(NOW.plusSeconds(3600), recovered.until());
        assertThrows(IllegalArgumentException.class, () -> next.trade().preview(restored, STOCK, merchant, buyback, recovered.until()));
        var offered = next.trade().preview(restored, STOCK, merchant, buyback, NOW.plusSeconds(15));
        assertEquals(recovered.until(), offered.buybackDeadlines().get(shield.pieceId()));
        var back = next.trade().confirm(restored, offered.id(), UUID.randomUUID(), NOW.plusSeconds(16));
        assertEquals(shield.pieceId(), back.statement().pieces().getFirst().item());
        assertEquals(28, back.statement().balance());
        assertTrue(next.trade().browse(restored, STOCK, merchant, NOW.plusSeconds(17)).buybacks().isEmpty());
    }

    /**
     * Check both consents and private exact replay after an uncertain commit and a service restart.
     * @throws IOException if a snapshot cannot be saved or restored
     */
    @Test
    @Tag("JADV-231")
    @Tag("JADV-231/C")
    void reservesPiecesAndReplaysOneAtomicTwoSidedExchange() throws IOException {
        var swap = world.trade().openSwap(buyer, peer, NOW);
        assertEquals(swap, world.trade().pendingSwap(peer, NOW).orElseThrow());
        world.trade().offer(buyer, swap.id(), new TradeService.Terms(List.of(), 7), NOW);
        var offer = world.trade().offer(peer, swap.id(), new TradeService.Terms(List.of(stone.pieceId()), 0), NOW);
        assertEquals(stone.name(), offer.rightPieces().getFirst().label());
        assertEquals(stone.quantity(), offer.rightPieces().getFirst().units());
        var drop = world.possessions().submit(peer, new PossessionReceipt.Order(
                UUID.randomUUID(), PossessionReceipt.Action.DROP, stone.pieceId(), null, 0, "",
                peer.player().ownership().possessions().revision(), "", null, true), NOW);
        assertEquals(PossessionReceipt.Result.REJECTED, drop.result());
        world.trade().consent(buyer, swap.id(), offer.revision(), NOW);
        long old = offer.revision();
        offer = world.trade().offer(peer, swap.id(), new TradeService.Terms(List.of(stone.pieceId()), 1), NOW);
        assertFalse(offer.leftAccepted());
        assertThrows(IllegalArgumentException.class, () -> world.trade().consent(peer, swap.id(), old, NOW));
        world.trade().consent(buyer, swap.id(), offer.revision(), NOW);
        UUID order = UUID.randomUUID();
        long revision = offer.revision();
        assertThrows(IllegalArgumentException.class, () -> world.trade().confirmSwap(peer, swap.id(), revision, order, NOW));
        assertEquals(TradeService.Phase.READY, world.trade().consent(peer, swap.id(), revision, NOW).phase());

        store.failure = Failure.BEFORE;
        assertThrows(IOException.class, () -> world.trade().confirmSwap(peer, swap.id(), revision, order, NOW));
        assertEquals(40, world.trade().balance(buyer));
        assertEquals(20, world.trade().balance(peer));
        assertTrue(world.trade().receipt(buyer, order).isEmpty());
        assertEquals(TradeService.Phase.READY, world.trade().pendingSwap(buyer, NOW).orElseThrow().phase());
        store.failure = Failure.AFTER;
        assertThrows(IOException.class, () -> world.trade().confirmSwap(peer, swap.id(), revision, order, NOW));
        assertEquals(stone.pieceId(), second.ownership().possessions().carried().getFirst().pieceId());
        var stored = world.trade().receipt(peer, order).orElseThrow();
        assertEquals(26, stored.statement().balance());
        assertEquals(stored, world.trade().confirmSwap(peer, swap.id(), revision, order, NOW.plusSeconds(3)));
        assertEquals(34, world.trade().balance(buyer));
        assertEquals(stone.pieceId(), first.ownership().possessions().carried().getFirst().pieceId());
        assertTrue(second.ownership().possessions().carried().isEmpty());
        assertEquals(Direction.RECEIVE, world.trade().receipt(buyer, order).orElseThrow().statement().pieces().getFirst().direction());

        var next = world(store);
        var restoredPeer = next.visits().restore(next.persistence().load("player/oren"));
        assertEquals(stored, next.trade().confirmSwap(restoredPeer, swap.id(), revision, order, NOW.plusSeconds(1000)));
        assertThrows(IllegalArgumentException.class, () -> next.trade().confirmSwap(restoredPeer, swap.id(), revision + 1, order, NOW));
        var stranger = next.visits().enter(player("Mercy"), SQUARE, "far");
        assertTrue(next.trade().receipt(stranger, order).isEmpty());
    }

    /**
     * Report both own shields initially, then exclude only the reserved shield at the same inventory revision.
     * @throws IOException if a test snapshot cannot be read or saved
     */
    @Test
    @Tag("JADV-244")
    @Tag("JADV-244/H")
    void showsOnlyCurrentlyEquipablePiecesOfTheSameTemplateDuringTrade() throws IOException {
        ItemTemplate template = world.persistence().load("item/uebungsschild");
        var reserved = new ItemPiece(template, UUID.randomUUID());
        var free = new ItemPiece(template, UUID.randomUUID());
        var carrier = player("Carrier", reserved, free);
        var visit = world.visits().enter(carrier, SQUARE, "near");
        world.persistence().save(carrier);
        world.persistence().save(new Wallet("carrier", 0));
        var before = world.possessions().inventory(visit, NOW);
        assertEquals(java.util.Set.of(reserved.pieceId(), free.pieceId()), before.handEquipAvailable());

        var swap = world.trade().openSwap(visit, buyer, NOW);
        world.trade().offer(visit, swap.id(), new TradeService.Terms(List.of(reserved.pieceId()), 0), NOW);
        var during = world.possessions().inventory(visit, NOW);
        assertEquals(before.possessions().revision(), during.possessions().revision());
        assertEquals(java.util.Set.of(free.pieceId()), during.handEquipAvailable());
        assertTrue(world.possessions().inventory(buyer, NOW).handEquipAvailable().isEmpty());

        world.trade().cancel(visit, swap.id());
        assertEquals(before.handEquipAvailable(), world.possessions().inventory(visit, NOW).handEquipAvailable());
    }

    /**
     * Recover a pure money swap from either side without accepting new orders or spending twice.
     * @throws IOException if a local snapshot or order cannot be written
     */
    @Test
    @Tag("JADV-231")
    @Tag("JADV-231/C")
    void recoversTheOriginalMoneyOrderWithFreshRetryIds() throws IOException {
        var swap = world.trade().openSwap(buyer, peer, NOW);
        world.trade().offer(buyer, swap.id(), new TradeService.Terms(List.of(), 7), NOW);
        long revision = world.trade().offer(peer, swap.id(), new TradeService.Terms(List.of(), 2), NOW).revision();
        world.trade().consent(buyer, swap.id(), revision, NOW);
        world.trade().consent(peer, swap.id(), revision, NOW);
        UUID order = UUID.randomUUID();
        store.failure = Failure.AFTER;
        assertThrows(IOException.class, () -> world.trade().confirmSwap(buyer, swap.id(), revision, order, NOW));
        UUID peerRetry = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,
                () -> world.trade().confirmSwap(peer, swap.id(), revision + 1, peerRetry, NOW));
        var stranger = world.visits().enter(player("Mercy"), SQUARE, "near");
        assertThrows(IllegalArgumentException.class,
                () -> world.trade().confirmSwap(stranger, swap.id(), revision, peerRetry, NOW));
        var right = world.trade().confirmSwap(peer, swap.id(), revision, peerRetry, NOW.plusSeconds(5));
        assertEquals(order, right.order());
        assertEquals(NOW, right.at());
        assertEquals(25, right.statement().balance());
        assertTrue(world.trade().receipt(peer, peerRetry).isEmpty());
        var left = world.trade().confirmSwap(buyer, swap.id(), revision, UUID.randomUUID(), NOW.plusSeconds(20));
        assertEquals(order, left.order());
        assertEquals(35, left.statement().balance());
        assertEquals(35, world.trade().balance(buyer));
        assertEquals(25, world.trade().balance(peer));
        assertNull(world.visits().tradeHold(buyer, NOW));
        assertNull(world.visits().tradeHold(peer, NOW));
        assertTrue(world.trade().pendingSwap(buyer, NOW).isEmpty());
        Wallet savedWallet = world.persistence().load("wallet/erin");
        assertEquals(1, savedWallet.version());

        var next = world(store);
        var restored = next.visits().restore(next.persistence().load("player/oren"));
        assertEquals(right, next.trade().confirmSwap(restored, swap.id(), revision, UUID.randomUUID(), NOW.plusSeconds(1000)));
        assertEquals(25, next.trade().balance(restored));
    }

    /**
     * Refresh the continuing original participant while leaving the detached object's state alone.
     * @throws IOException if a local snapshot or order cannot be written
     */
    @Test
    @Tag("JADV-231")
    @Tag("JADV-231/C")
    void recoversTheContinuingParticipantAfterTheOtherVisitEnds() throws IOException {
        var swap = world.trade().openSwap(buyer, peer, NOW);
        world.trade().offer(buyer, swap.id(), new TradeService.Terms(List.of(), 7), NOW);
        long revision = world.trade().offer(peer, swap.id(), new TradeService.Terms(List.of(stone.pieceId()), 0), NOW).revision();
        world.trade().consent(buyer, swap.id(), revision, NOW);
        world.trade().consent(peer, swap.id(), revision, NOW);
        UUID order = UUID.randomUUID();
        store.failure = Failure.AFTER;
        assertThrows(IOException.class, () -> world.trade().confirmSwap(peer, swap.id(), revision, order, NOW));
        assertTrue(first.ownership().possessions().carried().isEmpty());
        assertTrue(world.visits().leave(peer));
        Player persistedPeer = world.persistence().load("player/oren");
        var replacement = world.visits().restore(persistedPeer);
        assertTrue(persistedPeer.ownership().possessions().carried().isEmpty());
        assertEquals(Direction.GIVE, world.trade().receipt(replacement, order).orElseThrow().statement().pieces().getFirst().direction());
        assertEquals(stone.pieceId(), first.ownership().possessions().carried().getFirst().pieceId());
        assertEquals(stone.pieceId(), second.ownership().possessions().carried().getFirst().pieceId());
        assertTrue(world.trade().pendingSwap(buyer, NOW).isEmpty());
        assertEquals(TradeService.Phase.NEGOTIATING, world.trade().openSwap(buyer, replacement, NOW).phase());
    }

    /**
     * Preserve the stored display name and the canonical actor suffix during an actual cart booking.
     * @throws IOException if a local snapshot or order cannot be written
     */
    @Test
    @Tag("JADV-231")
    @Tag("JADV-231/B")
    void preservesTheSavedDisplayNameAndTheSuffixedWallet() throws IOException {
        world.persistence().save(player("Erin#2"));
        world.persistence().save(new Wallet("erin#2", 19));
        var alternate = world.visits().enter(player("erin#2"), SQUARE, "start");
        assertEquals("player:erin#2", alternate.playerId());
        var quote = world.trade().preview(alternate, STOCK, merchant,
                List.of(new TradeService.Selection(Direction.BUY, shield.pieceId())), NOW);
        var receipt = world.trade().confirm(alternate, quote.id(), UUID.randomUUID(), NOW);
        assertEquals(7, receipt.statement().balance());
        assertEquals(7, world.trade().balance(alternate));
        assertEquals(40, world.trade().balance(buyer));
        Player stored = world.persistence().load("player/erin#2");
        assertEquals("Erin#2", stored.name());
        assertEquals(shield.pieceId(), stored.ownership().possessions().carried().getFirst().pieceId());
    }

    /**
     * Check wallets, capacity, timeout and reservation release without changing unconfirmed ownership.
     * @throws IOException if a local snapshot or order cannot be written
     */
    @Test
    @Tag("JADV-231")
    @Tag("JADV-231/D")
    void rejectsCurrencyOverflowAndFullInventoryAndReleasesAbortedOrExpiredSwaps() throws IOException {
        var packed = new Player("Packed", new Inventory(java.util.stream.IntStream.range(0, 40)
                .mapToObj(index -> new GameObject("piece-" + index)).toList()));
        var crowded = world.visits().enter(packed, SQUARE, "near");
        world.persistence().save(packed);
        world.persistence().save(new Wallet("packed", 100));
        assertThrows(IllegalArgumentException.class, () -> world.trade().preview(crowded, STOCK, merchant,
                List.of(new TradeService.Selection(Direction.BUY, shield.pieceId())), NOW));
        assertEquals(100, world.trade().balance(crowded));
        assertEquals(1, world.trade().browse(buyer, STOCK, merchant, NOW).stock().size());

        ItemTemplate template = world.persistence().load("item/uebungsschild");
        ItemPiece richShield = new ItemPiece(template);
        Player rich = player("Rich", richShield);
        var richVisit = world.visits().enter(rich, SQUARE, "near");
        world.persistence().save(rich);
        world.persistence().save(new Wallet("rich", Long.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> world.trade().preview(richVisit, STOCK, merchant,
                List.of(new TradeService.Selection(Direction.SELL, richShield.pieceId())), NOW));
        assertEquals(Long.MAX_VALUE, world.trade().balance(richVisit));
        assertEquals(richShield.pieceId(), rich.ownership().possessions().carried().getFirst().pieceId());

        var cancelled = world.trade().openSwap(peer, buyer, NOW);
        world.trade().offer(peer, cancelled.id(), new TradeService.Terms(List.of(stone.pieceId()), 0), NOW);
        world.trade().cancel(buyer, cancelled.id());
        assertTrue(world.trade().pendingSwap(peer, NOW).isEmpty());

        var expires = world.trade().openSwap(peer, buyer, NOW);
        world.trade().offer(peer, expires.id(), new TradeService.Terms(List.of(stone.pieceId()), 0), NOW);
        var after = world.possessions().submit(peer, new PossessionReceipt.Order(
                UUID.randomUUID(), PossessionReceipt.Action.DROP, stone.pieceId(), null, 0, "",
                peer.player().ownership().possessions().revision(), "", null, true), expires.until());
        assertEquals(PossessionReceipt.Result.APPLIED, after.result());
        assertTrue(world.trade().pendingSwap(peer, expires.until()).isEmpty());

        ItemTemplate material = world.persistence().load("item/flusskiesel");
        ItemPiece stack = new ItemPiece(material);
        String stackMarket = "market/stack-stock";
        world.persistence().save(new Market("stack-stock", SQUARE, "merchant",
                List.of(new Market.Rate(material.id(), 3, 2)), List.of(stack)));
        var buyStack = world.trade().preview(buyer, stackMarket, merchant,
                List.of(new TradeService.Selection(Direction.BUY, stack.pieceId())), NOW);
        assertEquals(stack.quantity().longValueExact() * 3, buyStack.paid());
        world.trade().confirm(buyer, buyStack.id(), UUID.randomUUID(), NOW);
        var split = world.possessions().submit(buyer, new PossessionReceipt.Order(
                UUID.randomUUID(), PossessionReceipt.Action.SPLIT, stack.pieceId(), null, 1), NOW);
        assertEquals(PossessionReceipt.Result.APPLIED, split.result());
        var sellUnit = world.trade().preview(buyer, stackMarket, merchant,
                List.of(new TradeService.Selection(Direction.SELL, split.affectedPiece())), NOW);
        assertEquals(2, sellUnit.received());
    }

    /** @param objects checked atomic storage @return independent service graph for the supplied store */
    private World world(Store objects) {
        var persistence = new Persistence(objects);
        var objectsInWorld = new ObjectManagement(persistence);
        var maps = new WorldMaps(objectsInWorld);
        var visits = new PlayerVisits(objectsInWorld, maps);
        return new World(persistence, maps, visits, new TradeService(visits, new CombatService(visits), persistence),
                new PossessionService(visits, persistence));
    }

    /**
     * Create a character before standard world admission.
     * @param name test character
     * @param pieces initial confirmed possession
     * @return new player
     */
    private Player player(String name, ItemPiece... pieces) {
        return Player.builder().name(name).inventory(new Inventory(new ArrayList<>(List.of(pieces)))).build();
    }

    /**
     * Services for one independent server lifecycle.
     * @param persistence owned snapshot adapter
     * @param maps world area loader
     * @param visits active visit directory
     * @param trade actual trade service
     * @param possessions normal possession service
     */
    private record World(Persistence persistence, WorldMaps maps, PlayerVisits visits, TradeService trade,
                         PossessionService possessions) { }

    /** The next batch's simulated commit boundary failure. */
    private enum Failure {
        /** Before any durable state changes. */
        BEFORE,
        /** After durable state has changed but before an answer. */
        AFTER
    }

    /** Forwards to the actual adapter with one recoverable injected outcome. */
    private static final class FaultStore implements Store {
        /** Real snapshot storage. */
        private final JsonAttributeStore delegate;
        /** Optional failure of the next batch. */
        private Failure failure;

        /**
         * Wrap a real isolated snapshot directory.
         * @param delegate actual store
         */
        private FaultStore(JsonAttributeStore delegate) {
            this.delegate = delegate;
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            delegate.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            return delegate.load(id);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            Failure mode = failure;
            failure = null;
            if (mode == Failure.BEFORE) {
                throw new IOException("Synthetic pre-commit failure");
            }
            delegate.saveAll(snapshots);
            if (mode == Failure.AFTER) {
                throw new IOException("Synthetic lost committed reply");
            }
        }
    }
}
