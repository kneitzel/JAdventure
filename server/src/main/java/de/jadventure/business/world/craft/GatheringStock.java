package de.jadventure.business.world.craft;

import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.Map;

/**
 * Persist the finite confirmed remainder of one shared gathering site.
 *
 * <p>Prepare a reduced value with {@link #take()}; the workshop commits it
 * together with the private receipt, exact tool wear and the awarded
 * possession. Visit, area and definition changes do not refill this stock.
 * The snapshot version lets the storage adapter reject a stale booking.</p>
 */
@Getter
@Accessors(fluent = true)
public final class GatheringStock extends GameObject {
    /** Confirmed remaining units visible to eligible visitors. */
    @ManualAttributes("remaining")
    private final int remaining;
    /** Compare-and-set persistence version. */
    @ManualAttributes("snapshotVersion")
    private final long version;

    /**
     * Begin a new site's stock before any gathering has been booked.
     * @param site checked original source definition
     */
    public GatheringStock(GatheringSite site) {
        this(site.name(), site.initialStock(), 0);
    }

    /**
     * Restore previously confirmed units independently of the current definition's initial count.
     * @param attributes exact saved site remainder
     */
    @RestoreConstructor
    GatheringStock(Attributes attributes) {
        this(attributes.require("name", String.class), attributes.require("remaining", BigInteger.class).intValueExact(),
                attributes.map().snapshotVersion());
    }

    /**
     * Bind the calculated remainder to the original source address.
     * @param site canonical site key
     * @param remaining number of unspent units
     * @param version current persistence version
     * @throws IllegalArgumentException if stock or version is invalid
     */
    private GatheringStock(String site, int remaining, long version) {
        super(CraftRecipe.key(site));
        if (remaining < 0 || remaining > GatheringSite.MAX_STOCK || version < 0) {
            throw new IllegalArgumentException("Invalid gathering stock");
        }
        this.remaining = remaining;
        this.version = version;
    }

    /**
     * Resolve the independent shared stock address for the authoring key.
     * @param site canonical gathering definition key
     * @return ordinary storage address
     */
    public static String address(String site) {
        return "gathering-stock/" + CraftRecipe.key(site);
    }

    /** @return storage address of this site's confirmed stock */
    public String address() {
        return address(name());
    }

    /**
     * Stage one spent unit without changing the existing stock.
     * @return checked next stock image
     * @throws IllegalArgumentException if the shared source is exhausted
     */
    public GatheringStock take() {
        if (remaining == 0) {
            throw new IllegalArgumentException("WORK_SOURCE_EMPTY");
        }
        return new GatheringStock(name(), remaining - 1, Math.incrementExact(version));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("remaining", remaining);
        attributes.put(AttributeMap.SNAPSHOT_VERSION, version);
    }
}
