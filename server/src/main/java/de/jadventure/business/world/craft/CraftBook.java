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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Persistent personal recipe knowledge, reserved work and original workshop decisions.
 *
 * <p>Use {@link #address(String)} to locate a character's own workshop record. The book tracks known
 * recipes, skill and one reserved work item. After the workshop verifies and pays for the reservation,
 * {@link #confirm(Receipt, String)} returns the next book with the original outcome and training
 * increment. {@link #receipt(java.util.UUID)} recovers that outcome by the exact order ID.</p>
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
        this(ownerKey(character), Set.of(), Map.of(), Optional.empty(), List.of(), 0);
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
                attributes.map().requireList("receipts", AttributeMap.class).stream().map(Receipt::read).toList(),
                attributes.map().snapshotVersion());
    }

    /**
     * Stage a new version while retaining unique original order IDs.
     * @param owner bare canonical player key
     * @param known learned recipe keys
     * @param experience craft training in tenths
     * @param pending current exact reservation
     * @param receipts ordered completed commands
     * @param version current persistence revision
     * @throws IllegalArgumentException if the saved owner, quantities or IDs are inconsistent
     */
    private CraftBook(String owner, Set<String> known, Map<String, Integer> experience, Optional<Work> pending,
                      List<Receipt> receipts, long version) {
        super(ownerKey("player:" + owner));
        this.known = Set.copyOf(known);
        this.experience = Map.copyOf(experience);
        this.pending = pending;
        this.receipts = List.copyOf(receipts);
        this.version = version;
        var orders = new java.util.HashSet<UUID>();
        if (version < 0 || this.experience.values().stream().anyMatch(value -> value < 0)
                || this.receipts.stream().anyMatch(receipt -> !orders.add(receipt.order()))
                || pending.filter(work -> orders.contains(work.order())).isPresent()) {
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
        return next.add(recipe) ? new CraftBook(name(), next, experience, pending, receipts, nextVersion()) : this;
    }

    /**
     * Stage one exact reservation.
     * @param work new proposal bound to an exact visit and inventory revision
     * @return next complete authoritatively booked work list
     */
    public CraftBook begin(Work work) {
        return new CraftBook(name(), known, experience, Optional.of(work), receipts, nextVersion());
    }

    /**
     * Stop only the pending work already checked by the workshop.
     * @return new version with the pending work removed
     */
    public CraftBook cancel() {
        return new CraftBook(name(), known, experience, Optional.empty(), receipts, nextVersion());
    }

    /**
     * Confirm one paid result and its exact training increment.
     * @param receipt original output and work identity
     * @param craft confirmed training track
     * @return staged atomic outcome and next private book
     */
    public CraftBook confirm(Receipt receipt, String craft) {
        var results = new ArrayList<>(receipts);
        results.add(receipt);
        var points = new LinkedHashMap<>(experience);
        points.merge(craft, 1, Math::addExact);
        return new CraftBook(name(), known, points, Optional.empty(), results, nextVersion());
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
        SALVAGE
    }

    /**
     * Reservation of one timed unit with the original recipe revision and ownership.
     * @param order client-selected idempotency key
     * @param visit exact authorized visit token
     * @param action class of workshop work
     * @param recipe exact authored recipe key
     * @param recipeRevision recipe version displayed to the owner
     * @param stockVersion ownership snapshot version at preview
     * @param movement version of the confirmed visit location
     * @param tool exact confirmed usable tool
     * @param item selected carried original piece when required
     * @param ready earliest authorized completion time
     * @param expires exclusive time at which the reservation expires
     */
    public record Work(UUID order, UUID visit, Action action, String recipe, long recipeRevision, long stockVersion, long movement,
                       UUID tool, Optional<UUID> item, Instant ready, Instant expires) {
        /**
         * Check exact versions and required input shape for all operations.
         * @throws IllegalArgumentException if operation, time, version or input does not match
         */
        public Work {
            if (recipeRevision < 1 || stockVersion < 0 || movement < 0 || (action == Action.FORGE) == item.isPresent()
                    || !ready.isBefore(expires) || item.filter(tool::equals).isPresent()) {
                throw new IllegalArgumentException("Invalid reserved workshop work");
            }
        }

        /** @return complete durable reservation */
        private AttributeMap attributes() {
            var data = new LinkedHashMap<String, Object>(Map.of("order", order.toString(), "visit", visit.toString(), "action", action.name(),
                    "recipe", recipe, "recipeRevision", recipeRevision, "stockVersion", stockVersion, "tool", tool.toString(),
                    "item", item.map(UUID::toString).orElse(""), "ready", ready.toString(), "expires", expires.toString()));
            data.put("movement", movement);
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
                    Instant.parse(map.require("expires", String.class)));
        }
    }

    /**
     * Original confirmed output for one workshop command.
     * @param work exact original reservation
     * @param pieces exact resulting confirmed piece IDs
     * @param at decision time
     * @param remaining original tool's remaining uses after booking
     */
    public record Receipt(Work work, List<UUID> pieces, Instant at, int remaining) {
        /** Copy the result so later possession changes cannot alter the confirmed answer. */
        public Receipt {
            pieces = List.copyOf(pieces);
        }

        /** @return original idempotency key */
        public UUID order() {
            return work.order();
        }

        /** @return complete original result */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("work", work.attributes(),
                    "pieces", pieces.stream().map(UUID::toString).toList(), "at", at.toString(), "remaining", remaining));
        }

        /**
         * Restore one original confirmed result.
         * @param map saved decision
         * @return exact original workshop outcome
         */
        private static Receipt read(AttributeMap map) {
            return new Receipt(Work.read(map.require("work", AttributeMap.class)),
                    map.requireList("pieces", String.class).stream().map(UUID::fromString).toList(),
                    Instant.parse(map.require("at", String.class)), map.require("remaining", BigInteger.class).intValueExact());
        }
    }
}
