package de.jadventure.business.world.trade;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.Map;

/**
 * Private character balance in the smallest currency unit.
 *
 * <p>Load the wallet at its owner-specific {@link #id()}. {@link #withBalance(long)} stages
 * a replacement balance, preserving owner identity. The trade or travel transaction
 * validates and confirms the wallet update together with the operations it paid for.</p>
 */
@Getter
@Accessors(fluent = true)
public final class Wallet extends GameObject {
    /** Available confirmed currency. */
    @ManualAttributes("balance")
    private final long balance;
    /** Optimistic store version, independent of the character's item revision. */
    @ManualAttributes("snapshotVersion")
    private final long version;

    /**
     * Construct an initial wallet before its first atomic transfer.
     * @param owner player snapshot key without its type prefix
     * @param balance initial currency in smallest units
     * @throws IllegalArgumentException if the owner key or balance is invalid
     */
    public Wallet(String owner, long balance) {
        this(owner, balance, 0);
    }

    /**
     * Restore a confirmed wallet and its atomic store version.
     * @param attributes saved owner key and balance
     * @throws IllegalArgumentException if the saved attributes are missing or invalid
     * @throws ArithmeticException if the saved balance is outside the supported range
     */
    @RestoreConstructor
    Wallet(Attributes attributes) {
        this(attributes.require("name", String.class), attributes.require("balance", BigInteger.class).longValueExact(),
                attributes.map().snapshotVersion());
    }

    /**
     * Validate the persisted owner key and amount.
     * @param owner player snapshot key
     * @param balance confirmed smallest-unit balance
     * @param version atomic snapshot version
     */
    private Wallet(String owner, long balance, long version) {
        super(owner);
        if (!owner.matches("[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?") || balance < 0 || version < 0) {
            throw new IllegalArgumentException("Invalid wallet owner or balance");
        }
        this.balance = balance;
        this.version = version;
    }

    /** @return snapshot address for the canonical owner */
    public String id() {
        return "wallet/" + name();
    }

    /**
     * Stage one new balance for one booking. Use checked arithmetic before submitting the batch.
     * @param value final nonnegative balance
     * @return detached wallet for the next snapshot version
     * @throws IllegalArgumentException if the balance is negative
     * @throws ArithmeticException if the snapshot version overflows
     */
    public Wallet withBalance(long value) {
        return new Wallet(name(), value, Math.incrementExact(version));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("balance", balance);
        if (version > 0) {
            attributes.put(AttributeMap.SNAPSHOT_VERSION, version);
        }
    }
}
