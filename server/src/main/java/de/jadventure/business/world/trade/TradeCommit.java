package de.jadventure.business.world.trade;

import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;

import java.util.Objects;
import java.util.UUID;

/**
 * Write-once address of the order that committed an issued trade proposal.
 *
 * <p>{@link #address(UUID)} derives a stable lookup address from the issued proposal.
 * After payment this binding points to the exact order recorded in the corresponding
 * {@link TradeReceipt}, allowing proposal retries to find their original result.</p>
 */
public final class TradeCommit extends GameObject {
    /** Original committed order, whose receipt contains the revision and participant results. */
    @StoredAttribute("order")
    private final UUID order;

    /**
     * Bind a proposal to the order in its atomic booking batch.
     * @param proposal issued quote or swap identity
     * @param order confirmed order identity
     */
    public TradeCommit(UUID proposal, UUID order) {
        super(proposal.toString());
        this.order = Objects.requireNonNull(order);
    }

    /**
     * Restore the original binding through its validating constructor.
     * @param name saved proposal UUID
     * @param order saved order UUID
     */
    @RestoreConstructor(derivedKeys = "stackSize")
    TradeCommit(String name, UUID order) {
        this(UUID.fromString(name), order);
    }

    /** @return original committed order identity */
    public UUID order() {
        return order;
    }

    /** @return write-once address for this proposal */
    public String id() {
        return address(UUID.fromString(name()));
    }

    /**
     * Address the outcome slot for one proposal, independently of any retry order.
     * @param proposal issued quote or swap identity
     * @return persistence address of the original order binding
     */
    public static String address(UUID proposal) {
        return "trade-commit/" + proposal;
    }

}
