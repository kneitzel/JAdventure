package de.jadventure.business.world.craft;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Persistent personal recipe knowledge, reserved work and original workshop decisions.
 *
 * <p>Use {@link #address(String)} to locate a character's own workshop record. The book tracks known
 * recipes, training, one reserved order and the latest serial forge plan.
 * {@link #begin(Work)} binds a confirmed sequence to its exact recipe and
 * tool. Canceling a reservation preserves completed units and the next
 * ordinal. Its order ID stays closed to later preparations. {@link #confirm(Receipt, String, int)} advances the series
 * only when that exact unit has been paid. {@link #receipt(UUID)} recovers
 * the original outcome without executing work again.</p>
 */
@Getter
@Accessors(fluent = true)
public final class CraftBook extends GameObject {
    /** Learned authoring keys remembered across restarts. */
    @ManualAttributes("known")
    private final Set<String> known;
    /** Confirmed training in tenths by craft. */
    @ManualAttributes("experience")
    private final Map<String, Integer> experience;
    /** Original reservation belonging to one exact active visit. */
    @ManualAttributes("pending")
    private final Optional<Work> pending;
    /** Current confirmed forge series, including how many units have been paid. */
    @ManualAttributes("series")
    private final Optional<Series> series;
    /** Canceled and superseded attempts that a stale command cannot reopen. */
    @ManualAttributes("closedOrders")
    private final Set<UUID> closedOrders;
    /** Completed commands in booking order. */
    @ManualAttributes("receipts")
    private final List<Receipt> receipts;
    /** Compare-and-set revision of this snapshot. */
    @ManualAttributes("snapshotVersion")
    private final long version;

    /**
     * Create an empty workshop journal for an authenticated player.
     * @param character canonical player address
     */
    public CraftBook(String character) {
        this(ownerKey(character), Set.of(), Map.of(), Optional.empty(), Optional.empty(), Set.of(), List.of(), 0);
    }

    /**
     * Restore the private snapshot without contacting the player's world location.
     * @param attributes saved credits, work and confirmed decisions
     */
    @RestoreConstructor
    CraftBook(Attributes attributes) {
        this(attributes.require("name", String.class), Set.copyOf(attributes.map().requireList("known", String.class)),
                readExperience(attributes.require("experience", AttributeMap.class)),
                attributes.map().values().containsKey("pending")
                        ? Optional.of(Work.read(attributes.require("pending", AttributeMap.class))) : Optional.empty(),
                attributes.map().values().containsKey("series")
                        ? Optional.of(Series.read(attributes.require("series", AttributeMap.class))) : Optional.empty(),
                attributes.map().values().containsKey("closedOrders")
                        ? Set.copyOf(attributes.map().requireList("closedOrders", String.class).stream().map(UUID::fromString).toList())
                        : Set.of(),
                attributes.map().requireList("receipts", AttributeMap.class).stream().map(Receipt::read).toList(),
                attributes.map().snapshotVersion());
    }

    /**
     * Stage a new version while retaining unique original order IDs.
     * @param owner bare canonical player key
     * @param known learned recipe keys
     * @param experience craft training in tenths
     * @param pending current exact reservation
     * @param series current confirmed forge plan and its paid progress
     * @param closedOrders already canceled or superseded attempts
     * @param receipts ordered completed commands
     * @param version current persistence revision
     * @throws IllegalArgumentException if the saved owner, quantities or IDs are inconsistent
     */
    private CraftBook(String owner, Set<String> known, Map<String, Integer> experience, Optional<Work> pending,
                      Optional<Series> series, Set<UUID> closedOrders, List<Receipt> receipts, long version) {
        super(ownerKey("player:" + owner));
        this.known = Set.copyOf(known);
        this.experience = Map.copyOf(experience);
        this.pending = pending;
        this.series = series;
        this.closedOrders = Set.copyOf(closedOrders);
        this.receipts = List.copyOf(receipts);
        this.version = version;
        var orders = new HashSet<>(this.closedOrders);
        if (version < 0 || this.experience.values().stream().anyMatch(value -> value < 0)
                || this.receipts.stream().anyMatch(receipt -> !orders.add(receipt.order()))
                || pending.filter(work -> orders.contains(work.order()) || work.unit().isPresent()
                        && series.filter(plan -> plan.isNext(work)).isEmpty()).isPresent()) {
            throw new IllegalArgumentException("Invalid private crafting journal");
        }
    }

    /**
     * Resolve the normal owner key without using a displayed name.
     * @param character canonical character ID
     * @return bare snapshot key
     * @throws IllegalArgumentException if the character ID is malformed
     */
    private static String ownerKey(String character) {
        if (!character.matches("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?")) {
            throw new IllegalArgumentException("Invalid crafting owner");
        }
        return character.substring("player:".length());
    }

    /**
     * Resolve the private address directly from an authenticated character.
     * @param character canonical character ID
     * @return normal workshop snapshot address
     */
    public static String address(String character) {
        return "craft/" + ownerKey(character);
    }

    /** @return original owner snapshot address */
    public String address() {
        return "craft/" + name();
    }

    /**
     * Teach one already validated recipe, preserving the original state on replay.
     * @param recipe known authored recipe
     * @return staged new knowledge, or this book on an exact repeat
     */
    public CraftBook learn(String recipe) {
        var next = new java.util.LinkedHashSet<>(known);
        return next.add(recipe) ? new CraftBook(name(), next, experience, pending, series, closedOrders, receipts, nextVersion()) : this;
    }

    /**
     * Stage one exact reservation and bind it to a valid series when applicable.
     * @param work new proposal bound to an exact visit and inventory revision
     * @return next complete workshop state
     * @throws IllegalArgumentException with {@code WORK_ORDER_CONFLICT} if the original order is closed, or
     *         {@code WORK_SERIES_CHANGED} if the series basis or next ordinal does not agree
     */
    public CraftBook begin(Work work) {
        Set<UUID> closed = closePendingOrder();
        if (closed.contains(work.order())) {
            throw new IllegalArgumentException("WORK_ORDER_CONFLICT");
        }
        Optional<Series> next = work.unit().map(unit -> seriesFor(work, unit)).or(() -> series);
        return new CraftBook(name(), known, experience, Optional.of(work), next, closed, receipts, nextVersion());
    }

    /**
     * Resolve the next unit of the existing series or start an unused series at unit one.
     * @param work reserved forge and its exact original inputs
     * @param unit requested series and ordinal
     * @return accepted series basis
     */
    private Series seriesFor(Work work, Unit unit) {
        if (series.filter(current -> current.id().equals(unit.series())).isPresent()) {
            var current = series.orElseThrow();
            if (!current.isNext(work)) {
                throw new IllegalArgumentException("WORK_SERIES_CHANGED");
            }
            return current;
        }
        if (unit.number() != 1 || receipts.stream().anyMatch(result -> result.work().unit()
                .filter(paid -> paid.series().equals(unit.series())).isPresent())) {
            throw new IllegalArgumentException("WORK_SERIES_CHANGED");
        }
        return new Series(unit.series(), work.recipe(), work.recipeRevision(), work.tool(), unit.count(), 0);
    }

    /**
     * Stop only the pending work already checked by the workshop.
     * @return new version with the pending work removed
     */
    public CraftBook cancel() {
        return new CraftBook(name(), known, experience, Optional.empty(), series, closePendingOrder(), receipts, nextVersion());
    }

    /**
     * Fence the current pending command so retries cannot reserve it with a new lifetime.
     * @return detached closed-order identities
     */
    private Set<UUID> closePendingOrder() {
        if (pending.isEmpty()) {
            return closedOrders;
        }
        var closed = new HashSet<>(closedOrders);
        closed.add(pending.orElseThrow().order());
        return closed;
    }

    /**
     * Confirm one paid result and its exact training increment.
     * @param receipt original output and work identity
     * @param craft confirmed training track
     * @param limit greatest amount of training this definition can confer in tenths
     * @return staged atomic outcome and next private book
     * @throws IllegalArgumentException if the receipt does not match the reservation
     */
    public CraftBook confirm(Receipt receipt, String craft, int limit) {
        if (pending.filter(receipt.work()::equals).isEmpty()) {
            throw new IllegalArgumentException("WORK_UNAVAILABLE");
        }
        var results = new ArrayList<>(receipts);
        results.add(receipt);
        var points = new LinkedHashMap<>(experience);
        int prior = points.getOrDefault(craft, 0);
        if (prior < limit) {
            points.put(craft, prior + 1);
        }
        var next = receipt.work().unit().isPresent() ? series.map(Series::paid) : series;
        return new CraftBook(name(), known, points, Optional.empty(), next, closedOrders, results, nextVersion());
    }

    /**
     * Find the original answer after lost transport or restart.
     * @param order stable original request ID
     * @return private confirmed outcome
     */
    public Optional<Receipt> receipt(UUID order) {
        return receipts.stream().filter(receipt -> receipt.order().equals(order)).findFirst();
    }

    /** @return next atomic snapshot version */
    private long nextVersion() {
        return Math.incrementExact(version);
    }

    /**
     * Read persisted skill tenths.
     * @param attributes one saved value per learned craft
     * @return exact detached confirmed skills
     */
    private static Map<String, Integer> readExperience(AttributeMap attributes) {
        var result = new LinkedHashMap<String, Integer>();
        attributes.values().keySet().forEach(key ->
                result.put(key, attributes.require(key, BigInteger.class).intValueExact()));
        return result;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put(AttributeMap.SNAPSHOT_VERSION, version);
        attributes.put("known", known.stream().sorted().toList());
        attributes.put("experience", new AttributeMap(new LinkedHashMap<>(experience)));
        pending.ifPresent(work -> attributes.put("pending", work.attributes()));
        series.ifPresent(plan -> attributes.put("series", plan.attributes()));
        if (!closedOrders.isEmpty()) {
            attributes.put("closedOrders", closedOrders.stream().map(UUID::toString).sorted().toList());
        }
        attributes.put("receipts", receipts.stream().map(Receipt::attributes).toList());
    }

    /** Approved workshop operation. */
    public enum Action {
        /** Consume material units to create an individual piece. */
        FORGE,
        /** Add a workshop enhancement to an existing piece. */
        IMPROVE,
        /** Fit a separate socket addition to an existing piece. */
        SOCKET,
        /** Consume one rated piece and recover limited material units. */
        SALVAGE,
        /** Wear the exact tool and take one material from a finite shared source. */
        GATHER
    }

    /**
     * Reservation of one timed unit with the original recipe revision and ownership.
     * @param order client-selected idempotency key
     * @param visit exact authorized visit token
     * @param action class of workshop work
     * @param recipe exact authored recipe or gathering site key
     * @param recipeRevision definition version displayed to the owner
     * @param stockVersion ownership snapshot version at preview
     * @param movement version of the confirmed visit location
     * @param tool exact confirmed usable tool
     * @param item selected carried original piece when required
     * @param ready earliest authorized completion time
     * @param expires exclusive time at which the reservation expires
     * @param unit optional confirmed forge series and exact ordinal
     * @param stone exact selected carried gemstone for socket fitting
     */
    public record Work(UUID order, UUID visit, Action action, String recipe, long recipeRevision, long stockVersion, long movement,
                       UUID tool, Optional<UUID> item, Instant ready, Instant expires, Optional<Unit> unit, Optional<UUID> stone) {
        /**
         * Check exact versions and required input shape for all operations.
         * @throws IllegalArgumentException if operation, time, version or input does not match
         */
        public Work {
            boolean needsItem = action != Action.FORGE && action != Action.GATHER;
            if (recipeRevision < 1 || stockVersion < 0 || movement < 0 || needsItem != item.isPresent()
                    || !ready.isBefore(expires) || item.filter(tool::equals).isPresent()
                    || unit.isPresent() && action != Action.FORGE
                    || stone.isPresent() && (action != Action.SOCKET || stone.equals(item) || stone.filter(tool::equals).isPresent())) {
                throw new IllegalArgumentException("Invalid reserved workshop work");
            }
        }

        /** @return complete durable reservation */
        private AttributeMap attributes() {
            var data = new LinkedHashMap<String, Object>(Map.of("order", order.toString(), "visit", visit.toString(), "action", action.name(),
                    "recipe", recipe, "recipeRevision", recipeRevision, "stockVersion", stockVersion, "tool", tool.toString(),
                    "item", item.map(UUID::toString).orElse(""), "ready", ready.toString(), "expires", expires.toString()));
            data.put("movement", movement);
            unit.ifPresent(serial -> data.put("unit", serial.attributes()));
            stone.ifPresent(selected -> data.put("stone", selected.toString()));
            return new AttributeMap(data);
        }

        /**
         * Restore an original reservation.
         * @param map saved reservation
         * @return exact timed work
         */
        private static Work read(AttributeMap map) {
            String item = map.require("item", String.class);
            return new Work(UUID.fromString(map.require("order", String.class)), UUID.fromString(map.require("visit", String.class)),
                    Action.valueOf(map.require("action", String.class)), map.require("recipe", String.class),
                    map.require("recipeRevision", BigInteger.class).longValueExact(),
                    map.require("stockVersion", BigInteger.class).longValueExact(), map.require("movement", BigInteger.class).longValueExact(),
                    UUID.fromString(map.require("tool", String.class)),
                    item.isEmpty() ? Optional.empty() : Optional.of(UUID.fromString(item)), Instant.parse(map.require("ready", String.class)),
                    Instant.parse(map.require("expires", String.class)), map.values().containsKey("unit")
                            ? Optional.of(Unit.read(map.require("unit", AttributeMap.class))) : Optional.empty(),
                    map.values().containsKey("stone") ? Optional.of(UUID.fromString(map.require("stone", String.class))) : Optional.empty());
        }
    }

    /**
     * One exact unit of a bounded confirmed forge series.
     * @param series client-selected identity bound with the first checked preparation
     * @param number one-based ordinal of the exact attempted unit
     * @param count fixed total number of planned units
     */
    public record Unit(UUID series, int number, int count) {
        /** Most units an author can include in one confirmed series. */
        private static final int LIMIT = 100;

        /**
         * Validate the unit against the fixed inclusive series bounds.
         * @throws IllegalArgumentException if the ordinal or series length is invalid
         */
        public Unit {
            Objects.requireNonNull(series, "Forge series ID");
            if (count < 1 || count > LIMIT || number < 1 || number > count) {
                throw new IllegalArgumentException("WORK_SERIES_CHANGED");
            }
        }

        /** @return original exact serial unit attributes */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("series", series.toString(), "number", number, "count", count));
        }

        /**
         * Read a previously checked serial unit from a reservation or receipt.
         * @param stored atomic work's saved series fields
         * @return restored original unit
         */
        private static Unit read(AttributeMap stored) {
            return new Unit(UUID.fromString(stored.require("series", String.class)),
                    stored.require("number", BigInteger.class).intValueExact(), stored.require("count", BigInteger.class).intValueExact());
        }
    }

    /**
     * Exact confirmed forge plan and the number of its paid units.
     * @param id stable series identity
     * @param recipe bound authored recipe
     * @param revision bound recipe version
     * @param tool selected exact durable tool
     * @param count fixed planned units
     * @param completed already paid units, from zero through count
     */
    public record Series(UUID id, String recipe, long revision, UUID tool, int count, int completed) {
        /**
         * Check persisted progress and the original bounded terms.
         * @throws IllegalArgumentException if the completed count or plan is invalid
         */
        public Series {
            new Unit(id, 1, count);
            if (revision < 1 || completed < 0 || completed > count) {
                throw new IllegalArgumentException("Invalid forge series");
            }
        }

        /**
         * Compare the exact proposed work with this plan's next unpaid unit.
         * @param work checked preparation
         * @return whether the serial binding and all terms match
         */
        private boolean isNext(Work work) {
            return work.unit().filter(unit -> unit.series().equals(id) && unit.number() == completed + 1 && unit.count() == count)
                    .isPresent() && work.recipe().equals(recipe) && work.recipeRevision() == revision && work.tool().equals(tool);
        }

        /** @return the same plan with one more paid unit */
        private Series paid() {
            return new Series(id, recipe, revision, tool, count, completed + 1);
        }

        /** @return complete snapshot fields of the plan and paid progress */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("id", id.toString(), "recipe", recipe, "revision", revision, "tool", tool.toString(),
                    "count", count, "completed", completed));
        }

        /**
         * Restore confirmed series terms independently of the current visit.
         * @param stored complete saved forge plan
         * @return exact restored series
         */
        private static Series read(AttributeMap stored) {
            return new Series(UUID.fromString(stored.require("id", String.class)), stored.require("recipe", String.class),
                    stored.require("revision", BigInteger.class).longValueExact(), UUID.fromString(stored.require("tool", String.class)),
                    stored.require("count", BigInteger.class).intValueExact(), stored.require("completed", BigInteger.class).intValueExact());
        }
    }

    /**
     * Original confirmed output for one workshop command.
     * @param work exact original reservation
     * @param pieces exact resulting confirmed piece IDs
     * @param at decision time
     * @param remaining original tool's remaining uses after booking
     * @param sourceRemaining shared remainder immediately after a paid gathering
     */
    public record Receipt(Work work, List<UUID> pieces, Instant at, int remaining, OptionalInt sourceRemaining) {
        /** Copy the result so later possession changes cannot alter the confirmed answer. */
        public Receipt {
            pieces = List.copyOf(pieces);
            if ((work.action() == Action.GATHER) != sourceRemaining.isPresent()
                    || sourceRemaining.isPresent() && sourceRemaining.orElseThrow() < 0) {
                throw new IllegalArgumentException("Invalid gathering receipt");
            }
        }

        /** @return original idempotency key */
        public UUID order() {
            return work.order();
        }

        /** @return complete original result */
        private AttributeMap attributes() {
            var fields = new LinkedHashMap<String, Object>(Map.of("work", work.attributes(),
                    "pieces", pieces.stream().map(UUID::toString).toList(), "at", at.toString(), "remaining", remaining));
            sourceRemaining.ifPresent(value -> fields.put("sourceRemaining", value));
            return new AttributeMap(fields);
        }

        /**
         * Restore one original confirmed result.
         * @param map saved decision
         * @return exact original workshop outcome
         */
        private static Receipt read(AttributeMap map) {
            return new Receipt(Work.read(map.require("work", AttributeMap.class)),
                    map.requireList("pieces", String.class).stream().map(UUID::fromString).toList(),
                    Instant.parse(map.require("at", String.class)), map.require("remaining", BigInteger.class).intValueExact(),
                    map.values().containsKey("sourceRemaining")
                            ? OptionalInt.of(map.require("sourceRemaining", BigInteger.class).intValueExact()) : OptionalInt.empty());
        }
    }
}
