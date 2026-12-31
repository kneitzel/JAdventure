package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.craft.CraftBook;
import de.jadventure.business.world.craft.CraftBook.Action;
import de.jadventure.business.world.craft.CraftBook.Receipt;
import de.jadventure.business.world.craft.CraftBook.Unit;
import de.jadventure.business.world.craft.CraftBook.Work;
import de.jadventure.business.world.craft.CraftRecipe;
import de.jadventure.business.world.craft.GatheringSite;
import de.jadventure.business.world.craft.GatheringStock;
import de.jadventure.business.world.craft.WorkDefinition;
import de.jadventure.business.world.item.EquipmentValuation;
import de.jadventure.business.world.item.EquipmentValue;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.player.Player;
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
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Confirm individual workshop or gathering work for a current character visit.
 *
 * <p>Check a recipe at its required station, then begin with a new order ID, the confirmed recipe and inventory
 * revisions, and the selected tool and any input piece. The resulting booking gives the server's ready and expiry
 * times. In a series, use that same identity and ordinal for finish or cancel.
 * Each new unit reserves and pays independently. {@link #receipt(Visit, UUID)}
 * recovers a confirmed result after a lost reply.</p>
 *
 * <p>Gathering checks the exact public-area contact and current shared stock
 * at preparation and again at payment. The visit's area lock and the versioned
 * atomic store prevent two visitors from spending the same final unit. The
 * shared stock, possession, wear, training and private receipt commit together.</p>
 */
@Singleton
public final class CraftService {
    /** One independently confirmable unit takes two seconds. */
    private static final Duration UNIT_TIME = Duration.ofSeconds(2);
    /** A reserved unit remains available for a bounded time. */
    private static final Duration HOLD_TIME = Duration.ofMinutes(2);
    /** A detached preview can authorize one timely reservation in the original visit. */
    private static final Duration PREVIEW_TIME = Duration.ofSeconds(30);
    /** Exact visit and movement authority. */
    private final PlayerVisits visits;
    /** Ordered combat and its station interaction boundary. */
    private final CombatService combat;
    /** Confirmed personal inventory and ownership base versions. */
    private final PossessionService possessions;
    /** Normal offline definitions and atomic saved state. */
    private final Persistence persistence;
    /** Most recent live upgrade terms per exact visitor. Entries expire before later planning. */
    private final Map<UUID, UpgradePreview> upgradePreviews = new ConcurrentHashMap<>();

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
     * @throws IllegalArgumentException with {@code WORK_UNAVAILABLE} if that order has no paid receipt for this character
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
            requireTraining(old, recipe);
            CraftBook next = old.learn(recipe.name());
            if (next != old) {
                persistence.commitCraftBook(next);
            }
            return recipe;
        });
    }

    /**
     * Show approved gathering terms and the available stock at a reachable contact.
     * @param visit current authorized character
     * @param key exact authored source key
     * @return checked definition and presently visible remainder
     * @throws IOException if a confirmed input cannot be restored
     */
    public Source source(Visit visit, String key) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            GatheringSite source = site(key);
            requireStation(visit, area, location.cell(), source);
            return new Source(source, stock(source).remaining());
        });
    }

    /**
     * Reserve one exact work unit only after validating its station and all inputs.
     * @param visit exact authorized crafter
     * @param intent original order and selected identities
     * @param now authoritative wall clock
     * @return previously confirmed result or the reserved work
     * @throws IllegalArgumentException if the contact, selected definition, training, original inputs or order is invalid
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
            WorkDefinition definition = definition(intent.action(), intent.recipe());
            requireStation(visit, area, location.cell(), definition);
            requireTraining(book, definition);
            if (definition.revision() != intent.recipeRevision()
                    || definition instanceof CraftRecipe && !book.known().contains(definition.name())) {
                throw new IllegalArgumentException("WORK_RECIPE_UNAVAILABLE");
            }
            Possessions owned = possessions.committedPlayer(player).ownership().possessions();
            if (owned.revision() != intent.inventoryRevision()) {
                throw new IllegalArgumentException("WORK_INVENTORY_CHANGED");
            }
            var work = prepare(visit, intent, definition, now);
            verifyUpgradePreview(visit, intent, work, owned, now);
            var stagedBook = book.begin(work);
            if (!player.acceptsCarriedSlots(owned, plan(visit, owned, work, definition, now).possessions())) {
                throw new IllegalArgumentException("WORK_CAPACITY");
            }
            persistence.commitCraftBook(stagedBook);
            upgradePreviews.remove(visit.token());
            return new Booking(work, Optional.empty());
        });
    }

    /**
     * Stage checked replacement terms with their exact incumbent before a reservation or payment.
     * @param visit current authorized character and workshop position
     * @param intent exact tool, material, and equipment selection
     * @param now authoritative wall clock
     * @return detached original and projected item with a short-lived confirmation identity
     * @throws IllegalArgumentException if terms, station, recipe, skill or selected contents are unavailable
     * @throws IOException if the current authorization or inventory cannot be read
     */
    public UpgradePreview previewUpgrade(Visit visit, Intent intent, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            if (intent.action() != Action.IMPROVE && intent.action() != Action.SOCKET || intent.preview().isPresent()) {
                throw new IllegalArgumentException("WORK_PREVIEW_UNAVAILABLE");
            }
            var book = book(visit);
            var definition = definition(intent.action(), intent.recipe());
            requireStation(visit, area, location.cell(), definition);
            requireTraining(book, definition);
            if (definition.revision() != intent.recipeRevision() || !book.known().contains(definition.name())) {
                throw new IllegalArgumentException("WORK_RECIPE_UNAVAILABLE");
            }
            var owned = possessions.committedPlayer(player).ownership().possessions();
            if (owned.revision() != intent.inventoryRevision()) {
                throw new IllegalArgumentException("WORK_INVENTORY_CHANGED");
            }
            var work = prepare(visit, intent, definition, now);
            var planned = plan(visit, owned, work, definition, now).possessions();
            if (!player.acceptsCarriedSlots(owned, planned)) {
                throw new IllegalArgumentException("WORK_CAPACITY");
            }
            var item = work.item().orElseThrow();
            var result = new UpgradePreview(UUID.randomUUID(), work, owned.carriedPiece(item), planned.carriedPiece(item),
                    now.plus(PREVIEW_TIME));
            upgradePreviews.values().removeIf(previous -> !now.isBefore(previous.expires()));
            upgradePreviews.put(visit.token(), result);
            return result;
        });
    }

    /**
     * Bind replacement consent to the same selection, location and revisions.
     * @param visit current authorizing character
     * @param intent requested reservation and optional original preview ID
     * @param work exact proposed reservation
     * @param owned original committed possessions
     * @param now authoritative time
     * @throws IllegalArgumentException with {@code WORK_PREVIEW_REQUIRED} when the preview is missing or stale
     */
    private void verifyUpgradePreview(Visit visit, Intent intent, Work work, Possessions owned, Instant now) {
        boolean replaces = work.item().isPresent() && (work.action() == Action.IMPROVE || work.action() == Action.SOCKET)
                && owned.findPiece(work.item().orElseThrow()).map(ItemPiece::value).map(rating -> work.action() == Action.IMPROVE
                ? rating.improvement().isPresent() : rating.stone().isPresent() || rating.socket().isPresent()).orElse(false);
        if (intent.preview().isEmpty() && !replaces && intent.stone().isEmpty()) {
            return;
        }
        var preview = upgradePreviews.get(visit.token());
        if (preview == null || !intent.preview().equals(Optional.of(preview.id())) || !now.isBefore(preview.expires())
                || preview.work().movement() != work.movement()) {
            throw new IllegalArgumentException("WORK_PREVIEW_REQUIRED");
        }
        try {
            requireSame(preview.work(), intent);
        } catch (IllegalArgumentException changed) {
            throw new IllegalArgumentException("WORK_PREVIEW_REQUIRED", changed);
        }
    }

    /**
     * Prepare the same exact selection for projection and reservation.
     * @param visit authorizing current visit
     * @param intent requested exact terms
     * @param definition active checked definition
     * @param now authoritative time
     * @return bounded work with no ownership changes
     */
    private static Work prepare(Visit visit, Intent intent, WorkDefinition definition, Instant now) {
        return new Work(intent.order(), visit.token(), intent.action(), definition.name(), definition.revision(),
                intent.inventoryRevision(), visit.movementVersion(), intent.tool(), intent.item(), now.plus(UNIT_TIME),
                now.plus(HOLD_TIME), intent.unit(), intent.stone());
    }

    /**
     * Commit one timely independent work order or return its original result.
     * @param visit exact current visitor
     * @param order original choice identity
     * @param now authoritative wall time
     * @return original outcome
     * @throws IOException if a confirmed input or durable booking cannot be read or written
     */
    public Receipt finish(Visit visit, UUID order, Instant now) throws IOException {
        return finish(visit, order, Optional.empty(), now);
    }

    /**
     * Commit one exact reserved unit and its original result, or replay its receipt.
     * @param visit exact current visitor
     * @param order original choice identity
     * @param unit exact serial identity when the reservation belongs to a series
     * @param now authoritative wall time
     * @return original outcome without executing any confirmed work twice
     * @throws IllegalArgumentException if the exact reservation or serial binding differs, work is early, or its basis changed
     * @throws IOException if a confirmed input or durable booking cannot be read or written
     */
    public Receipt finish(Visit visit, UUID order, Optional<Unit> unit, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            CraftBook book = book(visit);
            var prior = book.receipt(order);
            if (prior.isPresent()) {
                Receipt result = prior.orElseThrow();
                requireUnit(result.work(), unit);
                player.publishOwnership(possessions.committedPlayer(player).ownership());
                return result;
            }
            Work work = ownedWork(visit, order, unit, book);
            if (now.isBefore(work.ready())) {
                throw new IllegalArgumentException("WORK_TOO_EARLY");
            }
            Player saved = possessions.committedPlayer(player);
            var ownership = saved.ownership();
            WorkDefinition definition;
            try {
                definition = definition(work.action(), work.recipe());
            } catch (NoSuchFileException removed) {
                persistence.commitCraftBook(book.cancel());
                throw new IllegalArgumentException("WORK_BASIS_CHANGED", removed);
            }
            if (!now.isBefore(work.expires()) || work.movement() != visit.movementVersion()
                    || work.stockVersion() != ownership.possessions().revision() || work.recipeRevision() != definition.revision()) {
                persistence.commitCraftBook(book.cancel());
                throw new IllegalArgumentException("WORK_BASIS_CHANGED");
            }
            requireStation(visit, area, location.cell(), definition);
            requireTraining(book, definition);
            Plan plan = plan(visit, ownership.possessions(), work, definition, now);
            if (!player.acceptsCarriedSlots(ownership.possessions(), plan.possessions())) {
                throw new IllegalArgumentException("WORK_CAPACITY");
            }
            var staged = new Player.Ownership(Math.incrementExact(ownership.snapshotVersion()), plan.possessions());
            OptionalInt remaining = plan.stock().isPresent() ? OptionalInt.of(plan.stock().orElseThrow().remaining()) : OptionalInt.empty();
            var receipt = new Receipt(work, plan.pieces(), now, plan.remaining(), remaining);
            persistence.commitCraft(player, saved.name(), staged, book.confirm(receipt, definition.craft(), definition.trainingLimit()),
                    plan.stock());
            player.publishOwnership(staged);
            return receipt;
        });
    }

    /**
     * Cancel an exact independent order in this current visit.
     * @param visit current authorized crafter
     * @param order exact original work identity
     * @throws IOException if the book cannot be restored or committed
     */
    public void cancel(Visit visit, UUID order) throws IOException {
        cancel(visit, order, Optional.empty());
    }

    /**
     * Cancel exactly the requested pending work, retaining the already paid series progress.
     * @param visit current authorized crafter
     * @param order exact original work identity
     * @param unit exact serial identity when the reservation belongs to a series
     * @throws IllegalArgumentException if the order or serial binding does not match the unpaid reservation
     * @throws IOException if the book cannot be restored or committed
     */
    public void cancel(Visit visit, UUID order, Optional<Unit> unit) throws IOException {
        visits.duringVisit(visit, (player, area, location) -> {
            CraftBook book = book(visit);
            ownedWork(visit, order, unit, book);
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
            return compare(player, owned, owned.findPiece(piece)
                    .orElseThrow(() -> new IllegalArgumentException("WORK_ITEM_UNAVAILABLE")), visits.tradeHold(visit, Instant.now()));
        });
    }

    /**
     * Evaluate the exact piece already authorized by the source holding its identity.
     * @param visit exact current character for the equipment context
     * @param source exact piece read from its source's ordinary private authorization
     * @param now authoritative time when checking current trade reservations
     * @return private slot and property estimates without transferring ownership
     * @throws IOException if the current equipment cannot be restored
     * @throws IllegalArgumentException if the source is unrated or the visit has ended
     */
    public Comparison compare(Visit visit, ItemPiece source, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> compare(player,
                possessions.committedPlayer(player).ownership().possessions(), source, visits.tradeHold(visit, now)));
    }

    /**
     * Reuse the exact eligible equipment slots and wearer checks from normal equipment booking.
     * @param player admitted wearer
     * @param owned current authorized private inventory
     * @param original exact authorized comparison target
     * @param hold current trade reservation if present
     * @return candidate rating, reasons and independent actual replacement alternatives
     * @throws IllegalArgumentException with {@code WORK_ITEM_UNRATED} for a candidate without a captured rating
     */
    private Comparison compare(Player player, Possessions owned, ItemPiece original, PlayerVisits.TradeHold hold) {
        if (original.value() == null) {
            throw new IllegalArgumentException("WORK_ITEM_UNRATED");
        }
        var evaluated = EquipmentValuation.effective(original.value(), player.career(), persistence.equipmentProfile());
        var failure = possessions.equipmentFailure(player, original);
        if (hold != null && hold.items().contains(original.pieceId())) {
            failure = Optional.of("Reserved in trade");
        }
        var reason = failure;
        if (owned.equipped().stream().anyMatch(item -> item.pieceId().equals(original.pieceId()))) {
            return new Comparison(original, evaluated, List.of(), 0, List.of(), reason);
        }
        var preferred = owned.equipmentChoice(original, item -> possessions.equipmentLevel(player, item));
        var choices = owned.equipmentChoices(original).stream().map(choice -> comparisonChoice(player, owned, original,
                evaluated, choice, reason)).toList();
        var selected = preferred.flatMap(choice -> choices.stream().filter(result -> result.slots().equals(choice.slots())).findFirst());
        return new Comparison(original, evaluated, selected.map(SlotComparison::displaced).orElse(List.of()),
                selected.map(SlotComparison::difference).orElse(0), choices,
                choices.isEmpty() ? reason.or(() -> Optional.of("No wearable slot")) : reason);
    }

    /**
     * Project one exact hand, clothing or ring placement and its independently usable outcome.
     * @param player admitted wearer
     * @param owned current confirmed equipment and carried holdings
     * @param original exact authorized source piece
     * @param evaluated current and potential projection
     * @param choice actual mutually compatible slot placement
     * @param reason base or reservation failure if already known
     * @return replacement identities, usable rating and space or wearer restrictions
     */
    private SlotComparison comparisonChoice(Player player, Possessions owned, ItemPiece original,
                                            EquipmentValuation.Effective evaluated, Possessions.EquipmentChoice choice,
                                            Optional<String> reason) {
        var lost = new java.util.LinkedHashMap<String, BigDecimal>();
        for (var displaced : choice.displaced()) {
            if (possessions.equipmentLevel(player, displaced) > 0) {
                EquipmentValuation.effective(displaced.value(), player.career(), persistence.equipmentProfile()).points()
                        .forEach((stat, points) -> lost.merge(stat, points, BigDecimal::add));
            }
        }
        double previousLevel = choice.displaced().stream().mapToInt(piece -> possessions.equipmentLevel(player, piece)).average().orElse(0);
        var blocked = reason;
        if (blocked.isEmpty()) {
            try {
                if (!player.acceptsCarriedSlots(owned, owned.equip(original, choice))) {
                    blocked = Optional.of("Carrying capacity exceeded");
                }
            } catch (IllegalArgumentException unavailable) {
                blocked = Optional.of("Equipment or carried slots unavailable");
            }
        }
        var changes = new java.util.LinkedHashMap<>(evaluated.points());
        lost.forEach((stat, points) -> changes.merge(stat, points.negate(), BigDecimal::add));
        return new SlotComparison(choice.slots(), choice.displaced().stream().map(ItemPiece::pieceId).toList(),
                Double.compare(evaluated.usableLevel(), previousLevel), Map.copyOf(changes), blocked);
    }

    /**
     * Stage full work and wear under the current inventory version.
     * @param visit current exact character
     * @param owned original confirmed inventory
     * @param work exact reservation
     * @param definition matching authored recipe or source revision
     * @param now authoritative time for current trade reservations
     * @return detached inventory and result metadata
     * @throws IOException if an output or material template cannot be read
     */
    private Plan plan(Visit visit, Possessions owned, Work work, WorkDefinition definition, Instant now) throws IOException {
        var hold = visits.tradeHold(visit, now);
        Set<UUID> reserved = new java.util.HashSet<>(QuestCustody.protectedPieces(persistence, visit.playerId(), now));
        if (hold != null) {
            reserved.addAll(hold.items());
        }
        ItemPiece tool = owned.carried().stream().filter(piece -> piece.pieceId().equals(work.tool())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("WORK_TOOL_UNAVAILABLE"));
        if (!tool.templateId().equals(definition.tool()) || reserved.contains(tool.pieceId())
                || tool.wear() == null || tool.wear().remaining() == 0) {
            throw new IllegalArgumentException("WORK_TOOL_UNAVAILABLE");
        }
        ItemPiece worn = tool.wearOne();
        var carry = new ArrayList<>(owned.carried());
        carry.set(carry.indexOf(tool), worn);
        if (definition instanceof GatheringSite site) {
            return gather(owned, carry, worn, site);
        }
        var recipe = (CraftRecipe) definition;
        var awarded = new ArrayList<UUID>();
        if (work.action() == Action.FORGE) {
            consume(carry, recipe.materials(), reserved);
            ItemTemplate template = template(recipe.output());
            var rating = EquipmentValuation.rate(template, recipe.revision(), recipe.slot(), recipe.quality(), recipe.level(),
                    recipe.weights(), persistence.equipmentProfile()).produced(recipe.nativeBonuses(), recipe.wearer());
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
                var rating = original.value();
                if (work.action() == Action.SOCKET) {
                    var selected = work.stone().map(owned::carriedPiece);
                    if (selected.filter(piece -> reserved.contains(piece.pieceId())).isPresent()) {
                        throw new IllegalArgumentException("WORK_ITEM_UNAVAILABLE");
                    }
                    selected.ifPresent(carry::remove);
                    rating = rating.socket(selected);
                } else {
                    var originalRating = rating;
                    var addition = recipe.upgrade().orElseGet(() -> new EquipmentValue.Bonus("PRIMARY",
                            originalRating.budget().divide(BigDecimal.valueOf(10)), Math.max(1, originalRating.level() / 2), 8));
                    rating = rating.improve(addition);
                }
                consume(carry, recipe.materials(), reserved);
                if (work.action() == Action.SOCKET) {
                    original.value().stone().ifPresent(carry::add);
                }
                carry.set(carry.indexOf(original), original.withValue(rating));
                awarded.add(original.pieceId());
            }
        }
        return new Plan(owned.transferred(carry), List.copyOf(awarded), worn.wear().remaining(), Optional.empty());
    }

    /**
     * Stage one normal material intake and the matching reduced shared stock.
     * @param owned original confirmed inventory
     * @param carry staged carried holdings with the exact tool worn once
     * @param worn original tool's new image
     * @param site current authored source
     * @return complete checked result for the atomic booking
     * @throws IOException if stock or output cannot be loaded
     */
    private Plan gather(Possessions owned, List<ItemPiece> carry, ItemPiece worn, GatheringSite site) throws IOException {
        var next = stock(site).take();
        var template = template(site.material());
        if (template.kind() != ItemTemplate.Kind.MATERIAL) {
            throw new IllegalArgumentException("WORK_SOURCE_UNAVAILABLE");
        }
        var original = new ItemPiece(template);
        var material = original.quantity().equals(BigInteger.ONE) ? original
                : original.withQuantity(original.pieceId(), BigInteger.ONE);
        try {
            var intake = owned.transferred(carry).receivePickup(material);
            return new Plan(intake.possessions(), List.of(intake.affected()), worn.wear().remaining(), Optional.of(next));
        } catch (IllegalArgumentException full) {
            throw new IllegalArgumentException("WORK_CAPACITY", full);
        }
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
     * @param definition authored contact authority
     * @throws IllegalArgumentException if the station is unavailable to the current character
     */
    private void requireStation(Visit visit, Area area, Cell position, WorkDefinition definition) {
        Cell station = area.map().entry(definition.entry()).orElse(null);
        if (!visit.location().areaId().equals(definition.area()) || !combat.trainingAvailable(visit) || station == null
                || !area.isCellOpen(station) || Math.abs((long) station.x() - position.x()) + Math.abs((long) station.y() - position.y()) > 1) {
            throw new IllegalArgumentException("WORK_STATION_UNAVAILABLE");
        }
    }

    /**
     * Resolve an order only on its original visit and stable order key.
     * @param visit current authorized visitor
     * @param order original chosen command ID
     * @param unit optional exact serial binding of that command
     * @param book current private workshop state
     * @return valid reservation for this exact visit
     * @throws IllegalArgumentException with {@code WORK_UNAVAILABLE} if the visit or order is absent from the pending work,
     *         or {@code WORK_SERIES_CHANGED} if its serial binding differs
     */
    private static Work ownedWork(Visit visit, UUID order, Optional<Unit> unit, CraftBook book) {
        var work = book.pending().filter(pending -> pending.visit().equals(visit.token()) && pending.order().equals(order))
                .orElseThrow(() -> new IllegalArgumentException("WORK_UNAVAILABLE"));
        requireUnit(work, unit);
        return work;
    }

    /**
     * Reject stale ordinals before changing any workshop state.
     * @param work exact found reservation or receipt
     * @param unit request's serial identity and confirmed ordinal
     * @throws IllegalArgumentException with {@code WORK_SERIES_CHANGED} if the serial fields differ
     */
    private static void requireUnit(Work work, Optional<Unit> unit) {
        if (!work.unit().equals(unit)) {
            throw new IllegalArgumentException("WORK_SERIES_CHANGED");
        }
    }

    /**
     * Verify the saved training requirement before accepting or paying for work.
     * @param book privately confirmed craft experience
     * @param definition active offline training terms
     * @throws IllegalArgumentException with {@code WORK_TRAINING_REQUIRED} if the character has too few confirmed tenths
     */
    private static void requireTraining(CraftBook book, WorkDefinition definition) {
        if (book.experience().getOrDefault(definition.craft(), 0) < definition.minimumExperience()) {
            throw new IllegalArgumentException("WORK_TRAINING_REQUIRED");
        }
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
                || !work.tool().equals(intent.tool()) || !work.item().equals(intent.item()) || !work.unit().equals(intent.unit())
                || !work.stone().equals(intent.stone())) {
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
     * Restore the correct offline definition for the requested work.
     * @param action checked kind of work
     * @param key exact authored key
     * @return current released recipe or source definition
     * @throws IOException if the definition cannot be read
     */
    private WorkDefinition definition(Action action, String key) throws IOException {
        return action == Action.GATHER ? site(key) : recipe(key);
    }

    /**
     * Load an exact authored gathering contact.
     * @param key canonical authoring key
     * @return current immutable source definition
     * @throws IOException if the definition cannot be restored
     */
    private GatheringSite site(String key) throws IOException {
        if (!key.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
            throw new IllegalArgumentException("WORK_SOURCE_UNAVAILABLE");
        }
        return persistence.load("gathering-site/" + key);
    }

    /**
     * Read the durable remainder or the initial source stock before its first payment.
     * @param site active source definition with the same stable key
     * @return confirmed shared stock
     * @throws IOException if existing stock cannot be read
     */
    private GatheringStock stock(GatheringSite site) throws IOException {
        try {
            return persistence.load(GatheringStock.address(site.name()));
        } catch (NoSuchFileException absent) {
            return new GatheringStock(site);
        }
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
     * @param recipe recipe or gathering site key
     * @param recipeRevision exact shown definition version
     * @param inventoryRevision exact shown ownership revision
     * @param tool exact available tool identity
     * @param item exact selected equipment when required
     * @param unit optional forge series and exact ordinal
     * @param preview optional exact detached upgrade confirmation identity
     * @param stone optional exact carried gemstone
     */
    public record Intent(UUID order, Action action, String recipe, long recipeRevision, long inventoryRevision, UUID tool,
                         Optional<UUID> item, Optional<Unit> unit, Optional<UUID> preview, Optional<UUID> stone) {
        /**
         * Prepare original work terms with an optional series and no selected gemstone.
         * @param order original command ID
         * @param action checked workshop operation
         * @param recipe recipe or gathering site key
         * @param recipeRevision exact shown definition version
         * @param inventoryRevision exact shown ownership revision
         * @param tool exact available tool identity
         * @param item exact selected equipment when required
         * @param unit optional original series and ordinal
         */
        public Intent(UUID order, Action action, String recipe, long recipeRevision, long inventoryRevision, UUID tool,
                      Optional<UUID> item, Optional<Unit> unit) {
            this(order, action, recipe, recipeRevision, inventoryRevision, tool, item, unit, Optional.empty(), Optional.empty());
        }

        /**
         * Prepare an independent order with no series binding.
         * @param order original command ID
         * @param action checked workshop operation
         * @param recipe recipe or gathering site key
         * @param recipeRevision exact shown definition version
         * @param inventoryRevision exact shown ownership revision
         * @param tool exact available tool identity
         * @param item exact selected equipment when required
         */
        public Intent(UUID order, Action action, String recipe, long recipeRevision, long inventoryRevision, UUID tool,
                      Optional<UUID> item) {
            this(order, action, recipe, recipeRevision, inventoryRevision, tool, item, Optional.empty());
        }
    }

    /**
     * Original and detached potential outcome for one short-lived upgrade confirmation.
     * @param id opaque confirmation bound to the exact visit and original selection
     * @param work checked reservation terms
     * @param before exact current original piece
     * @param after same piece after proposed changes
     * @param expires exclusive authoritative confirmation time
     */
    public record UpgradePreview(UUID id, Work work, ItemPiece before, ItemPiece after, Instant expires) { }

    /**
     * Reachable source and its confirmed availability at inspection time.
     * @param definition approved source terms
     * @param remaining current shared units
     */
    public record Source(GatheringSite definition, int remaining) { }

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
     * @param alternatives independent real placement alternatives, including each ring
     * @param unavailable base, reservation, or wearable-slot rejection reason
     */
    public record Comparison(ItemPiece piece, EquipmentValuation.Effective effective, List<UUID> displaced,
                             int difference, List<SlotComparison> alternatives, Optional<String> unavailable) { }

    /**
     * Expected change for one exact slot arrangement including private replacement identities.
     * @param slots mutually occupied named equipment slots
     * @param displaced exact currently equipped pieces that would return to inventory
     * @param difference relative usable level versus the displaced pieces
     * @param changes converted effective property deltas by statistic
     * @param unavailable eligibility or carried-space restriction
     */
    public record SlotComparison(List<String> slots, List<UUID> displaced, int difference,
                                 Map<String, BigDecimal> changes, Optional<String> unavailable) { }

    /**
     * Complete staged workshop outcome.
     * @param possessions detached staged inventory
     * @param pieces stable resulting piece IDs
     * @param remaining tool durability to display
     * @param stock checked shared result for gathering
     */
    private record Plan(Possessions possessions, List<UUID> pieces, int remaining, Optional<GatheringStock> stock) { }
}
