package de.jadventure.business.world.player;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.combat.CombatEffects;
import de.jadventure.business.world.combat.WeaponPractice;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.SuperBuilder;
import lombok.experimental.Accessors;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A named player game object with a personal inventory and an optional saved location.
 *
 * <h2>Durable character state</h2>
 * <p>Build the concrete player with a name and a required inventory. This game object owns the
 * saved location, career, combat and ownership portions of the character snapshot. A saved
 * {@link PlayerLocation} tells the server where the player last stood. Current admission and
 * visit authority come from the server's world services.</p>
 *
 * <h2>Staging and publication</h2>
 * <p>Ownership belongs to one {@link Ownership} value. Use {@link #snapshotWithOwnership(Ownership,
 * String)} to write a proposed ownership snapshot without changing the live player. Call
 * {@link #publishOwnership(Ownership)} with the confirmed result after durable success.
 * {@link #snapshotWithCareer(Ownership, String, Career, CombatVitals)} captures training and
 * its matching resources along with ownership for a coordinated update.</p>
 *
 * <p>{@link #inventory()} exposes the current inventory in the original compatible order.
 * {@link Possessions} owns unique piece identities and inventory transformations.
 * The combat publication methods retain the confirmed values and effect cursors from the
 * same authoritative decision. {@link WeaponPractice} owns the progression arithmetic.
 * Player retains its confirmed rank alongside the combat activity for every later snapshot.</p>
 */
@Getter
@SuperBuilder
@Accessors(fluent = true)
public class Player extends GameObject {
    /** Original embedded inventory, including old objects without a piece ID. */
    @Getter(AccessLevel.NONE)
    @ManualAttributes("inventory")
    private final Inventory inventory;
    /** Original interleaving in mixed legacy inventories. An empty marker denotes a generic entry. */
    @Getter(AccessLevel.NONE)
    @ManualAttributes("legacyInventoryOrder")
    private final List<String> legacyInventoryOrder;
    /** Confirmed location and combat resources read together by the ordinary snapshot path. */
    @Getter(AccessLevel.NONE)
    @ManualAttributes({"location", "combatVitals", "career", "combatEffects", "weaponPractice"})
    private final AtomicReference<Activity> activity = new AtomicReference<>(
            new Activity(null, CombatVitals.full(), null, CombatEffects.empty(), WeaponPractice.baseline()));
    /** Versioned confirmed items and receipts from the most recent durable publication. */
    @Getter(AccessLevel.NONE)
    @ManualAttributes({"possessions", "snapshotVersion"})
    private final AtomicReference<Ownership> ownership = new AtomicReference<>(new Ownership(0, new Possessions()));

    /**
     * Create an individual player with an inventory.
     * @param name display name
     * @param inventory owned inventory
     */
    public Player(String name, Inventory inventory) {
        super(name);
        this.inventory = retainLegacy(inventory);
        legacyInventoryOrder = originalOrder(inventory, this.inventory);
        ownership.set(adoptPieces(inventory));
    }

    /**
     * Build a player with validated inherited fields and a required inventory.
     * @param builder player values including inherited object fields
     * @throws IllegalArgumentException if the name or stack size is invalid
     * @throws NullPointerException if the name or inventory is absent
     */
    protected Player(PlayerBuilder<?, ?> builder) {
        super(builder);
        this.inventory = retainLegacy(builder.inventory);
        legacyInventoryOrder = originalOrder(builder.inventory, inventory);
        ownership.set(adoptPieces(builder.inventory));
        activity.set(new Activity(builder.location, CombatVitals.full(), null, CombatEffects.empty(), WeaponPractice.baseline()));
    }

    /**
     * Restore shared game-object fields and the fields specific to a player.
     * @param attributes saved player attributes
     */
    @RestoreConstructor
    public Player(Attributes attributes) {
        super(attributes);
        Inventory saved = attributes.object("inventory", Inventory.class);
        this.inventory = retainLegacy(saved);
        legacyInventoryOrder = attributes.map().values().containsKey("legacyInventoryOrder")
                ? readOrder(attributes, inventory.elements().size()) : originalOrder(saved, inventory);
        CombatVitals vitals = attributes.map().values().containsKey("combatVitals")
                ? attributes.object("combatVitals", CombatVitals.class) : CombatVitals.full();
        PlayerLocation location = attributes.map().values().containsKey("location")
                ? PlayerLocation.read(attributes.require("location", AttributeMap.class)) : null;
        Career career = attributes.map().values().containsKey("career") ? attributes.object("career", Career.class) : null;
        if (career != null) {
            CombatVitals profile = career.fullVitals();
            if (vitals.resource() != profile.resource() || vitals.healthLimit() != profile.healthLimit()
                    || vitals.resourceLimit() != profile.resourceLimit()) {
                throw new IllegalArgumentException("Saved resources do not match the confirmed career");
            }
        }
        CombatEffects effects = attributes.map().values().containsKey("combatEffects")
                ? attributes.object("combatEffects", CombatEffects.class) : CombatEffects.empty();
        WeaponPractice practice = attributes.map().values().containsKey("weaponPractice")
                ? WeaponPractice.read(attributes.require("weaponPractice", AttributeMap.class)) : WeaponPractice.baseline();
        activity.set(new Activity(location, vitals, career, effects, practice));
        if (attributes.map().values().containsKey("possessions")) {
            if (inventory != saved) {
                throw new IllegalArgumentException("Identified pieces must use one inventory representation");
            }
            ownership.set(new Ownership(attributes.map().snapshotVersion(), attributes.object("possessions", Possessions.class)));
        } else if (attributes.map().snapshotVersion() != 0) {
            throw new IllegalArgumentException("Versioned player snapshot requires possessions");
        } else {
            ownership.set(adoptPieces(saved));
        }
    }

    /**
     * Keep the original inventory of generic objects, transferring identifiable items to the booking model.
     * @param supplied ordered original inventory
     * @return remaining generic entries, preserving the existing instance if nothing was moved
     */
    private static Inventory retainLegacy(Inventory supplied) {
        Objects.requireNonNull(supplied, "inventory");
        var entries = supplied.elements().stream().filter(item -> !(item instanceof ItemPiece)).toList();
        return entries.size() == supplied.elements().size() ? supplied : new Inventory(entries);
    }

    /**
     * Introduce existing identified pieces to the booking model without changing their order or identities.
     * @param supplied original inventory
     * @return initial unversioned ownership state
     */
    private static Ownership adoptPieces(Inventory supplied) {
        var pieces = supplied.elements().stream().filter(ItemPiece.class::isInstance).map(ItemPiece.class::cast).toList();
        return new Ownership(0, Possessions.adoptInventory(pieces));
    }

    /**
     * Record the legacy positions only when both generic and identified items were present.
     * @param supplied ordered original entries
     * @param generic original entries without their identified pieces
     * @return UUIDs and empty generic markers in the original order
     */
    private static List<String> originalOrder(Inventory supplied, Inventory generic) {
        if (supplied == generic || generic.elements().isEmpty()) {
            return List.of();
        }
        return supplied.elements().stream().map(item -> item instanceof ItemPiece piece ? piece.pieceId().toString() : "")
                .toList();
    }

    /**
     * Restore the ordering metadata without creating a second instance of any piece.
     * @param attributes saved player snapshot
     * @param genericEntries number of old entries without an item UUID
     * @return ordered markers for generic entries and migrated IDs
     * @throws IllegalArgumentException if the saved markers are inconsistent or use an invalid UUID
     */
    private static List<String> readOrder(Attributes attributes, int genericEntries) {
        var order = attributes.map().requireList("legacyInventoryOrder", String.class);
        var identities = new HashSet<UUID>();
        int markers = 0;
        for (String id : order) {
            if (id.isEmpty()) {
                markers++;
            } else {
                UUID pieceId = UUID.fromString(id);
                if (!pieceId.toString().equals(id) || !identities.add(pieceId)) {
                    throw new IllegalArgumentException("Invalid legacy inventory position: " + id);
                }
            }
        }
        if (markers != genericEntries) {
            throw new IllegalArgumentException("Invalid legacy inventory order");
        }
        return order;
    }

    /**
     * Read original inventory entries and newly booked carried pieces together.
     * @return detached inventory view in order, or the original inventory when no new piece is carried
     */
    public Inventory inventory() {
        var carried = ownership().possessions().carried();
        if (carried.isEmpty()) {
            return inventory;
        }
        if (!legacyInventoryOrder.isEmpty()) {
            return orderedInventory(carried);
        }
        var entries = new ArrayList<>(inventory.elements());
        entries.addAll(carried);
        return new Inventory(entries);
    }

    /**
     * Merge existing mixed legacy entries in their original order, appending newly acquired pieces.
     * @param carried current identified items
     * @return inventory with current carried items and legacy positions preserved
     */
    private Inventory orderedInventory(List<ItemPiece> carried) {
        var pieces = new LinkedHashMap<String, ItemPiece>();
        carried.forEach(piece -> pieces.put(piece.pieceId().toString(), piece));
        var entries = new ArrayList<GameObject>();
        var generic = inventory.elements().iterator();
        for (String id : legacyInventoryOrder) {
            if (id.isEmpty()) {
                entries.add(generic.next());
            } else {
                ItemPiece piece = pieces.remove(id);
                if (piece != null) {
                    entries.add(piece);
                }
            }
        }
        entries.addAll(pieces.values());
        return new Inventory(entries);
    }

    /** @return the latest committed possession state and snapshot version */
    public Ownership ownership() {
        return ownership.get();
    }

    /**
     * Resolve the live player's normal carrying threshold before checking the next move or booking.
     * @return the ordinary carrying limit in grams
     */
    public long carryingCapacityGrams() {
        return career().map(Career::carryingCapacityGrams).orElse((long) CarryingRules.LEGACY_CAPACITY);
    }

    /** @return mobility derived from the exact latest inventory and current carrying capacity */
    public CarryingRules.Load carryingLoad() {
        return CarryingRules.load(ownership().possessions().carriedGrams(), carryingCapacityGrams());
    }

    /**
     * Check current mass and both carried entry limits over one complete authoritative candidate.
     * @param previous committed possession state before the change
     * @param proposed staged possession state
     * @return whether the proposal fits the slot limit or reduces or retains a legacy excess
     */
    public boolean acceptsCarriedSlots(Possessions previous, Possessions proposed) {
        return acceptsCarriedSlots(previous, proposed, carryingCapacityGrams());
    }

    /**
     * Validate the same complete inventory against a career capacity staged in the same transaction.
     * @param previous current confirmed possession state
     * @param proposed staged possession state
     * @param capacityGrams normal weight capacity of the staged character
     * @return whether the proposed inventory can be committed
     */
    public boolean acceptsCarriedSlots(Possessions previous, Possessions proposed, long capacityGrams) {
        long legacySlots = inventory.elements().size();
        long before = legacySlots + previous.carried().size();
        long after = legacySlots + proposed.carried().size();
        return after <= Math.max(Possessions.CARRY_SLOTS, before)
                && legacySlots + proposed.ownedEntries() <= Math.max(CarryingRules.OWNED_ENTRIES,
                        legacySlots + previous.ownedEntries())
                && CarryingRules.permits(previous, proposed, capacityGrams);
    }

    /**
     * Compare the player attributes that a transferred ownership version must not replace.
     * @param other another player object representing the same saved identity
     * @return whether the normalized name, concrete class, original inventory and other attributes match
     */
    public boolean sameOwnershipBasis(Player other) {
        return this == other || ownershipBasis().equals(other.ownershipBasis());
    }

    /**
     * Isolate the original character fields from state that evolves during gameplay.
     * @return saved attributes excluding location, combat resources and booked ownership state
     */
    private Map<String, Object> ownershipBasis() {
        var basis = new LinkedHashMap<>(attributes().values());
        basis.put("name", name().toLowerCase(Locale.ROOT));
        basis.remove("location");
        basis.remove("possessions");
        basis.remove("combatVitals");
        basis.remove("combatEffects");
        basis.remove("weaponPractice");
        basis.remove(AttributeMap.SNAPSHOT_VERSION);
        return basis;
    }

    /**
     * Create the full saved player state without publishing new possession attributes to live readers.
     * @param candidate staged ownership state for a commit
     * @param displayName previously saved display name or the live name for the first save
     * @return complete snapshot including the current position and subclass fields
     */
    public AttributeMap snapshotWithOwnership(Ownership candidate, String displayName) {
        var snapshot = new LinkedHashMap<>(attributes().values());
        snapshot.put("name", displayName);
        putOwnership(snapshot, candidate);
        return new AttributeMap(snapshot);
    }

    /**
     * Stage a complete training snapshot without first changing the live player.
     * @param candidate ownership containing the staged starter gifts or existing inventory
     * @param displayName previously stored spelling of the player's name
     * @param career permanent class and confirmed training
     * @param vitals resources derived from the same training decision
     * @return complete snapshot for one atomic booking
     */
    public AttributeMap snapshotWithCareer(Ownership candidate, String displayName, Career career, CombatVitals vitals) {
        var snapshot = new LinkedHashMap<>(snapshotWithOwnership(candidate, displayName).values());
        snapshot.put("career", career.attributes());
        snapshot.put("combatVitals", vitals.attributes());
        return new AttributeMap(snapshot);
    }

    /**
     * Replace the live view only after checking that the new state is already committed.
     * @param committed ownership state read from or confirmed by storage
     */
    public void publishOwnership(Ownership committed) {
        ownership.set(committed);
    }

    /** @return confirmed health and energy in one immutable value */
    public CombatVitals combatVitals() {
        return activity.get().vitals();
    }

    /** @return confirmed permanent class and current training, when selected */
    public Optional<Career> career() {
        return Optional.ofNullable(activity.get().career());
    }

    /**
     * Publish one confirmed class and its matching resources while retaining the current location.
     * @param career saved career publication
     * @param state saved combat profile
     */
    public void publishCareer(Career career, CombatVitals state) {
        Objects.requireNonNull(career, "confirmed career");
        Objects.requireNonNull(state, "confirmed combat resources");
        activity.updateAndGet(previous -> new Activity(previous.location(), state, career, previous.effects(), previous.practice()));
    }

    /**
     * Publish health and energy confirmed by a complete combat step.
     * @param state confirmed combat resources
     */
    public void publishCombatVitals(CombatVitals state) {
        Objects.requireNonNull(state, "combat vitals");
        activity.updateAndGet(previous -> new Activity(previous.location(), state, previous.career(), previous.effects(), previous.practice()));
    }

    /** {@return the owning character's confirmed ordinary weapon ranks} */
    public WeaponPractice weaponPractice() {
        return activity.get().practice();
    }

    /**
     * Publish updated practice calculated by the authoritative combat turn.
     * @param practice confirmed personal weapon ranks
     */
    public void publishWeaponPractice(WeaponPractice practice) {
        Objects.requireNonNull(practice, "confirmed weapon practice");
        activity.updateAndGet(previous -> new Activity(previous.location(), previous.vitals(),
                previous.career(), previous.effects(), practice));
    }

    /** @return confirmed durable timing and source state */
    public CombatEffects combatEffects() {
        return activity.get().effects();
    }

    /**
     * Publish effective values and the exact effect cursors from the same authoritative step.
     * @param vitals final resources after concurrent damage and healing
     * @param effects remaining immutable timing and effect sources
     */
    public void publishCombat(CombatVitals vitals, CombatEffects effects) {
        activity.updateAndGet(previous -> new Activity(previous.location(), vitals, previous.career(), effects, previous.practice()));
    }

    /**
     * Restore confirmed gameplay at an exact checked position without accepting older timers.
     * @param location confirmed admission location
     * @param vitals authoritative health and resource values
     * @param effects authoritative timing state
     */
    public void recordActivity(PlayerLocation location, CombatVitals vitals, CombatEffects effects) {
        activity.updateAndGet(previous -> new Activity(location, vitals, previous.career(), effects, previous.practice()));
    }

    /**
     * Access the most recently accepted location independently of active membership.
     * @return saved location, if present
     */
    public Optional<PlayerLocation> location() {
        return Optional.ofNullable(activity.get().location());
    }

    /**
     * Record a location validated by the server's world service.
     * @param location accepted location
     */
    public void recordLocation(PlayerLocation location) {
        Objects.requireNonNull(location, "location");
        activity.updateAndGet(previous -> new Activity(location, previous.vitals(), previous.career(), previous.effects(), previous.practice()));
    }

    /**
     * Publish a checked location together with combat resources from the same authoritative decision.
     * @param location confirmed admission or revival cell
     * @param vitals confirmed health and energy
     */
    public void recordActivity(PlayerLocation location, CombatVitals vitals) {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(vitals, "combat vitals");
        activity.updateAndGet(previous -> new Activity(location, vitals, previous.career(), previous.effects(), previous.practice()));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("inventory", inventory.attributes());
        if (!legacyInventoryOrder.isEmpty()) {
            attributes.put("legacyInventoryOrder", legacyInventoryOrder);
        }
        Activity snapshot = activity.get();
        if (snapshot.location() != null) {
            attributes.put("location", snapshot.location().attributes());
        }
        CombatVitals vitals = snapshot.vitals();
        if (!vitals.defaultFull()) {
            attributes.put("combatVitals", vitals.attributes());
        }
        if (!snapshot.effects().inactive()) {
            attributes.put("combatEffects", snapshot.effects().attributes());
        }
        if (snapshot.practice() != WeaponPractice.baseline()) {
            attributes.put("weaponPractice", snapshot.practice().attributes());
        }
        if (snapshot.career() != null) {
            attributes.put("career", snapshot.career().attributes());
        }
        putOwnership(attributes, ownership());
    }

    /**
     * Preserve the original player's attribute shape before its first confirmed order.
     * @param attributes complete player attributes under construction
     * @param state confirmed ownership state to encode
     */
    private static void putOwnership(Map<String, Object> attributes, Ownership state) {
        if (state.snapshotVersion() > 0 || !state.possessions().carried().isEmpty()) {
            attributes.put("possessions", state.possessions().attributes());
        }
        if (state.snapshotVersion() > 0) {
            attributes.put(AttributeMap.SNAPSHOT_VERSION, state.snapshotVersion());
        }
    }

    /**
     * Coherent last confirmed position, health and training state.
     * @param location accepted location, null for a player who has never entered
     * @param vitals confirmed combat resources
     * @param career confirmed training, null when no class was selected
     * @param effects independent persistent deadlines and original sources
     * @param practice confirmed personal ranks earned from ordinary combat
     */
    private record Activity(PlayerLocation location, CombatVitals vitals, Career career, CombatEffects effects,
                            WeaponPractice practice) {
    }

    /**
     * Preserve the optional location exposed by builders for this class and its subclasses.
     * @param <C> concrete player type
     * @param <B> concrete builder type
     */
    public abstract static class PlayerBuilder<C extends Player, B extends PlayerBuilder<C, B>>
            extends GameObject.GameObjectBuilder<C, B> {
        /** Optional initial location supplied through the builder. */
        private PlayerLocation location;

        /**
         * Set the initial location of the player snapshot.
         * @param location optional saved location, null for a player who has never entered
         * @return the same builder
         */
        public B location(PlayerLocation location) {
            this.location = location;
            return self();
        }
    }

    /**
     * Committed per-player item state paired with the storage version used to reject stale saves.
     * @param snapshotVersion number of durable player snapshot changes from the possession service
     * @param possessions confirmed inventory, equipment, storage and receipts
     */
    public record Ownership(long snapshotVersion, Possessions possessions) {
        /** Validate the storage version and presence of its business state. */
        public Ownership {
            Objects.requireNonNull(possessions, "possessions");
            if (snapshotVersion < 0 || (snapshotVersion == 0 && !possessions.receipts().isEmpty())) {
                throw new IllegalArgumentException("Invalid possession snapshot version");
            }
        }
    }
}
