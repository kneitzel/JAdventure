package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.craft.CraftBook;
import de.jadventure.business.world.craft.CraftBook.Action;
import de.jadventure.business.world.craft.CraftBook.Receipt;
import de.jadventure.business.world.craft.CraftBook.Work;
import de.jadventure.business.world.craft.CraftRecipe;
import de.jadventure.business.world.item.EquipmentValuation;
import de.jadventure.business.world.item.EquipmentValue;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Confirm workshop work, materials and results for a current character visit.
 *
 * <p>Check a recipe at its required station, then begin with a new order ID, the confirmed recipe and inventory
 * revisions, and the selected tool and any input piece. The resulting booking gives the server's ready and expiry
 * times. Finish or cancel the same order. {@link #receipt(Visit, UUID)} recovers a confirmed result after a lost
 * reply.</p>
 *
 * <p>The service owns the workshop checks and durable effects on the character's holdings, tool wear and profession
 * progress. The wire adapter translates those decisions for the requester.</p>
 */
@Singleton
public final class CraftService {
    /** One independently confirmable unit takes two seconds. */
    private static final Duration UNIT_TIME = Duration.ofSeconds(2);
    /** A reserved unit remains available for a bounded time. */
    private static final Duration HOLD_TIME = Duration.ofMinutes(2);
    /** Exact visit and movement authority. */
    private final PlayerVisits visits;
    /** Ordered combat and its station interaction boundary. */
    private final CombatService combat;
    /** Confirmed personal inventory and ownership base versions. */
    private final PossessionService possessions;
    /** Normal offline definitions and atomic saved state. */
    private final Persistence persistence;

    /**
     * Bind workshop commands to world admission and the existing attribute store.
     * @param visits authoritative world admission
     * @param combat ordered combat handling
     * @param possessions authoritative inventory
     * @param persistence normal atomic store
     */
    public CraftService(PlayerVisits visits, CombatService combat, PossessionService possessions, Persistence persistence) {
        this.visits = visits;
        this.combat = combat;
        this.possessions = possessions;
        this.persistence = persistence;
    }

    /**
     * Read the current character's own known recipes and original work receipts.
     * @param visit current authorized character
     * @return the private confirmed craft book
     * @throws IOException if a saved book cannot be read
     */
    public CraftBook status(Visit visit) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> book(visit));
    }

    /**
     * Read an original receipt and synchronize the live inventory before publishing the success.
     * @param visit current authorized character
     * @param order exact original order
     * @return confirmed result and original identities
     * @throws IOException if the book or confirmed inventory cannot be read
     */
    public Receipt receipt(Visit visit, UUID order) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            Receipt receipt = book(visit).receipt(order).orElseThrow(() -> new IllegalArgumentException("WORK_UNAVAILABLE"));
            player.publishOwnership(possessions.committedPlayer(player).ownership());
            return receipt;
        });
    }

    /**
     * Learn an authored recipe at its reachable station without consuming any material.
     * @param visit exact current trainee
     * @param key authoring recipe key
     * @return checked recipe and profession data
     * @throws IOException if the book or recipe cannot be read or saved
     */
    public CraftRecipe learn(Visit visit, String key) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            CraftRecipe recipe = recipe(key);
            requireStation(visit, area, location.cell(), recipe);
            CraftBook old = book(visit);
            CraftBook next = old.learn(recipe.name());
            if (next != old) {
                persistence.commitCraftBook(next);
            }
            return recipe;
        });
    }

    /**
     * Reserve one exact work unit only after validating its station and all inputs.
     * @param visit exact authorized crafter
     * @param intent original order and selected identities
     * @param now authoritative wall clock
     * @return previously confirmed result or the reserved work
     * @throws IOException if the recipe, inventory or reservation cannot be read or committed
     */
    public Booking begin(Visit visit, Intent intent, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            CraftBook book = book(visit);
            var prior = book.receipt(intent.order());
            if (prior.isPresent()) {
                Receipt result = prior.orElseThrow();
                requireSame(result.work(), intent);
                player.publishOwnership(possessions.committedPlayer(player).ownership());
                return new Booking(result.work(), prior);
            }
            var pending = book.pending().filter(work -> work.visit().equals(visit.token()) && now.isBefore(work.expires()));
            if (pending.isPresent()) {
                Work work = pending.orElseThrow();
                requireSame(work, intent);
                return new Booking(work, Optional.empty());
            }
            CraftRecipe recipe = recipe(intent.recipe());
            requireStation(visit, area, location.cell(), recipe);
            if (!book.known().contains(recipe.name()) || recipe.revision() != intent.recipeRevision()) {
                throw new IllegalArgumentException("WORK_RECIPE_UNAVAILABLE");
            }
            Possessions owned = possessions.committedPlayer(player).ownership().possessions();
            if (owned.revision() != intent.inventoryRevision()) {
                throw new IllegalArgumentException("WORK_INVENTORY_CHANGED");
            }
            var work = new Work(intent.order(), visit.token(), intent.action(), recipe.name(), recipe.revision(),
                    intent.inventoryRevision(), visit.movementVersion(), intent.tool(), intent.item(), now.plus(UNIT_TIME),
                    now.plus(HOLD_TIME));
            if (!player.acceptsCarriedSlots(owned, plan(visit, owned, work, recipe, now).possessions())) {
                throw new IllegalArgumentException("WORK_CAPACITY");
            }
            persistence.commitCraftBook(book.begin(work));
            return new Booking(work, Optional.empty());
        });
    }

    /**
     * Commit one timely reserved unit and its original result, or replay its receipt.
     * @param visit exact current visitor
     * @param order original choice identity
     * @param now authoritative wall time
     * @return original outcome
     * @throws IOException if a confirmed input or durable booking cannot be read or written
     */
    public Receipt finish(Visit visit, UUID order, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            CraftBook book = book(visit);
            var prior = book.receipt(order);
            Player saved = possessions.committedPlayer(player);
            if (prior.isPresent()) {
                player.publishOwnership(saved.ownership());
                return prior.orElseThrow();
            }
            Work work = ownedWork(visit, order, book);
            if (now.isBefore(work.ready())) {
                throw new IllegalArgumentException("WORK_TOO_EARLY");
            }
            CraftRecipe recipe = recipe(work.recipe());
            var stock = saved.ownership();
            if (!now.isBefore(work.expires()) || work.movement() != visit.movementVersion()
                    || work.stockVersion() != stock.possessions().revision() || work.recipeRevision() != recipe.revision()) {
                persistence.commitCraftBook(book.cancel());
                throw new IllegalArgumentException("WORK_BASIS_CHANGED");
            }
            requireStation(visit, area, location.cell(), recipe);
            Plan plan = plan(visit, stock.possessions(), work, recipe, now);
            if (!player.acceptsCarriedSlots(stock.possessions(), plan.possessions())) {
                throw new IllegalArgumentException("WORK_CAPACITY");
            }
            var staged = new Player.Ownership(Math.incrementExact(stock.snapshotVersion()), plan.possessions());
            var receipt = new Receipt(work, plan.pieces(), now, plan.remaining());
            persistence.commitCraft(player, saved.name(), staged, book.confirm(receipt, recipe.craft()));
            player.publishOwnership(staged);
            return receipt;
        });
    }

    /**
     * Cancel only the exact pending work in this current visit.
     * @param visit current authorized crafter
     * @param order exact original work identity
     * @throws IOException if the book cannot be restored or committed
     */
    public void cancel(Visit visit, UUID order) throws IOException {
        visits.duringVisit(visit, (player, area, location) -> {
            CraftBook book = book(visit);
            ownedWork(visit, order, book);
            persistence.commitCraftBook(book.cancel());
            return null;
        });
    }

    /**
     * Compare a rated item visible in the owner's confirmed inventory.
     * @param visit exact current owner
     * @param piece selected identified equipment piece
     * @return rating, effective properties and displaced pieces
     * @throws IOException if the confirmed inventory cannot be read
     */
    public Comparison compare(Visit visit, UUID piece) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            var owned = possessions.committedPlayer(player).ownership().possessions();
            var original = owned.findPiece(piece)
                    .orElseThrow(() -> new IllegalArgumentException("WORK_ITEM_UNAVAILABLE"));
            if (original.value() == null) {
                throw new IllegalArgumentException("WORK_ITEM_UNRATED");
            }
            var evaluated = EquipmentValuation.effective(original.value(), player.career());
            if (owned.equipped().contains(original)) {
                return new Comparison(original, evaluated, List.of(), 0);
            }
            var displaced = owned.displacedEquipment(original);
            double oldLevel = displaced.stream().mapToInt(item -> item.value() == null ? 0
                    : EquipmentValuation.effective(item.value(), player.career()).usableLevel()).average().orElse(0);
            return new Comparison(original, evaluated, displaced.stream().map(ItemPiece::pieceId).toList(),
                    Double.compare(evaluated.usableLevel(), oldLevel));
        });
    }

    /**
     * Stage full work and wear under the current inventory version.
     * @param visit current exact character
     * @param owned original confirmed inventory
     * @param work exact reservation
     * @param recipe matching authored revision
     * @param now authoritative time for current trade reservations
     * @return detached inventory and result metadata
     * @throws IOException if an output or material template cannot be read
     */
    private Plan plan(Visit visit, Possessions owned, Work work, CraftRecipe recipe, Instant now) throws IOException {
        var hold = visits.tradeHold(visit, now);
        Set<UUID> reserved = hold == null ? Set.of() : hold.items();
        ItemPiece tool = owned.carriedPiece(work.tool());
        if (!tool.templateId().equals(recipe.tool()) || reserved.contains(tool.pieceId())) {
            throw new IllegalArgumentException("WORK_TOOL_UNAVAILABLE");
        }
        ItemPiece worn = tool.wearOne();
        var carry = new ArrayList<>(owned.carried());
        carry.set(carry.indexOf(tool), worn);
        var awarded = new ArrayList<UUID>();
        if (work.action() == Action.FORGE) {
            consume(carry, recipe.materials(), reserved);
            ItemTemplate template = template(recipe.output());
            var rating = EquipmentValuation.rate(template, recipe.revision(), recipe.slot(), recipe.quality(), recipe.level(),
                    recipe.weights());
            ItemPiece piece = new ItemPiece(template).withValue(rating);
            carry.add(piece);
            awarded.add(piece.pieceId());
        } else {
            ItemPiece original = owned.carriedPiece(work.item().orElseThrow());
            if (original.value() == null || original.starter() != null || !original.templateId().equals(recipe.output())
                    || reserved.contains(original.pieceId())) {
                throw new IllegalArgumentException("WORK_ITEM_UNAVAILABLE");
            }
            if (work.action() == Action.SALVAGE) {
                carry.remove(original);
                for (var output : recipe.salvage().entrySet()) {
                    receiveUnits(carry, template(output.getKey()), output.getValue(), awarded);
                }
            } else {
                consume(carry, recipe.materials(), reserved);
                var rating = original.value();
                var addition = new EquipmentValue.Bonus("PRIMARY", rating.budget().divide(BigDecimal.valueOf(10)),
                        Math.max(1, rating.level() / 2), 8);
                carry.set(carry.indexOf(original), original.withValue(rating.enhance(addition, work.action() == Action.SOCKET)));
                awarded.add(original.pieceId());
            }
        }
        return new Plan(owned.transferred(carry), List.copyOf(awarded), worn.wear().remaining());
    }

    /**
     * Consume exact carried units and preserve the identities of all surviving stacks.
     * @param carry checked mutable staged inventory
     * @param materials exact approved quantities
     * @param reserved exact pieces excluded by a separate current order
     * @throws IllegalArgumentException if an approved amount is unavailable
     */
    private static void consume(List<ItemPiece> carry, Map<String, Integer> materials, Set<UUID> reserved) {
        for (var entry : materials.entrySet()) {
            int needed = entry.getValue();
            for (var cursor = carry.listIterator(); cursor.hasNext() && needed > 0;) {
                ItemPiece piece = cursor.next();
                if (!piece.templateId().equals(entry.getKey()) || reserved.contains(piece.pieceId())) {
                    continue;
                }
                BigInteger count = BigInteger.valueOf(needed);
                if (piece.quantity().compareTo(count) <= 0) {
                    needed -= piece.quantity().intValueExact();
                    cursor.remove();
                } else {
                    cursor.set(piece.withQuantity(piece.pieceId(), piece.quantity().subtract(count)));
                    needed = 0;
                }
            }
            if (needed != 0) {
                throw new IllegalArgumentException("WORK_MATERIALS_UNAVAILABLE");
            }
        }
    }

    /**
     * Create recovered pieces with the authored template's original stack bounds.
     * @param carry staged inventory
     * @param template reusable approved recovered material
     * @param amount whole number of recovered units
     * @param awarded resulting IDs
     */
    private static void receiveUnits(List<ItemPiece> carry, ItemTemplate template, int amount, List<UUID> awarded) {
        int left = amount;
        while (left > 0) {
            var piece = new ItemPiece(template);
            int units = piece.maximum().min(BigInteger.valueOf(left)).intValueExact();
            carry.add(piece.stackSize().isEmpty() ? piece : piece.withQuantity(piece.pieceId(), BigInteger.valueOf(units)));
            awarded.add(piece.pieceId());
            left -= units;
        }
    }

    /**
     * Check the same authored station and current attack boundary at each stage.
     * @param visit current exact visitor
     * @param area current managed area
     * @param position confirmed source
     * @param recipe authored station authority
     * @throws IllegalArgumentException if the station is unavailable to the current character
     */
    private void requireStation(Visit visit, Area area, Cell position, CraftRecipe recipe) {
        Cell station = area.map().entry(recipe.entry()).orElse(null);
        if (!visit.location().areaId().equals(recipe.area()) || !combat.trainingAvailable(visit) || station == null
                || !area.isCellOpen(station) || Math.abs((long) station.x() - position.x()) + Math.abs((long) station.y() - position.y()) > 1) {
            throw new IllegalArgumentException("WORK_STATION_UNAVAILABLE");
        }
    }

    /**
     * Resolve an order only on its original visit and stable order key.
     * @param visit current authorized visitor
     * @param order original chosen command ID
     * @param book current private workshop state
     * @return valid reservation for this exact visit
     */
    private static Work ownedWork(Visit visit, UUID order, CraftBook book) {
        return book.pending().filter(work -> work.visit().equals(visit.token()) && work.order().equals(order))
                .orElseThrow(() -> new IllegalArgumentException("WORK_UNAVAILABLE"));
    }

    /**
     * Require an identical repeat if someone reuses an existing order.
     * @param work original reservation or receipt
     * @param intent requested repeat
     * @throws IllegalArgumentException if any original parameters differ
     */
    private static void requireSame(Work work, Intent intent) {
        if (!work.order().equals(intent.order()) || work.action() != intent.action() || !work.recipe().equals(intent.recipe())
                || work.recipeRevision() != intent.recipeRevision() || work.stockVersion() != intent.inventoryRevision()
                || !work.tool().equals(intent.tool()) || !work.item().equals(intent.item())) {
            throw new IllegalArgumentException("WORK_ORDER_CONFLICT");
        }
    }

    /**
     * Load the correct private workshop snapshot.
     * @param visit authorized character
     * @return current or empty personal workshop book
     * @throws IOException if an existing book cannot be read
     */
    private CraftBook book(Visit visit) throws IOException {
        try {
            return persistence.load(CraftBook.address(visit.playerId()));
        } catch (NoSuchFileException absent) {
            return new CraftBook(visit.playerId());
        }
    }

    /**
     * Resolve an authoring definition by its stable key.
     * @param key authoring recipe key
     * @return matching engine definition
     * @throws IOException if the recipe cannot be read
     */
    private CraftRecipe recipe(String key) throws IOException {
        if (!key.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
            throw new IllegalArgumentException("WORK_RECIPE_UNAVAILABLE");
        }
        return persistence.load("recipe/" + key);
    }

    /**
     * Read a reusable template from the normal authored item namespace.
     * @param id canonical item template identity
     * @return original definition
     * @throws IOException if the item is unavailable
     */
    private ItemTemplate template(String id) throws IOException {
        return persistence.load("item/" + id.substring("item:".length()));
    }

    /**
     * Authorized unit using announced terms and ownership.
     * @param order original command ID
     * @param action checked workshop operation
     * @param recipe authoring key
     * @param recipeRevision exact shown authoring version
     * @param inventoryRevision exact shown ownership revision
     * @param tool exact available tool identity
     * @param item exact selected equipment when required
     */
    public record Intent(UUID order, Action action, String recipe, long recipeRevision, long inventoryRevision, UUID tool,
                         Optional<UUID> item) { }

    /**
     * Original timed reservation or an already committed outcome.
     * @param work exact original work
     * @param receipt committed output if this was a duplicate start
     */
    public record Booking(Work work, Optional<Receipt> receipt) { }

    /**
     * Private comparison with the confirmed equipment that would be replaced.
     * @param piece current authorized rating source
     * @param effective active and potential properties
     * @param displaced original piece IDs of the affected equipment slots
     * @param difference relative improvement or deterioration
     */
    public record Comparison(ItemPiece piece, EquipmentValuation.Effective effective, List<UUID> displaced,
                             int difference) { }

    /**
     * Complete staged workshop outcome.
     * @param possessions detached staged inventory
     * @param pieces stable resulting piece IDs
     * @param remaining tool durability to display
     */
    private record Plan(Possessions possessions, List<UUID> pieces, int remaining) { }
}
