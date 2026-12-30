package de.jadventure.business.world.player;

import de.jadventure.persistence.Derived;
import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.item.EquipmentValue;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate.Kind;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.model.world.Attributes;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.Comparator;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/**
 * Immutable value of a player's confirmed items, equipment, storage and receipts.
 *
 * <h2>Identity and locations</h2>
 * <p>This immutable value covers carried pieces, equipped slots and bags, personal storage,
 * named sets and order receipts. A physical piece has one owner-local UUID even while it moves
 * among those locations. A two-handed weapon appears in both combat hand assignments without
 * creating a second piece.</p>
 *
 * <h2>Proposals</h2>
 * <p>Operations such as {@link #equip(UUID)}, {@link #pack(UUID, UUID)} and
 * {@link #split(UUID, int, UUID)} return complete candidate values. The candidates validate
 * identity and local placement constraints. Their caller also checks carrying rules, exact visit
 * authority and any in-flight reservations before persistence. {@link #confirmed(PossessionReceipt)}
 * binds the outcome of an exact order to the validated inventory revision.</p>
 *
 * <p>Use {@link #receivePickup(ItemPiece)} for ground intake when compatible stacks may absorb
 * the received amount. {@link Intake} carries the staged inventory and the piece ID referenced
 * by the resulting receipt.</p>
 */
@Getter
@Accessors(fluent = true)
public final class Possessions extends GameObject {
    /** Maximum number of carried pieces or stacks. */
    public static final int CARRY_SLOTS = 40;
    /** Maximum number of pieces or stacks in personal storage. */
    public static final int STORAGE_SLOTS = 80;
    /** Initial collection limit for named outfit arrangements. */
    private static final int SET_LIMIT = 32;
    /** The inventory's ordinary carried items. */
    @ManualAttributes("carried")
    private final List<ItemPiece> carried;
    /** Equipped objects once each, including a two-handed weapon. */
    @ManualAttributes("equipped")
    private final List<ItemPiece> equipped;
    /** Derived hand and clothing assignments, checked when the snapshot is built. */
    @Derived
    @Getter(AccessLevel.NONE)
    private final Map<String, ItemPiece> equippedBySlot;
    /** A single ring in the right slot keeps that position across other equipment changes and restore. */
    @ManualAttributes("rightRingOnly")
    @Getter(AccessLevel.NONE)
    private final boolean rightRingOnly;
    /** Separate storage with no carried mass. */
    @ManualAttributes("stored")
    private final List<ItemPiece> stored;
    /** Equipped containers and their contents, owned only here. */
    @ManualAttributes("bags")
    private final List<EquippedBag> bags;
    /** Personal named selections of exact equipped pieces. */
    @ManualAttributes("equipmentSets")
    private final List<EquipmentSet> equipmentSets;
    /** Mobility mass is derived once as part of this immutable inventory. */
    @Derived
    private final BigInteger carriedGrams;
    /** Entry count bounded across inventory, equipment, storage and contents. */
    @Derived
    private final long ownedEntries;
    /** Per-player order history in confirmation order. */
    @ManualAttributes("receipts")
    private final List<PossessionReceipt> receipts;
    /** Revision of the confirmed item and equipment state. */
    @ManualAttributes("revision")
    private final long revision;

    /** Create the first inventory state for an old or new player without a booking. */
    public Possessions() {
        this(List.of(), List.of(), List.of(), List.of(), 0);
    }

    /**
     * Keep identified legacy inventory entries available without replacing any UUIDs.
     * @param pieces old carried pieces in their saved order
     * @return initial state, including any items grandfathered above a new capacity limit
     */
    static Possessions adoptInventory(List<ItemPiece> pieces) {
        return new Possessions(pieces, List.of(), List.of(), List.of(), 0);
    }

    /**
     * Reconstruct an embedded inventory state from its attributes.
     * @param attributes saved inventory, equipment, storage and receipts
     * @throws IllegalArgumentException if the saved item locations, equipment or receipts are inconsistent
     * @throws ArithmeticException if the stored revision exceeds the long range
     */
    @RestoreConstructor
    Possessions(Attributes attributes) {
        this(attributes.objects("carried", ItemPiece.class), attributes.objects("equipped", ItemPiece.class),
                attributes.objects("stored", ItemPiece.class), attributes.objects("receipts", PossessionReceipt.class),
                attributes.require("revision", BigInteger.class).longValueExact(),
                attributes.map().values().containsKey("bags") ? attributes.objects("bags", EquippedBag.class) : List.of(),
                attributes.map().values().containsKey("equipmentSets")
                        ? attributes.objects("equipmentSets", EquipmentSet.class) : List.of(),
                attributes.valueOr("rightRingOnly", Boolean.class, false));
    }

    /**
     * Create and validate a complete immutable possession state.
     * @param carried carried pieces
     * @param equipped equipped pieces
     * @param stored stored pieces
     * @param receipts confirmed orders
     * @param revision current item revision
     */
    private Possessions(List<ItemPiece> carried, List<ItemPiece> equipped, List<ItemPiece> stored,
                        List<PossessionReceipt> receipts, long revision) {
        this(carried, equipped, stored, receipts, revision, List.of(), List.of(), false);
    }

    /**
     * Create and validate the full inventory across regular, storage, equipment and container locations.
     * @param carried regular carried pieces
     * @param equipped equipped hand and clothing pieces
     * @param stored private storage items
     * @param receipts confirmed orders
     * @param revision current inventory revision
     * @param bags occupied container slots and their contents
     * @param equipmentSets named personal outfit references
     * @param rightRingOnly whether the only ring is currently at its right position
     */
    private Possessions(List<ItemPiece> carried, List<ItemPiece> equipped, List<ItemPiece> stored,
                        List<PossessionReceipt> receipts, long revision, List<EquippedBag> bags, List<EquipmentSet> equipmentSets,
                        boolean rightRingOnly) {
        super("possessions");
        this.carried = List.copyOf(carried);
        this.equipped = List.copyOf(equipped);
        this.rightRingOnly = rightRingOnly;
        equippedBySlot = assignSlots(this.equipped, rightRingOnly);
        this.stored = List.copyOf(stored);
        this.receipts = List.copyOf(receipts);
        this.bags = List.copyOf(bags);
        this.equipmentSets = List.copyOf(equipmentSets);
        this.revision = revision;
        checkOwnership();
        ownedEntries = this.carried.size() + this.equipped.size() + this.stored.size()
                + this.bags.stream().mapToLong(bag -> 1L + bag.contents().size()).sum();
        carriedGrams = Stream.concat(Stream.concat(this.carried.stream(), this.equipped.stream())
                .map(piece -> CarryingRules.mass(piece, false)), this.bags.stream().map(EquippedBag::grams))
                .reduce(BigInteger.ZERO, BigInteger::add);
    }

    /**
     * Validate unique identities, container and set limits, and receipt identities.
     * @throws IllegalArgumentException if any location, limit or reference is inconsistent
     */
    private void checkOwnership() {
        var pieceIds = new HashSet<UUID>();
        allPieces().flatMap(piece -> piece.value() == null ? Stream.of(piece)
                : Stream.concat(Stream.of(piece), piece.value().stone().stream())).forEach(piece -> {
            if (!pieceIds.add(piece.pieceId())) {
                throw new IllegalArgumentException("Duplicated owned piece: " + piece.pieceId());
            }
        });
        if (bags.stream().map(EquippedBag::slot).distinct().count() != bags.size()
                || equipmentSets.size() > SET_LIMIT
                || equipmentSets.stream().map(EquipmentSet::name).distinct().count() != equipmentSets.size()) {
            throw new IllegalArgumentException("Invalid bag slots or equipment sets");
        }
        var orderIds = new HashSet<UUID>();
        if (revision < 0 || receipts.stream()
                .anyMatch(receipt -> receipt.revision() > revision || !orderIds.add(receipt.order().id()))) {
            throw new IllegalArgumentException("Invalid possession receipt history");
        }
    }

    /** @return all exact currently owned pieces, including those in a bag or personal storage */
    private Stream<ItemPiece> allPieces() {
        var owned = Stream.of(carried, equipped, stored).flatMap(List::stream);
        return Stream.concat(owned, bags.stream().flatMap(bag -> Stream.concat(Stream.of(bag.bag()), bag.contents().stream())));
    }

    /**
     * Find a piece in any location owned by this character.
     * @param id exact piece identity
     * @return the owned piece, including equipment, bag contents, and stored pieces
     */
    public Optional<ItemPiece> findPiece(UUID id) {
        return allPieces().filter(piece -> piece.pieceId().equals(id)).findFirst();
    }

    /**
     * Report the combat hand assignments. A two-hander appears in both slots with one piece ID.
     * @return read-only hand slot map
     */
    public Map<Hand, ItemPiece> hands() {
        var hands = new EnumMap<Hand, ItemPiece>(Hand.class);
        for (Hand hand : Hand.values()) {
            var piece = equippedBySlot.get(hand.name());
            if (piece != null) {
                hands.put(hand, piece);
            }
        }
        return Map.copyOf(hands);
    }

    /**
     * Resolve the clothing location of an individual piece from its captured template.
     * The ordinary material kind stays valid for existing snapshots.
     * @param piece exact piece whose apparel slot is requested
     * @return the supported clothing slot or an empty result for other pieces and stacks
     */
    public static Optional<WearSlot> wearSlot(ItemPiece piece) {
        if (piece.kind() != Kind.MATERIAL || !piece.stackSize().isEmpty()) {
            return Optional.empty();
        }
        if (piece.value() != null) {
            return switch (piece.value().slot()) {
                case CHEST -> Optional.of(WearSlot.CHEST);
                case LEGS -> Optional.of(WearSlot.LEGS);
                case HEAD -> Optional.of(WearSlot.HEAD);
                case FEET -> Optional.of(WearSlot.FEET);
                default -> Optional.empty();
            };
        }
        return switch (piece.templateId()) {
            case "item:starter-boots" -> Optional.of(WearSlot.FEET);
            case "item:travel-cloak" -> Optional.of(WearSlot.BACK);
            case "item:starter-robe", "item:starter-chest" -> Optional.of(WearSlot.CHEST);
            case "item:starter-legs" -> Optional.of(WearSlot.LEGS);
            default -> Optional.empty();
        };
    }

    /**
     * Find the equipped pieces that occupy any of the candidate's actual hands.
     * @param candidate exact piece being considered for equipment
     * @return incompatible equipped hand pieces, in equipment order
     */
    public List<ItemPiece> displacedFromHands(ItemPiece candidate) {
        return candidate.kind().held() ? displacedEquipment(candidate) : List.of();
    }

    /**
     * Find the equipped pieces that occupy any slot of the exact candidate.
     * @param candidate piece being considered for equipment
     * @return incompatible equipped pieces in their original order, empty for an unequippable piece
     */
    public List<ItemPiece> displacedEquipment(ItemPiece candidate) {
        return equipmentChoice(candidate, ignored -> 0).map(EquipmentChoice::displaced).orElse(List.of());
    }

    /**
     * Enumerate actual slot outcomes for the candidate, including each ring position separately.
     * @param candidate exact piece with its original captured slot
     * @return fixed hand or apparel outcome, both ring outcomes, or no wearable slot
     */
    public List<EquipmentChoice> equipmentChoices(ItemPiece candidate) {
        if (ring(candidate)) {
            return List.of(choice(candidate, List.of("RING_LEFT")), choice(candidate, List.of("RING_RIGHT")));
        }
        return candidate.kind().held() || wearSlot(candidate).isPresent()
                ? List.of(choice(candidate, slotsOf(candidate))) : List.of();
    }

    /**
     * Select the same ordinary swap for inspection and commitment.
     * @param candidate exact equipment to evaluate
     * @param level wearer-specific usable level of a displaced piece
     * @return first free slot or weakest individual ring, preserving declaration order for a tie
     */
    public Optional<EquipmentChoice> equipmentChoice(ItemPiece candidate, ToIntFunction<ItemPiece> level) {
        return equipmentChoices(candidate).stream().min(Comparator
                .comparingInt((EquipmentChoice choice) -> choice.displaced().size())
                .thenComparingInt(choice -> choice.displaced().stream().mapToInt(level).sum()));
    }

    /**
     * Resolve real occupied slots without counting a two-handed incumbent twice.
     * @param candidate exact equipment that would occupy the slots
     * @param required exact slots affected by this alternative
     * @return stabilized replacement plan
     */
    private EquipmentChoice choice(ItemPiece candidate, List<String> required) {
        var displaced = equipped.stream().filter(piece -> !piece.pieceId().equals(candidate.pieceId())
                && required.stream().anyMatch(slot -> piece.equals(equippedBySlot.get(slot)))).toList();
        return new EquipmentChoice(required, displaced);
    }

    /**
     * Determine whether a distinct rated material is already a physical ring.
     * @param piece exact inventory piece
     * @return whether the ring consumes one of the shared ring slots
     */
    private static boolean ring(ItemPiece piece) {
        return piece.kind() == Kind.MATERIAL && piece.stackSize().isEmpty() && piece.value() != null
                && piece.value().slot() == EquipmentValue.Slot.RING;
    }

    /**
     * One set of slots occupied together and the distinct pieces returned to the owner.
     * @param slots exact slots selected together
     * @param displaced originals that would enter carried inventory
     */
    public record EquipmentChoice(List<String> slots, List<ItemPiece> displaced) { }

    /**
     * Compute the effective non-container slots of a candidate equipment collection.
     * @param equipment exact candidate pieces
     * @param rightRingOnly true for a lone ring fixed in the right position
     * @return exact assignments in compatible slots
     * @throws IllegalArgumentException if the assignments conflict or a piece cannot be equipped
     */
    private static Map<String, ItemPiece> assignSlots(List<ItemPiece> equipment, boolean rightRingOnly) {
        if (rightRingOnly && equipment.stream().filter(Possessions::ring).count() != 1) {
            throw new IllegalArgumentException("Right ring position needs one ring");
        }
        var result = new LinkedHashMap<String, ItemPiece>();
        for (ItemPiece piece : equipment) {
            var slots = ring(piece) ? List.of(rightRingOnly || result.containsKey("RING_LEFT") ? "RING_RIGHT" : "RING_LEFT") : slotsOf(piece);
            for (String slot : slots) {
                if (result.putIfAbsent(slot, piece) != null) {
                    throw new IllegalArgumentException("More than one piece in " + slot);
                }
            }
        }
        return Map.copyOf(result);
    }

    /**
     * Identify the fixed equipment assignments of a carried or equipped piece.
     * @param piece exact equipment candidate
     * @return the required hand slots or the one clothing slot
     * @throws IllegalArgumentException if this kind of piece uses no ordinary equipment slot
     */
    private static List<String> slotsOf(ItemPiece piece) {
        return switch (piece.kind()) {
            case SHIELD, OFF_HAND_BLADE -> List.of(Hand.OFF.name());
            case SWORD -> List.of(Hand.MAIN.name());
            case TWO_HANDED -> List.of(Hand.MAIN.name(), Hand.OFF.name());
            default -> wearSlot(piece).map(slot -> List.of(slot.name()))
                    .orElseThrow(() -> new IllegalArgumentException("Piece cannot occupy an equipment slot"));
        };
    }

    /**
     * Find the committed result of an earlier request.
     * @param orderId requester-assigned command ID
     * @return matching result, if already committed
     */
    public Optional<PossessionReceipt> receipt(UUID orderId) {
        return receipts.stream().filter(receipt -> receipt.order().id().equals(orderId)).findFirst();
    }

    /**
     * Record the receipt with the staged state whose identity was used for the booking.
     * @param receipt decision and resulting item revision
     * @return complete snapshot including the new receipt
     */
    public Possessions confirmed(PossessionReceipt receipt) {
        var history = new ArrayList<>(receipts);
        history.add(receipt);
        return new Possessions(carried, equipped, stored, history, receipt.revision(), bags, equipmentSets, rightRingOnly);
    }

    /**
     * Stage one received transfer of already verified carried pieces, then increment inventory revision once.
     * @param confirmed resulting carried state using the same equipment and storage
     * @return new confirmed version for the transaction
     */
    public Possessions transferred(List<ItemPiece> confirmed) {
        var checked = changed(confirmed, equipped, stored);
        return new Possessions(checked.carried, equipped, stored, receipts, Math.incrementExact(revision), bags, equipmentSets, rightRingOnly);
    }

    /**
     * Add the exact ground piece to carried inventory after checking capacity.
     * @param piece piece to carry
     * @return staged inventory
     * @throws IllegalArgumentException if the piece is empty, duplicated or would exceed capacity
     */
    public Possessions receive(ItemPiece piece) {
        if (piece.quantity().signum() <= 0) {
            throw new IllegalArgumentException("Cannot carry an empty ground stack");
        }
        var next = new ArrayList<>(carried);
        next.add(piece);
        return changed(next, equipped, stored);
    }

    /**
     * Fill compatible general stacks in existing order before consuming a new carry slot.
     * @param source exact incoming ground piece
     * @return complete inventory and deterministic surviving piece for the receipt
     */
    public Intake receivePickup(ItemPiece source) {
        if (source.quantity().signum() <= 0 || allPieces().anyMatch(piece -> piece.pieceId().equals(source.pieceId()))) {
            throw new IllegalArgumentException("Invalid incoming piece");
        }
        var next = new ArrayList<>(carried);
        var remaining = source.quantity();
        UUID firstTarget = null;
        for (int i = 0; i < next.size() && remaining.signum() > 0; i++) {
            var target = next.get(i);
            if (!source.stacksWith(target)) {
                continue;
            }
            BigInteger moved = remaining.min(target.maximum().subtract(target.quantity()));
            if (moved.signum() > 0) {
                if (firstTarget == null) {
                    firstTarget = target.pieceId();
                }
                next.set(i, target.withQuantity(target.pieceId(), target.quantity().add(moved)));
                remaining = remaining.subtract(moved);
            }
        }
        if (remaining.equals(source.quantity())) {
            return new Intake(receive(source), source.pieceId());
        }
        if (remaining.signum() > 0) {
            next.add(source.withQuantity(source.pieceId(), remaining));
        }
        return new Intake(changed(next, equipped, stored), remaining.signum() > 0 ? source.pieceId() : firstTarget);
    }

    /**
     * Place a carried bag in the requested vacant slot or exchange an empty bag.
     * @param id carried container
     * @param slot exact chosen bag position
     * @return staged container change
     */
    public Possessions equipBag(UUID id, EquippedBag.Slot slot) {
        var piece = requirePiece(carried, id);
        var regular = new ArrayList<>(without(carried, id));
        var next = new ArrayList<EquippedBag>();
        for (EquippedBag current : bags) {
            if (current.slot() == slot) {
                requireEmpty(current);
                regular.add(current.bag());
            } else {
                next.add(current);
            }
        }
        next.add(new EquippedBag(slot, piece, List.of()));
        return changed(regular, equipped, stored, next, equipmentSets);
    }

    /**
     * Remove an equipped container only after all of its contents have been removed.
     * @param id exact equipped container piece
     * @return stage with the former container carried normally
     */
    public Possessions unequipBag(UUID id) {
        var bag = bag(id);
        requireEmpty(bag);
        var regular = new ArrayList<>(carried);
        regular.add(bag.bag());
        return changed(regular, equipped, stored, bags.stream().filter(current -> current != bag).toList(), equipmentSets);
    }

    /**
     * Move one regular item into the specified equipped container.
     * @param item exact carried piece
     * @param container exact equipped bag piece
     * @return staged change
     */
    public Possessions pack(UUID item, UUID container) {
        var bag = bag(container);
        var contents = new ArrayList<>(bag.contents());
        contents.add(requirePiece(carried, item));
        return changeBag(bag, contents, without(carried, item));
    }

    /**
     * Move one contained item back to regular carried inventory.
     * @param item exact piece
     * @param container exact equipped bag known to contain the piece
     * @return staged change
     */
    public Possessions unpack(UUID item, UUID container) {
        var bag = bag(container);
        var regular = new ArrayList<>(carried);
        regular.add(requirePiece(bag.contents(), item));
        return changeBag(bag, without(bag.contents(), item), regular);
    }

    /**
     * Validate the proposed container entry before constructing the complete candidate.
     * @param original exact prior container
     * @param contents new contents
     * @param regular resulting regular inventory
     * @return complete candidate inventory
     */
    private Possessions changeBag(EquippedBag original, List<ItemPiece> contents, List<ItemPiece> regular) {
        var replacement = new EquippedBag(original.slot(), original.bag(), contents);
        var next = bags.stream().map(current -> current == original ? replacement : current).toList();
        return changed(regular, equipped, stored, next, equipmentSets);
    }

    /**
     * Find the exact currently equipped container.
     * @param id bag piece ID, never a regular carried bag
     * @return live inventory slot from this immutable state
     */
    private EquippedBag bag(UUID id) {
        return bags.stream().filter(current -> current.bag().pieceId().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Container must be equipped"));
    }

    /**
     * Check that the selected bag can leave or change its slot.
     * @param current currently equipped container
     */
    private static void requireEmpty(EquippedBag current) {
        if (!current.contents().isEmpty()) {
            throw new IllegalArgumentException("A filled container must stay equipped in its slot");
        }
    }

    /**
     * Snapshot the current equipment by exact piece and actual slot.
     * @param name visible set label
     * @return staged named arrangement, replacing the same label if present
     */
    public Possessions saveEquipmentSet(String name) {
        var saved = new EquipmentSet(name, equipmentSlots());
        var next = new ArrayList<>(equipmentSets.stream().filter(set -> !set.name().equals(name)).toList());
        next.add(saved);
        return changed(carried, equipped, stored, bags, next);
    }

    /** @return current hand, clothing and container equipment by exact slot */
    public Map<String, UUID> equipmentSlots() {
        var slots = new LinkedHashMap<String, UUID>();
        equippedBySlot.forEach((slot, piece) -> slots.put(slot, piece.pieceId()));
        bags.forEach(bag -> slots.put(bag.name(), bag.bag().pieceId()));
        return Map.copyOf(slots);
    }

    /**
     * Check whether the named set's saved pieces are equipped at their exact saved slots.
     * @param set selected saved arrangement
     * @return whether all selected slots match, regardless of compatible additional equipment
     */
    public boolean matches(EquipmentSet set) {
        return equipmentSlots().entrySet().containsAll(set.entries().entrySet());
    }

    /**
     * Stage the full named outfit once, clearing only occupied, incompatible slots.
     * @param name saved arrangement to apply
     * @return staged whole outfit and carried pieces
     */
    public Possessions applyEquipmentSet(String name) {
        var saved = equipmentSets.stream().filter(set -> set.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown equipment set"));
        var slots = saved.entries();
        var pool = new LinkedHashMap<UUID, ItemPiece>();
        carried.forEach(piece -> pool.put(piece.pieceId(), piece));
        equipped.forEach(piece -> pool.put(piece.pieceId(), piece));
        var nextBags = stageBags(slots, pool);
        var nextEquipment = new ArrayList<ItemPiece>();
        slots.entrySet().stream().filter(entry -> !entry.getKey().startsWith("BAG_")).sorted(Map.Entry.comparingByKey())
                .map(Map.Entry::getValue)
                .distinct().forEach(id -> nextEquipment.add(take(pool, id)));
        boolean savedRightOnly = slots.containsKey("RING_RIGHT") && !slots.containsKey("RING_LEFT");
        var desired = assignSlots(nextEquipment, savedRightOnly);
        if (!desired.entrySet().stream().allMatch(entry -> entry.getValue().pieceId().equals(slots.get(entry.getKey())))) {
            throw new IllegalArgumentException("Saved equipment assignments conflict with those pieces");
        }
        for (ItemPiece current : equipped) {
            String ringSlot = current.equals(equippedBySlot.get("RING_RIGHT")) ? "RING_RIGHT" : "RING_LEFT";
            if (pool.containsKey(current.pieceId()) && (ring(current)
                    ? !desired.containsKey(ringSlot) : slotsOf(current).stream().noneMatch(desired::containsKey))) {
                var retained = take(pool, current.pieceId());
                if (ring(retained) && "RING_LEFT".equals(ringSlot) && desired.containsKey("RING_RIGHT")) {
                    nextEquipment.add(nextEquipment.indexOf(desired.get("RING_RIGHT")), retained);
                } else {
                    nextEquipment.add(retained);
                }
            }
        }
        boolean rightOnly = nextEquipment.stream().filter(Possessions::ring).count() == 1
                && (savedRightOnly || !slots.containsKey("RING_LEFT") && retainsLoneRightRing(nextEquipment));
        var result = changed(List.copyOf(pool.values()), nextEquipment, stored, nextBags, equipmentSets, rightOnly);
        if (!result.matches(saved)) {
            throw new IllegalArgumentException("Saved equipment slots are incompatible");
        }
        return result;
    }

    /**
     * Retain compatible current bags and stage replacements in the exact requested slots.
     * @param slots requested outfit bindings
     * @param pool movable regular pieces and pieces displaced from their previous equipment
     * @return complete new container positions
     */
    private List<EquippedBag> stageBags(Map<String, UUID> slots, Map<UUID, ItemPiece> pool) {
        var candidate = new EnumMap<EquippedBag.Slot, EquippedBag>(EquippedBag.Slot.class);
        for (EquippedBag current : bags) {
            var requested = slots.get(current.name());
            var id = current.bag().pieceId();
            if (id.equals(requested) || (requested == null && !slots.containsValue(id))) {
                candidate.put(current.slot(), current);
            } else {
                requireEmpty(current);
                pool.put(id, current.bag());
            }
        }
        for (EquippedBag.Slot slot : EquippedBag.Slot.values()) {
            var requested = slots.get(slot.name());
            if (requested != null && !candidate.containsKey(slot)) {
                candidate.put(slot, new EquippedBag(slot, take(pool, requested), List.of()));
            }
        }
        return List.copyOf(candidate.values());
    }

    /**
     * Take an exact available item from the detached equipment proposal.
     * @param pool available movable items
     * @param id intended equipment piece
     * @return removed piece ready for an equipment slot
     */
    private static ItemPiece take(Map<UUID, ItemPiece> pool, UUID id) {
        ItemPiece piece = pool.remove(id);
        if (piece == null) {
            throw new IllegalArgumentException("Equipment set piece is unavailable");
        }
        return piece;
    }

    /**
     * Complete staged ground intake and its receipt identity.
     * @param possessions complete resulting carried inventory
     * @param affected surviving incoming ID or the first affected target after full absorption
     */
    public record Intake(Possessions possessions, UUID affected) { }

    /**
     * Move one carried piece to its hand or clothing slots, returning incompatible equipment to carried inventory as a unit.
     * @param id carried piece to equip
     * @return staged equipment and inventory
     * @throws IllegalArgumentException if the piece is absent, incompatible or its swap would exceed capacity
     */
    public Possessions equip(UUID id) {
        return equip(id, ignored -> 0);
    }

    /**
     * Stage ordinary equipment using the same wearer-specific slot choice as private comparison.
     * @param id carried piece to equip
     * @param level current usable value of each competing equipped item
     * @return staged new inventory and equipment slots
     * @throws IllegalArgumentException if the piece or its resulting destination is unavailable
     */
    public Possessions equip(UUID id, ToIntFunction<ItemPiece> level) {
        ItemPiece piece = requirePiece(carried, id);
        var chosen = equipmentChoice(piece, level).orElseThrow(() -> new IllegalArgumentException("No equipment slot"));
        return equip(piece, chosen);
    }

    /**
     * Stage one exact private comparison alternative using the normal ownership and slot limits.
     * @param piece candidate being compared, possibly from outside carried inventory
     * @param choice actual choice from the current assignments
     * @return complete prospective equipment and carried inventory
     * @throws IllegalArgumentException if the assignment or carrying state is invalid
     */
    public Possessions equip(ItemPiece piece, EquipmentChoice choice) {
        if (!equipmentChoices(piece).contains(choice)) {
            throw new IllegalArgumentException("Equipment slots changed");
        }
        var displaced = choice.displaced();
        var nextCarried = new ArrayList<>(carried);
        nextCarried.removeIf(item -> item.pieceId().equals(piece.pieceId()));
        nextCarried.addAll(displaced);
        var nextEquipped = new ArrayList<>(equipped);
        nextEquipped.removeAll(displaced);
        if (ring(piece) && !displaced.isEmpty()) {
            nextEquipped.add(equipped.indexOf(displaced.getFirst()), piece);
        } else if (ring(piece) && rightRingOnly && choice.slots().contains("RING_LEFT")) {
            nextEquipped.add(equipped.indexOf(equippedBySlot.get("RING_RIGHT")), piece);
        } else {
            nextEquipped.add(piece);
        }
        var nextStored = new ArrayList<>(stored);
        nextStored.removeIf(item -> item.pieceId().equals(piece.pieceId()));
        var nextBags = bags.stream().map(bag -> bag.contents().stream().anyMatch(item -> item.pieceId().equals(piece.pieceId()))
                ? new EquippedBag(bag.slot(), bag.bag(), without(bag.contents(), piece.pieceId())) : bag).toList();
        boolean rightOnly = ring(piece) ? choice.slots().contains("RING_RIGHT")
                && nextEquipped.stream().filter(Possessions::ring).count() == 1 : retainsLoneRightRing(nextEquipped);
        return changed(nextCarried, nextEquipped, nextStored, nextBags, equipmentSets, rightOnly);
    }

    /**
     * Return an equipped piece to carried inventory, clearing both hands for a two-hander.
     * @param id equipped piece
     * @return staged equipment and inventory
     * @throws IllegalArgumentException if the piece is absent or would exceed carried capacity
     */
    public Possessions unequip(UUID id) {
        var nextCarried = new ArrayList<>(carried);
        nextCarried.add(requirePiece(equipped, id));
        return changed(nextCarried, without(equipped, id), stored);
    }

    /**
     * Put a carried piece into personal storage.
     * @param id carried piece
     * @return staged inventory and storage
     * @throws IllegalArgumentException if the piece is absent or storage is full
     */
    public Possessions store(UUID id) {
        var nextStored = new ArrayList<>(stored);
        nextStored.add(requirePiece(carried, id));
        return changed(without(carried, id), equipped, nextStored);
    }

    /**
     * Retrieve one storage piece after checking carry limits.
     * @param id stored piece
     * @return staged inventory and storage
     * @throws IllegalArgumentException if the piece is absent or would exceed carried capacity
     */
    public Possessions retrieve(UUID id) {
        var nextCarried = new ArrayList<>(carried);
        nextCarried.add(requirePiece(stored, id));
        return changed(nextCarried, equipped, without(stored, id));
    }

    /**
     * Read the exact carried piece before staging a ground drop.
     * @param id carried piece
     * @return piece to drop
     * @throws IllegalArgumentException if the piece is absent
     */
    public ItemPiece carriedPiece(UUID id) {
        return requirePiece(carried, id);
    }

    /**
     * Pick a compatible exact quiver stack, then a loose one, ignoring unavailable trade reservations.
     * @param template exact compatible authored ammunition ID
     * @param reserved exact pieces blocked by an active trade
     * @return the first lawful round in stable inventory order
     */
    public Optional<Ammunition> ammunition(String template, java.util.Set<UUID> reserved) {
        for (var bag : bags) {
            UUID quiver = bag.bag().pieceId();
            if (bag.bag().kind() == Kind.QUIVER && !reserved.contains(quiver)) {
                var ready = bag.contents().stream().filter(piece -> matchingRound(piece, template, reserved)).findFirst();
                if (ready.isPresent()) {
                    return ready.map(piece -> new Ammunition(piece.pieceId(), quiver));
                }
            }
        }
        return carried.stream().filter(piece -> matchingRound(piece, template, reserved)).findFirst()
                .map(piece -> new Ammunition(piece.pieceId(), null));
    }

    /**
     * Prepare the next immutable inventory with one round removed from its original location.
     * @param round stack and optional equipped quiver identity bound at order acceptance
     * @param template exact compatible ammunition template
     * @param reserved current committed trade holds
     * @return complete inventory candidate without a receipt or revision update yet
     * @throws IllegalArgumentException if the exact lawful stack or container has changed
     */
    public Possessions consumeAmmunition(Ammunition round, String template, java.util.Set<UUID> reserved) {
        if (round.quiver() == null) {
            return changed(removeRound(carried, round.stack(), template, reserved), equipped, stored);
        }
        var quiver = bag(round.quiver());
        if (quiver.bag().kind() != Kind.QUIVER || reserved.contains(round.quiver())) {
            throw new IllegalArgumentException("Original quiver is unavailable");
        }
        var contents = removeRound(quiver.contents(), round.stack(), template, reserved);
        return changeBag(quiver, contents, carried);
    }

    /**
     * Check exact authored compatibility and trade authority for one stack.
     * @param piece expected carried or quivered ammunition
     * @param template compatible template registered by the weapon
     * @param reserved current trade holds
     * @return whether the round may be selected
     */
    private static boolean matchingRound(ItemPiece piece, String template, java.util.Set<UUID> reserved) {
        return (piece.kind() == Kind.AMMUNITION || piece.kind() == Kind.MATERIAL)
                && piece.templateId().equals(template) && !reserved.contains(piece.pieceId()) && piece.quantity().signum() > 0;
    }

    /**
     * Decrement the original stack at its exact index, retiring it only when its final unit is used.
     * @param location confirmed inventory list
     * @param id exact original stack UUID
     * @param template compatible ammunition template
     * @param reserved current trade holds
     * @return detached next list
     */
    private static List<ItemPiece> removeRound(List<ItemPiece> location, UUID id, String template, java.util.Set<UUID> reserved) {
        var piece = requirePiece(location, id);
        if (!matchingRound(piece, template, reserved)) {
            throw new IllegalArgumentException("Original ammunition is unavailable");
        }
        var next = new ArrayList<>(location);
        int index = next.indexOf(piece);
        if (piece.quantity().equals(BigInteger.ONE)) {
            next.remove(index);
        } else {
            next.set(index, piece.withQuantity(id, piece.quantity().subtract(BigInteger.ONE)));
        }
        return next;
    }

    /**
     * Original source of one compatible ammunition unit.
     * @param stack exact identified stack
     * @param quiver exact equipped container, or null for regular inventory
     */
    public record Ammunition(UUID stack, UUID quiver) { }

    /**
     * Remove the selected item from carried inventory.
     * @param id carried piece
     * @return staged inventory without that item
     * @throws IllegalArgumentException if the piece is absent or bound to its owner
     */
    public Possessions drop(UUID id) {
        if (requirePiece(carried, id).starter() != null) {
            throw new IllegalArgumentException("Bound starter equipment cannot leave its owner");
        }
        return changed(without(carried, id), equipped, stored);
    }

    /**
     * Publish one new possession revision for gifts confirmed with a class selection.
     * @return same staged locations and receipts with the next revision
     */
    public Possessions confirmStarterGifts() {
        return new Possessions(carried, equipped, stored, receipts, Math.incrementExact(revision), bags, equipmentSets, rightRingOnly);
    }

    /**
     * Leave the original ID on the remainder and assign a new ID to the split portion.
     * @param id carried stack
     * @param amount positive quantity less than its current amount
     * @param newId new portion's identity
     * @return staged inventory with both portions
     * @throws IllegalArgumentException if the stack or amount is invalid or there is no free slot
     */
    public Possessions split(UUID id, int amount, UUID newId) {
        ItemPiece source = requirePiece(carried, id);
        var quantity = BigInteger.valueOf(amount);
        var next = new ArrayList<>(carried);
        next.set(next.indexOf(source), source.withQuantity(id, source.quantity().subtract(quantity)));
        next.add(source.withQuantity(newId, quantity));
        return changed(next, equipped, stored);
    }

    /**
     * Fill the destination stack up to its maximum, preserving the target and any remaining source ID.
     * @param sourceId stack to draw from
     * @param targetId different stack to fill
     * @return staged inventory containing the merged stacks
     * @throws IllegalArgumentException if either stack is absent, incompatible or the target is full
     */
    public Possessions merge(UUID sourceId, UUID targetId) {
        ItemPiece source = requirePiece(carried, sourceId);
        ItemPiece target = requirePiece(carried, targetId);
        if (source == target || !source.stacksWith(target)) {
            throw new IllegalArgumentException("Incompatible stack merge");
        }
        BigInteger amount = target.maximum().subtract(target.quantity()).min(source.quantity());
        if (amount.signum() == 0) {
            throw new IllegalArgumentException("The destination stack is full");
        }
        var next = new ArrayList<>(carried);
        next.set(next.indexOf(target), target.withQuantity(targetId, target.quantity().add(amount)));
        if (source.quantity().equals(amount)) {
            next.remove(source);
        } else {
            next.set(next.indexOf(source), source.withQuantity(sourceId, source.quantity().subtract(amount)));
        }
        return changed(next, equipped, stored);
    }

    /**
     * Stage inventory changes with the current history and revision until a decision is committed.
     * @param carried proposed carried items
     * @param equipped proposed equipped items
     * @param stored proposed stored items
     * @return validated candidate state
     */
    private Possessions changed(List<ItemPiece> carried, List<ItemPiece> equipped, List<ItemPiece> stored) {
        return changed(carried, equipped, stored, bags, equipmentSets);
    }

    /**
     * Validate slot capacity across one complete proposed inventory.
     * @param carried proposed regular pieces
     * @param equipped proposed hand slots
     * @param stored proposed contents of personal storage
     * @param bags proposed containers and contents
     * @param sets proposed named configurations
     * @return complete candidate
     */
    private Possessions changed(List<ItemPiece> carried, List<ItemPiece> equipped, List<ItemPiece> stored,
                                List<EquippedBag> bags, List<EquipmentSet> sets) {
        return changed(carried, equipped, stored, bags, sets, retainsLoneRightRing(equipped));
    }

    /**
     * Stage complete ownership with an explicit position for the sole right ring, if present.
     * @param carried proposed carried pieces
     * @param equipped proposed equipment
     * @param stored proposed stored pieces
     * @param bags proposed containers and contents
     * @param sets proposed named configurations
     * @param rightRingOnly true if the only ring is assigned to the right slot
     * @return complete checked candidate within the existing capacity limits
     */
    private Possessions changed(List<ItemPiece> carried, List<ItemPiece> equipped, List<ItemPiece> stored,
                                List<EquippedBag> bags, List<EquipmentSet> sets, boolean rightRingOnly) {
        var proposed = new Possessions(carried, equipped, stored, receipts, revision, bags, sets, rightRingOnly);
        if (carried.size() > Math.max(CARRY_SLOTS, this.carried.size())
                || stored.size() > Math.max(STORAGE_SLOTS, this.stored.size())
                || proposed.ownedEntries() > Math.max(CarryingRules.OWNED_ENTRIES, ownedEntries())) {
            throw new IllegalArgumentException("Possession capacity exceeded");
        }
        return proposed;
    }

    /**
     * Check whether changing any other equipment leaves the original ring alone in its right slot.
     * @param candidate complete newly equipped collection
     * @return whether the original right ring is the only retained ring
     */
    private boolean retainsLoneRightRing(List<ItemPiece> candidate) {
        var right = equippedBySlot.get("RING_RIGHT");
        return right != null && candidate.contains(right) && candidate.stream().filter(Possessions::ring).count() == 1;
    }

    /**
     * Resolve a piece only within the specified location.
     * @param location allowed containing list
     * @param id expected piece ID
     * @return held piece
     * @throws IllegalArgumentException if the item is absent from that location
     */
    private static ItemPiece requirePiece(List<ItemPiece> location, UUID id) {
        return location.stream().filter(item -> item.pieceId().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Piece unavailable in this inventory location: " + id));
    }

    /**
     * List the remaining pieces after moving one item.
     * @param location existing item list
     * @param id identity of the removed item
     * @return retained items in their original order
     */
    private static List<ItemPiece> without(List<ItemPiece> location, UUID id) {
        return location.stream().filter(piece -> !piece.pieceId().equals(id)).toList();
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("carried", carried.stream().map(ItemPiece::attributes).toList());
        attributes.put("equipped", equipped.stream().map(ItemPiece::attributes).toList());
        attributes.put("stored", stored.stream().map(ItemPiece::attributes).toList());
        if (rightRingOnly) {
            attributes.put("rightRingOnly", true);
        }
        if (!bags.isEmpty()) {
            attributes.put("bags", bags.stream().map(EquippedBag::attributes).toList());
        }
        if (!equipmentSets.isEmpty()) {
            attributes.put("equipmentSets", equipmentSets.stream().map(EquipmentSet::attributes).toList());
        }
        attributes.put("receipts", receipts.stream().map(PossessionReceipt::attributes).toList());
        attributes.put("revision", revision);
    }

    /** Visible equipment slots for weapons and shields. */
    public enum Hand {
        /** Dominant weapon slot. */
        MAIN,
        /** Shield or second-hand weapon slot. */
        OFF
    }

    /** Fixed apparel positions that may carry published equipment effects. */
    public enum WearSlot {
        /** Pair of boots. */
        FEET,
        /** Travel cloak. */
        BACK,
        /** Robe or breastplate. */
        CHEST,
        /** Leg armor. */
        LEGS,
        /** Helmet. */
        HEAD
    }
}
