package de.jadventure.business.world.area;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A stable zone or instance address, independent of any loaded area.
 *
 * <p>The type prefix distinguishes a canonical public address such as {@code zone:meadow} from an
 * individual {@code instance:} address. Use {@link #zoneMapId()} when public routing needs the
 * corresponding map address. Resolving or loading the area is a separate operation.</p>
 *
 * @param value canonical address, including its type prefix
 */
public record AreaId(String value) {
    /** A zone uses the key of its map. */
    private static final Pattern ZONE = Pattern.compile("zone:[a-z0-9][a-z0-9_-]*");
    /** An instance uses the canonical lowercase representation of its UUID. */
    private static final Pattern INSTANCE =
            Pattern.compile("instance:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /**
     * Validate the address before it can be stored in a player location.
     * @throws IllegalArgumentException if it is not a canonical zone or instance address
     */
    public AreaId {
        Objects.requireNonNull(value, "area ID");
        if (!ZONE.matcher(value).matches() && !INSTANCE.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid area ID: " + value);
        }
    }

    /**
     * Obtain the map address from which this zone can be opened.
     * @return the map address for a zone or empty for an instance
     */
    public Optional<String> zoneMapId() {
        return value.startsWith("zone:") ? Optional.of("map:" + value.substring("zone:".length())) : Optional.empty();
    }
}
