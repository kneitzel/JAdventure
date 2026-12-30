package de.jadventure.business.world.item;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.player.EquippedBag;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Durable confirmation of one submitted possession order for the owning player.
 *
 * <p>Each receipt retains the original {@link Order}, its decided result and the affected piece ID
 * where applicable. Replay checks can distinguish a retry of the same command from a conflicting one
 * using the same order ID. The stored revision identifies the confirmed ownership result.</p>
 */
@Getter
@Accessors(fluent = true)
public final class PossessionReceipt extends GameObject {
    /** Complete original request used to check a replay. */
    @ManualAttributes({"action", "amount", "bagSlot", "expectedRevision", "groundHandle", "piece", "setName", "target"})
    private final Order order;
    /** Result that was committed for this request. */
    @ManualAttributes({"confirmed", "result"})
    private final Result result;
    /** Piece affected or produced by the order, absent for rejected actions. */
    @ManualAttributes("affectedPiece")
    private final UUID affectedPiece;
    /** Confirmed possession revision following the order. */
    @ManualAttributes("revision")
    private final long revision;
    /** Authoritative server time of the decision. */
    @ManualAttributes("decidedAt")
    private final Instant decidedAt;

    /**
     * Create the result that will be written with the post-order state.
     * @param order submitted request
     * @param result decision on the request
     * @param affectedPiece piece affected by a success, otherwise null
     * @param revision resulting confirmed possession revision
     * @param decidedAt authoritative server time
     * @throws IllegalArgumentException if the revision or result is inconsistent
     */
    public PossessionReceipt(Order order, Result result, UUID affectedPiece, long revision, Instant decidedAt) {
        super(order.id().toString());
        if (revision < 0 || (affectedPiece != null) != (result == Result.APPLIED && !order.action().equipmentSet())) {
            throw new IllegalArgumentException("Invalid possession receipt");
        }
        this.order = order;
        this.result = Objects.requireNonNull(result, "result");
        this.affectedPiece = affectedPiece;
        this.revision = revision;
        this.decidedAt = Objects.requireNonNull(decidedAt, "decision time");
    }

    /**
     * Restore a confirmation embedded in the player snapshot.
     * @param attributes saved order and result
     * @throws IllegalArgumentException if the saved order, revision or result is inconsistent
     * @throws ArithmeticException if the saved amount or revision is outside its numeric range
     * @throws java.time.format.DateTimeParseException if the decision time is invalid
     */
    @RestoreConstructor
    PossessionReceipt(Attributes attributes) {
        this(new Order(UUID.fromString(attributes.require("name", String.class)),
                        Action.valueOf(attributes.require("action", String.class)), readId(attributes, "piece"),
                        readId(attributes, "target"), attributes.valueOr("amount", BigInteger.class, BigInteger.ZERO).intValueExact(),
                        attributes.valueOr("groundHandle", String.class, ""),
                        readRevision(attributes), attributes.valueOr("setName", String.class, ""),
                        readSlot(attributes), attributes.valueOr("confirmed", Boolean.class, false)),
                Result.valueOf(attributes.require("result", String.class)), readId(attributes, "affectedPiece"),
                attributes.require("revision", BigInteger.class).longValueExact(),
                Instant.parse(attributes.require("decidedAt", String.class)));
    }

    /**
     * Read an optional UUID from the receipt.
     * @param attributes receipt attributes
     * @param name stored attribute name
     * @return UUID or null when absent
     * @throws IllegalArgumentException if the saved identity is not a UUID
     */
    private static UUID readId(Attributes attributes, String name) {
        String value = attributes.valueOr(name, String.class, "");
        return value.isEmpty() ? null : UUID.fromString(value);
    }

    /**
     * Read the optional inventory revision on which the operation was based.
     * @param attributes receipt attributes
     * @return exact prior inventory revision or null for a legacy request
     */
    private static Long readRevision(Attributes attributes) {
        return attributes.map().values().containsKey("expectedRevision")
                ? attributes.require("expectedRevision", BigInteger.class).longValueExact() : null;
    }

    /**
     * Restore the requested equipped container slot if present.
     * @param attributes receipt attributes
     * @return exact slot or null for other orders
     */
    private static EquippedBag.Slot readSlot(Attributes attributes) {
        return attributes.map().values().containsKey("bagSlot")
                ? EquippedBag.Slot.valueOf(attributes.require("bagSlot", String.class)) : null;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("action", order.action().name());
        if (order.pieceId() != null) {
            attributes.put("piece", order.pieceId().toString());
        }
        if (order.target() != null) {
            attributes.put("target", order.target().toString());
        }
        if (order.amount() != 0) {
            attributes.put("amount", order.amount());
        }
        if (!order.groundHandle().isEmpty()) {
            attributes.put("groundHandle", order.groundHandle());
        }
        if (order.expectedRevision() != null) {
            attributes.put("expectedRevision", order.expectedRevision());
        }
        if (!order.setName().isEmpty()) {
            attributes.put("setName", order.setName());
        }
        if (order.bagSlot() != null) {
            attributes.put("bagSlot", order.bagSlot().name());
        }
        if (order.confirmed()) {
            attributes.put("confirmed", true);
        }
        attributes.put("result", result.name());
        if (affectedPiece != null) {
            attributes.put("affectedPiece", affectedPiece.toString());
        }
        attributes.put("revision", revision);
        attributes.put("decidedAt", decidedAt.toString());
    }

    /** Supported actions in the confirmed possession workflow. */
    public enum Action {
        /** Take a reachable ground piece. */
        PICKUP,
        /** Put a carried piece down at the current position. */
        DROP,
        /** Move an item into its compatible hand slots. */
        EQUIP,
        /** Return the selected equipped item to carried inventory. */
        UNEQUIP,
        /** Put an item into the player's personal storage. */
        STORE,
        /** Bring an item out of the player's personal storage. */
        RETRIEVE,
        /** Split a quantity off a carried stack. */
        SPLIT,
        /** Fill another carried stack using the selected source stack. */
        MERGE,
        /** Take the original piece from a confirmed personal claim. */
        CLAIM,
        /** Install a carried container in the given bag position. */
        EQUIP_BAG,
        /** Return the selected empty equipped container to regular inventory. */
        UNEQUIP_BAG,
        /** Move a regular piece into a selected equipped container. */
        PACK,
        /** Move a contained piece into regular inventory. */
        UNPACK,
        /** Store the named outfit currently confirmed at an authorized contact. */
        SAVE_SET,
        /** Apply the named outfit as one change. */
        APPLY_SET,
        /** Permanently remove a carried item after explicit confirmation. */
        DESTROY,
        /** Consume the original stack on a confirmed combat release. */
        FIRE_AMMUNITION;

        /** @return whether the order specifies a named outfit rather than a particular piece */
        public boolean equipmentSet() {
            return this == SAVE_SET || this == APPLY_SET;
        }

        /** @return whether the order has new revision-bound parameters */
        public boolean requiresRevision() {
            return switch (this) {
                case DROP, EQUIP_BAG, UNEQUIP_BAG, PACK, UNPACK, SAVE_SET, APPLY_SET, DESTROY -> true;
                default -> false;
            };
        }

        /** @return whether this action requires explicit acceptance of loss */
        public boolean requiresConfirmation() {
            return this == DROP || this == DESTROY;
        }
    }

    /** Decision recorded for an order that reached an active visit. */
    public enum Result {
        /** Change was applied and committed. */
        APPLIED,
        /** The expected piece was absent from the area. */
        UNAVAILABLE,
        /** The ground cell was outside pickup reach or inaccessible. */
        OUT_OF_REACH,
        /** The requested change violated the inventory, ground or equipment rules. */
        REJECTED,
        /** The order referred to an earlier inventory state. */
        STALE
    }

    /**
     * Order parameters stable across retries and subsequent admissions by the same player.
     * @param id requester-assigned command UUID
     * @param action desired change
     * @param pieceId piece being moved or split, absent for a named outfit
     * @param target merge destination, equipped container, or exact quiver for a confirmed shot
     * @param amount amount split off or zero for other actions
     * @param groundHandle exact original observation handle for a private pickup, otherwise empty
     * @param expectedRevision exact inventory state used by the requester, or null for a legacy operation
     * @param setName exact outfit name, or empty for a normal piece movement
     * @param bagSlot requested equipment position for a carried container
     * @param confirmed explicit loss confirmation for voluntary drop or destruction
     */
    public record Order(UUID id, Action action, UUID pieceId, UUID target, int amount, String groundHandle,
                        Long expectedRevision, String setName, EquippedBag.Slot bagSlot, boolean confirmed) {
        /**
         * Check that the argument shape matches the action before any lookup or mutation.
         * @throws IllegalArgumentException if the amount, merge target or pickup handle is incompatible with the action
         */
        public Order {
            Objects.requireNonNull(id, "order ID");
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(groundHandle, "ground handle");
            Objects.requireNonNull(setName, "equipment set name");
            if (!groundHandle.isEmpty() && (action != Action.PICKUP
                    || !groundHandle.matches("view-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))) {
                throw new IllegalArgumentException("Invalid private pickup handle");
            }
            boolean requiredTarget = action == Action.MERGE || action == Action.PACK || action == Action.UNPACK;
            if (action != Action.FIRE_AMMUNITION && (target != null) != requiredTarget
                    || (action == Action.SPLIT ? amount <= 0 : amount != 0)
                    || (action.equipmentSet() ? pieceId != null || setName.isBlank() || setName.length() > 32
                            : pieceId == null || !setName.isEmpty())
                    || (bagSlot != null) != (action == Action.EQUIP_BAG)
                    || (expectedRevision != null && expectedRevision < 0)
                    || (confirmed && !action.requiresConfirmation())) {
                throw new IllegalArgumentException("Invalid possession order parameters");
            }
        }

        /**
         * Construct the established request form with an optional ground alias.
         * @param id requester-assigned command UUID
         * @param action desired change
         * @param pieceId piece being moved
         * @param target destination of a merge
         * @param amount quantity to split
         * @param groundHandle authorized observation alias
         */
        public Order(UUID id, Action action, UUID pieceId, UUID target, int amount, String groundHandle) {
            this(id, action, pieceId, target, amount, groundHandle, null, "", null, false);
        }

        /**
         * Create an ordinary order with its existing item parameters.
         * @param id requester-assigned command UUID
         * @param action desired change
         * @param pieceId piece being moved
         * @param target destination of a merge
         * @param amount amount of a split
         */
        public Order(UUID id, Action action, UUID pieceId, UUID target, int amount) {
            this(id, action, pieceId, target, amount, "");
        }

        /**
         * Create an order that requires only a piece ID.
         * @param id requester-assigned command UUID
         * @param action desired change
         * @param pieceId piece being moved
         */
        public Order(UUID id, Action action, UUID pieceId) {
            this(id, action, pieceId, null, 0);
        }
    }
}
