package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.TradeHold;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.item.EquipmentValuation;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Order;
import de.jadventure.business.world.item.PossessionReceipt.Result;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions;
import jakarta.inject.Inject;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Confirm ownership, ground transfers and inventory projections under the current visit.
 *
 * <p>Submit ordinary orders with the observed inventory revision and a stable order ID. The service stages the holdings
 * and any ground change against the active area. Durable confirmation precedes publication of the new ownership. A
 * receipt lookup can recover the original outcome without executing the transfer again.</p>
 *
 * <p>Read inventory through the same visit to obtain the owner's allowed projection. Interactions owned by other
 * gameplay authorities enter through their corresponding service and share the possession booking rules.</p>
 */
@Singleton
public final class PossessionService {
    /** Maximum whole-cell pickup distance along shared edges. */
    private static final long PICKUP_REACH = 1;
    /** Verifies player and area lifetime across an atomic booking. */
    private final PlayerVisits visits;
    /** Authority for out-of-combat storage and saved outfit switches. */
    private final Provider<CombatService> combat;
    /** Reads the latest state and commits the proposed snapshot batch. */
    private final Persistence persistence;
    /** Exact pending ground image where a write or its readback failed on a live area. */
    private final Map<Area, Area> unconfirmedGround = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Wire the authority for active visits and persistent snapshot transactions.
     * @param visits server's player visit service
     * @param persistence server's persistence service
     * @param combat lazy existing authority because combat can call possession-backed reward booking
     */
    @Inject
    public PossessionService(PlayerVisits visits, Persistence persistence, Provider<CombatService> combat) {
        this.visits = Objects.requireNonNull(visits, "visits");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.combat = Objects.requireNonNull(combat, "combat");
    }

    /**
     * Wire an isolated graph with an explicitly shared combat service.
     * @param visits server's player visit service
     * @param persistence server's persistence service
     * @param combat existing combat authority
     */
    public PossessionService(PlayerVisits visits, Persistence persistence, CombatService combat) {
        this(visits, persistence, () -> combat);
    }

    /**
     * Wire an isolated application graph with no already running combat service.
     * @param visits server's player visit service
     * @param persistence server's persistence service
     */
    public PossessionService(PlayerVisits visits, Persistence persistence) {
        this(visits, persistence, new CombatService(visits));
    }

    /**
     * Confirm a new order or return the player's original durable result for an equivalent retry.
     * @param visit current server-side player token
     * @param order stable command ID, action and parameters
     * @param now authoritative server time used for this decision and any refill deadline
     * @return the original or new durable decision
     * @throws IllegalStateException if the visit is no longer active
     * @throws IllegalArgumentException if the order ID or player base attributes differ from storage,
     *                                  or the concrete player lacks a public Attributes constructor
     * @throws IOException if a snapshot cannot be read or the booking cannot commit
     */
    public PossessionReceipt submit(PlayerVisits.Visit visit, Order order, Instant now) throws IOException {
        Objects.requireNonNull(order, "order");
        Objects.requireNonNull(now, "server time");
        if (order.action() == PossessionReceipt.Action.CLAIM || order.action() == PossessionReceipt.Action.FIRE_AMMUNITION) {
            throw new IllegalArgumentException("The owning game service confirms this order");
        }
        return visits.duringVisit(visit, (player, area, location) -> book(visit, player, area, location.cell(), order, now));
    }

    /**
     * Read an original receipt for the active visit without resubmitting its command.
     * @param visit current authorized character visit
     * @param orderId durable order UUID
     * @return the owner's committed receipt, if present
     * @throws IOException if the saved inventory cannot be read
     * @throws IllegalStateException if the visit is no longer active
     */
    public java.util.Optional<PossessionReceipt> receipt(PlayerVisits.Visit visit, UUID orderId) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            recoverGround(area);
            return committedPlayer(player).ownership().possessions().receipt(orderId);
        });
    }

    /**
     * Read private possessions and current storage access for the exact authorized visit.
     * @param visit current authorized character visit
     * @return private confirmed inventory and access to personal storage
     * @throws IOException if the current inventory snapshot cannot be read
     */
    public InventoryView inventory(PlayerVisits.Visit visit) throws IOException {
        return inventory(visit, Instant.now());
    }

    /**
     * Read private possessions and current eligibility at a specific server time.
     * @param visit current authorized character visit
     * @param now authoritative time when checking trade reservations
     * @return private confirmed inventory and currently available actions
     * @throws IOException if the current inventory snapshot cannot be read
     */
    InventoryView inventory(PlayerVisits.Visit visit, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            var held = committedPlayer(player).ownership().possessions();
            boolean alive = player.combatVitals().alive();
            boolean storageOpen = alive && atStorage(area, location.cell()) && combat.get().trainingAvailable(visit);
            var available = alive ? availableEquipment(player, held, visits.tradeHold(visit, now))
                    : new EquipmentEligibility(Set.of(), Set.of());
            return new InventoryView(held, storageOpen ? held.stored() : List.of(), storageOpen,
                    player.carryingCapacityGrams(), available.hands(), available.clothing());
        });
    }

    /**
     * Determine which owned carried pieces could be equipped using the same staged swap and limits as booking.
     * @param player currently admitted owner
     * @param owned original committed possession state
     * @param hold current trade reservation, if any
     * @return exact IDs eligible at the time of this read for hands or clothing
     */
    private EquipmentEligibility availableEquipment(Player player, Possessions owned, TradeHold hold) {
        var hands = new HashSet<UUID>();
        var clothing = new HashSet<UUID>();
        for (var item : owned.carried()) {
            UUID id = item.pieceId();
            boolean hand = item.kind().held();
            if (owned.equipmentChoices(item).isEmpty() || reserved(hold, id)) {
                continue;
            }
            try {
                if (ownershipAllowed(player, hold, owned, equip(player, owned, id))) {
                    (hand ? hands : clothing).add(id);
                }
            } catch (IllegalArgumentException invalidSwap) {
                // This candidate cannot displace the current equipment within the carrying limit.
            }
        }
        return new EquipmentEligibility(Set.copyOf(hands), Set.copyOf(clothing));
    }

    /**
     * Current placement candidates grouped by the type of confirmed equipment operation.
     * @param hands ready candidates for the ordinary hand slots
     * @param clothing ready candidates for the fixed clothing slots
     */
    private record EquipmentEligibility(Set<UUID> hands, Set<UUID> clothing) { }

    /**
     * Remove due ground copies on the normal area persistence boundary.
     * @param visit current authorized caller's exact loaded area
     * @param now authoritative real time
     * @return whether any expired ground pieces have been removed
     * @throws IOException if the area cannot commit the updated ground list
     */
    public boolean expireDrops(PlayerVisits.Visit visit, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            boolean recovered = recoverGround(area);
            if (area.drops().stream().noneMatch(drop -> drop.expired(now))) {
                return recovered;
            }
            Area detached = persistence.copyArea(area);
            detached.expireDrops(now);
            detached.stageGroundVersion();
            try {
                persistence.commitGround(detached);
            } catch (IOException failed) {
                unconfirmedGround.put(area, detached);
                throw failed;
            }
            area.publishGround(detached);
            return true;
        });
    }

    /**
     * Reconcile a previously uncertain ground transaction before issuing receipts or staging another image.
     * The caller already holds the exact live area's monitor.
     * @param area current authorized loaded area
     * @return whether the original pending image was durably committed and published now
     * @throws IOException if the persisted result still cannot be proved
     */
    private boolean recoverGround(Area area) throws IOException {
        Area candidate = unconfirmedGround.get(area);
        if (candidate == null) {
            return false;
        }
        long base = area.attributes().snapshotVersion();
        Area saved;
        try {
            saved = persistence.load(PersistenceId.getId(area));
        } catch (java.nio.file.NoSuchFileException absent) {
            if (base != 0) {
                throw absent;
            }
            unconfirmedGround.remove(area);
            return false;
        }
        var stored = saved.attributes();
        if (stored.snapshotVersion() == base) {
            unconfirmedGround.remove(area);
            return false;
        }
        if (!stored.equals(candidate.attributes())) {
            throw new IOException("Ground outcome could not be reconciled for " + PersistenceId.getId(area));
        }
        area.publishGround(candidate);
        unconfirmedGround.remove(area);
        return true;
    }

    /**
     * Current contact with an authored, walkable private storage station.
     * @param area current authorized area
     * @param player confirmed cell
     * @return whether an accessible storage contact is adjacent or underfoot
     */
    private static boolean atStorage(Area area, Cell player) {
        return area.map().storageContacts().values().stream().anyMatch(cell -> distance(player, cell) <= PICKUP_REACH
                && area.isCellOpen(cell));
    }

    /**
     * Cardinal contact distance.
     * @param from current confirmed cell
     * @param to ground piece or equipment contact
     * @return exact Manhattan distance in cells
     */
    private static long distance(Cell from, Cell to) {
        return Math.abs((long) from.x() - to.x()) + Math.abs((long) from.y() - to.y());
    }

    /**
     * Private inventory reading of the current player's confirmed state.
     * @param possessions authoritative confirmed possession state
     * @param availableStorage private stored items when contact is authorized
     * @param storageOpen whether the player may access the listed storage now
     * @param capacityGrams current unloaded carrying threshold in grams
     * @param handEquipAvailable exact carried pieces eligible for ordinary hand equip
     * @param clothingEquipAvailable exact carried pieces eligible for an apparel slot
     */
    public record InventoryView(Possessions possessions, List<ItemPiece> availableStorage,
                                boolean storageOpen, long capacityGrams, Set<UUID> handEquipAvailable,
                                Set<UUID> clothingEquipAvailable) { }

    /**
     * Prepare the complete change and publish only after the store has committed the batch.
     * @param visit exact token for current area, combat and trade reservations
     * @param player currently admitted player
     * @param area live area guarded by its monitor
     * @param position confirmed player cell
     * @param order complete submitted order
     * @param now authoritative time
     * @return durable decision
     * @throws IOException if the current or new snapshot cannot be read or written
     */
    private PossessionReceipt book(PlayerVisits.Visit visit, Player player, Area area, Cell position, Order order, Instant now) throws IOException {
        recoverGround(area);
        Player saved = committedPlayer(player);
        Player.Ownership previous = saved.ownership();
        Possessions owned = previous.possessions();
        var existing = owned.receipt(order.id());
        if (existing.isPresent()) {
            PossessionReceipt receipt = existing.orElseThrow();
            if (!receipt.order().equals(order)) {
                throw new IllegalArgumentException("Possession order ID already used: " + order.id());
            }
            player.publishOwnership(previous);
            return receipt;
        }

        var hold = visits.tradeHold(visit, now);
        Change change = player.combatVitals().alive() && !reserved(hold, order.pieceId()) && !reserved(hold, order.target())
                ? prepare(visit, player, area, position, order, now, owned)
                : Change.rejected(owned);
        if (!ownershipAllowed(player, hold, owned, change.owned())) {
            change = Change.rejected(owned);
        }
        long revision = change.result() == Result.APPLIED ? Math.incrementExact(owned.revision()) : owned.revision();
        var receipt = new PossessionReceipt(order, change.result(), change.affected(), revision, now);
        var ownership = new Player.Ownership(Math.incrementExact(previous.snapshotVersion()), change.owned().confirmed(receipt));
        try {
            persistence.commitPossession(player, ownership, saved.name(), change.area());
        } catch (IOException failed) {
            if (change.area() != null) {
                unconfirmedGround.put(area, change.area());
            }
            throw failed;
        }
        if (change.area() != null) {
            area.publishGround(change.area());
        }
        player.publishOwnership(ownership);
        return receipt;
    }

    /**
     * Check whether this piece is directly reserved by a current trade.
     * @param hold current trade reservation, if any
     * @param id exact piece key, or null for an order without a target
     * @return whether the exact piece is held
     */
    private static boolean reserved(TradeHold hold, UUID id) {
        return hold != null && id != null && hold.items().contains(id);
    }

    /**
     * Check carrying limits and preserve pieces reserved by a trade through any proposed operation.
     * @param player admitted owner
     * @param hold current trade reservation, if any
     * @param before committed inventory
     * @param proposed proposed full inventory after the operation
     * @return whether the ownership change meets both conditions
     */
    private static boolean ownershipAllowed(Player player, TradeHold hold, Possessions before, Possessions proposed) {
        return player.acceptsCarriedSlots(before, proposed)
                && (hold == null || !changesHeldPieces(hold.items(), before, proposed));
    }

    /**
     * Ensure an indirect inventory operation leaves the exact reserved carried pieces unchanged.
     * @param held IDs reserved by the current trade
     * @param before committed inventory
     * @param proposed proposed full inventory after the operation
     * @return whether a reserved piece was modified or moved
     */
    private static boolean changesHeldPieces(Set<UUID> held, Possessions before, Possessions proposed) {
        for (UUID id : held) {
            var original = before.carried().stream().filter(piece -> piece.pieceId().equals(id)).findFirst();
            var updated = proposed.carried().stream().filter(piece -> piece.pieceId().equals(id)).findFirst();
            if (!original.map(ItemPiece::attributes).equals(updated.map(ItemPiece::attributes))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Prefer the current committed snapshot even when admission received an older player object.
     * @param player admitted player
     * @return saved player, or the live player before their first save
     * @throws IllegalArgumentException if the active player differs from the saved base attributes
     * @throws IOException if a present snapshot is unreadable
     */
    Player committedPlayer(Player player) throws IOException {
        return persistence.committedPlayer(player);
    }

    /**
     * Select and stage the same legal swap used by the private equipment comparison.
     * @param player exact wearer with confirmed attributes
     * @param owned original ownership state
     * @param piece exact carried target
     * @return staged equipment according to the current authored rules
     * @throws IllegalArgumentException if the base piece cannot currently be worn
     */
    private Possessions equip(Player player, Possessions owned, UUID piece) {
        ItemPiece target = owned.carriedPiece(piece);
        if (equipmentFailure(player, target).isPresent()) {
            throw new IllegalArgumentException("Equipment requirements are not met");
        }
        return owned.equip(piece, item -> equipmentLevel(player, item));
    }

    /**
     * Find the shared reason ordinary equipment would be unavailable to this wearer.
     * @param player exact confirmed wearer
     * @param item private viewed piece
     * @return first base piece eligibility failure
     */
    Optional<String> equipmentFailure(Player player, ItemPiece item) {
        if (!player.combatVitals().alive()) {
            return Optional.of("Wearer is incapacitated");
        }
        if (item.wear() != null && item.wear().remaining() == 0) {
            return Optional.of("No durability remaining");
        }
        return item.value() == null ? Optional.empty()
                : EquipmentValuation.effective(item.value(), player.career(), visits.equipmentProfile()).unavailable();
    }

    /**
     * Rate an existing competitor under the same runtime profile as the comparison and combat.
     * @param player confirmed wearer
     * @param item authenticated piece under consideration
     * @return independently usable equipment level
     */
    int equipmentLevel(Player player, ItemPiece item) {
        return item.value() == null || equipmentFailure(player, item).isPresent() ? 0
                : EquipmentValuation.effective(item.value(), player.career(), visits.equipmentProfile()).usableLevel();
    }

    /**
     * Stage an order independently of live objects and convert an invalid operation to a durable rejection.
     * @param visit exact current player authority
     * @param player currently admitted wearer
     * @param area visit's live area
     * @param position confirmed player cell
     * @param order submitted order
     * @param now authoritative decision time
     * @param owned original committed possession state
     * @return staged result and any changed objects
     * @throws IOException if a confirmed personal delivery affecting this action cannot be read
     */
    private Change prepare(PlayerVisits.Visit visit, Player player, Area area, Cell position, Order order, Instant now, Possessions owned)
            throws IOException {
        UUID id = order.pieceId();
        if (order.expectedRevision() != null && order.expectedRevision() != owned.revision()) {
            return new Change(Result.STALE, owned, null, null);
        }
        if ((order.action().requiresRevision() && order.expectedRevision() == null)
                || (order.action().requiresConfirmation() && !order.confirmed())) {
            return Change.rejected(owned);
        }
        if (switch (order.action()) {
            case DROP, DESTROY, SPLIT, MERGE -> true;
            default -> false;
        }) {
            var protectedItems = QuestCustody.protectedPieces(persistence, visit.playerId(), now);
            if (protectedItems.contains(id) || order.target() != null && protectedItems.contains(order.target())) {
                return Change.rejected(owned);
            }
        }
        try {
            return switch (order.action()) {
                case PICKUP -> pickup(area, position, id, visit.playerId(), now, owned);
                case DROP -> drop(area, position, id, visit.playerId(), now, owned);
                case DESTROY -> Change.applied(owned.drop(id), id);
                case EQUIP -> Change.applied(equip(player, owned, id), id);
                case UNEQUIP -> Change.applied(owned.unequip(id), id);
                case STORE -> atStorage(area, position) && combat.get().trainingAvailable(visit)
                        ? Change.applied(owned.store(id), id) : Change.rejected(owned);
                case RETRIEVE -> atStorage(area, position) && combat.get().trainingAvailable(visit)
                        ? Change.applied(owned.retrieve(id), id) : Change.rejected(owned);
                case EQUIP_BAG -> Change.applied(owned.equipBag(id, order.bagSlot()), id);
                case UNEQUIP_BAG -> Change.applied(owned.unequipBag(id), id);
                case PACK -> Change.applied(owned.pack(id, order.target()), id);
                case UNPACK -> Change.applied(owned.unpack(id, order.target()), id);
                case SAVE_SET -> atStorage(area, position) && combat.get().trainingAvailable(visit)
                        ? Change.applied(owned.saveEquipmentSet(order.setName()), null) : Change.rejected(owned);
                case APPLY_SET -> combat.get().trainingAvailable(visit)
                        ? Change.applied(owned.applyEquipmentSet(order.setName()), null) : Change.rejected(owned);
                case SPLIT -> {
                    UUID splitId = UUID.randomUUID();
                    yield Change.applied(owned.split(id, order.amount(), splitId), splitId);
                }
                case MERGE -> Change.applied(owned.merge(id, order.target()), order.target());
                case CLAIM, FIRE_AMMUNITION -> throw new IllegalArgumentException("Order requires its own transaction");
            };
        } catch (IllegalArgumentException rejected) {
            return Change.rejected(owned);
        }
    }

    /**
     * Stage transfer of the exact item at a reachable ground cell.
     * @param area visit's live area
     * @param position confirmed player cell
     * @param id ground piece ID
     * @param owner exact authorized player key
     * @param now authoritative time used for a site refill
     * @param owned committed possession state
     * @return staged transfer or an unchanged durable rejection
     */
    private Change pickup(Area area, Cell position, UUID id, String owner, Instant now, Possessions owned) {
        var cell = area.groundCell(id, owner, now);
        if (cell.isEmpty()) {
            return new Change(Result.UNAVAILABLE, owned, null, null);
        }
        Cell target = cell.orElseThrow();
        if (distance(position, target) > PICKUP_REACH || !area.isCellOpen(target)) {
            return new Change(Result.OUT_OF_REACH, owned, null, null);
        }
        Area detached = persistence.copyArea(area);
        var piece = detached.takeGroundPiece(id, owner, now).orElseThrow();
        var intake = owned.receivePickup(piece);
        detached.expireDrops(now);
        detached.stageGroundVersion();
        return new Change(Result.APPLIED, intake.possessions(), detached, intake.affected());
    }

    /**
     * Stage placing a carried piece at the player's current cell.
     * @param area visit's live area
     * @param position confirmed player cell
     * @param id carried piece ID
     * @param owner canonical authorized character
     * @param now authoritative drop time
     * @param owned committed possession state
     * @return staged drop state
     */
    private Change drop(Area area, Cell position, UUID id, String owner, Instant now, Possessions owned) {
        var piece = owned.carriedPiece(id);
        var replacement = owned.drop(id);
        Area detached = persistence.copyArea(area);
        detached.expireDrops(now);
        detached.dropPiece(position, piece, owner, now);
        detached.stageGroundVersion();
        return new Change(Result.APPLIED, replacement, detached, id);
    }

    /**
     * Detached post-order state with no change exposed to live readers.
     * @param result decision to be persisted
     * @param owned original or changed item state
     * @param area staged area if ground changed, otherwise null
     * @param affected affected piece ID for a success, otherwise null
     */
    private record Change(Result result, Possessions owned, Area area, UUID affected) {
        /**
         * Keep the original possession state and omit every staged ground change.
         * @param owned original possession state
         * @return rejection eligible for a receipt-only commit
         */
        private static Change rejected(Possessions owned) {
            return new Change(Result.REJECTED, owned, null, null);
        }

        /**
         * Stage a successful change entirely within the player's inventory.
         * @param owned updated possession state
         * @param affected affected piece ID
         * @return staged success
         */
        private static Change applied(Possessions owned, UUID affected) {
            return new Change(Result.APPLIED, owned, null, affected);
        }
    }
}
