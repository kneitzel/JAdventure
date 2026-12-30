package de.jadventure.business.world.trade;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Durable outcome of an exact confirmed merchant cart or direct swap.
 *
 * <p>{@link #address(UUID)} resolves a previously committed order even when its proposal is no
 * longer active. The receipt contains the exact booked amounts and transferred pieces.
 * Call {@link #forOwner(String)} with the authenticated participant to project just that
 * owner's account of the operation.</p>
 */
@Getter
@Accessors(fluent = true)
public final class TradeReceipt extends GameObject {
    /** Server-issued quote or swap identity. */
    @StoredAttribute("proposal")
    private final UUID proposal;
    /** Exact accepted swap revision, zero for an immutable market quote. */
    @StoredAttribute("revision")
    private final long revision;
    /** Account character that confirmed the order. */
    @StoredAttribute("requester")
    private final String requester;
    /** Authoritative transaction time. */
    @StoredAttribute("at")
    private final Instant at;
    /** Private change visible to the first recipient. */
    @ManualAttributes("first")
    private final Statement first;
    /** Private change visible to the other recipient for a swap. */
    @ManualAttributes("second")
    private final Optional<Statement> second;

    /**
     * Record an exact committed order and its private result for each side.
     * @param order requester-assigned retry identity
     * @param proposal issued quote or swap ID
     * @param revision exact accepted revision
     * @param requester character that authorized the commit
     * @param at decision time
     * @param first private first result
     * @param second private second result for a swap
     * @throws IllegalArgumentException if the revision or participant identity is invalid
     */
    public TradeReceipt(UUID order, UUID proposal, long revision, String requester, Instant at,
                        Statement first, Optional<Statement> second) {
        super(order.toString());
        this.proposal = java.util.Objects.requireNonNull(proposal);
        this.revision = revision;
        this.requester = requester;
        this.at = java.util.Objects.requireNonNull(at);
        this.first = java.util.Objects.requireNonNull(first);
        this.second = java.util.Objects.requireNonNull(second);
        if (revision < 0 || (revision == 0) != second.isEmpty()
                || !first.owner().equals(requester) && second.filter(result -> result.owner().equals(requester)).isEmpty()
                || second.filter(result -> result.owner().equals(first.owner())).isPresent()) {
            throw new IllegalArgumentException("Invalid trade receipt participants or revision");
        }
    }

    /**
     * Restore the original order and private results verbatim.
     * @param attributes saved receipt
     * @param proposal saved proposal value
     * @param revision saved revision value
     * @param requester saved requester value
     * @param at saved at value
     * @throws IllegalArgumentException if the saved order or result is invalid
     * @throws ArithmeticException if a saved revision or amount is out of range
     * @throws DateTimeParseException if the saved decision time is invalid
     */
    @RestoreConstructor
    TradeReceipt(Attributes attributes, UUID proposal, long revision, String requester, Instant at) {
        this(UUID.fromString(attributes.require("name", String.class)), proposal, revision, requester, at,
                Statement.read(attributes.require("first", AttributeMap.class)),
                Optional.ofNullable(attributes.valueOr("second", AttributeMap.class, null)).map(Statement::read));
    }

    /** @return original caller order ID */
    public UUID order() {
        return UUID.fromString(name());
    }

    /** @return standalone receipt address */
    public String id() {
        return address(order());
    }

    /**
     * Address a previously confirmed order without the proposal or counterparty.
     * @param order order known to a participant
     * @return receipt address requiring separate ownership verification
     */
    public static String address(UUID order) {
        return "trade-receipt/" + order;
    }

    /**
     * Return the exact private outcome for one participant.
     * @param owner currently authorized character
     * @return original private statement if this character was involved
     */
    public Optional<Statement> forOwner(String owner) {
        return first.owner().equals(owner) ? Optional.of(first) : second.filter(result -> result.owner().equals(owner));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("first", first.attributes());
        second.ifPresent(result -> attributes.put("second", result.attributes()));
    }

    /**
     * One private result for the participant's receipt.
     * @param owner canonical player address
     * @param pieces exact piece transfers
     * @param balance resulting private balance
     * @param paid smallest currency units paid
     * @param received smallest currency units received
     */
    public record Statement(String owner, List<Line> pieces, long balance, long paid, long received) {
        /** Freeze the transferred item identities and amounts. */
        public Statement {
            pieces = List.copyOf(pieces);
            if (owner.isBlank() || balance < 0 || paid < 0 || received < 0) {
                throw new IllegalArgumentException("Invalid trade statement");
            }
        }

        /**
         * Reconstruct the original authorized outcome.
         * @param row saved participant attributes
         * @return saved result
         */
        private static Statement read(AttributeMap row) {
            return new Statement(row.require("owner", String.class),
                    row.requireList("pieces", AttributeMap.class).stream().map(Line::read).toList(),
                    row.require("balance", BigInteger.class).longValueExact(),
                    row.require("paid", BigInteger.class).longValueExact(), row.require("received", BigInteger.class).longValueExact());
        }

        /** @return durable attributes of the participant outcome */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("owner", owner, "pieces", pieces.stream().map(Line::attributes).toList(),
                    "balance", balance, "paid", paid, "received", received));
        }
    }

    /**
     * A displayed individual piece or whole stack, with exact identity and transfer direction.
     * @param item exact UUID
     * @param label visible item name
     * @param units whole stack quantity
     * @param direction kind of transfer
     * @param price whole-piece price in smallest currency units
     */
    public record Line(UUID item, String label, BigInteger units, Direction direction, long price) {
        /** Validate quantity and metadata. */
        public Line {
            if (item == null || label.isBlank() || units == null || units.signum() <= 0 || direction == null || price < 0) {
                throw new IllegalArgumentException("Invalid transfer line");
            }
        }

        /**
         * Restore a confirmed item entry.
         * @param row saved line
         * @return original transfer entry
         */
        private static Line read(AttributeMap row) {
            return new Line(UUID.fromString(row.require("item", String.class)), row.require("label", String.class),
                    row.require("units", BigInteger.class), Direction.valueOf(row.require("direction", String.class)),
                    row.require("price", BigInteger.class).longValueExact());
        }

        /** @return saved attributes for a single transferred item */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("item", item.toString(), "label", label, "units", units,
                    "direction", direction.name(), "price", price));
        }
    }

    /** Whole-piece transfer directions. */
    public enum Direction {
        /** Ordinary purchase. */
        BUY,
        /** Sale to the original merchant. */
        SELL,
        /** Return the seller's exact original piece. */
        BUYBACK,
        /** A piece given to the other side of a swap. */
        GIVE,
        /** A piece received from the other side of a swap. */
        RECEIVE
    }
}
