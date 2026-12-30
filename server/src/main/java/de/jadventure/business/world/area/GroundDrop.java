package de.jadventure.business.world.area;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Durable loose piece at a position in an area.
 *
 * <p>A loose piece retains the identity of the {@link ItemPiece} originally placed there.
 * A timed voluntary drop is initially reserved for its owner, later available to everyone and
 * finally expired. Check {@link #available(String, Instant)} for a particular observer at the
 * operation time. Older untimed drops remain public until removed.</p>
 */
@Getter
@Accessors(fluent = true)
public final class GroundDrop extends GameObject {
    /** Canonical admitted player identity, independent of the snapshot's address spelling. */
    private static final Pattern PLAYER = Pattern.compile("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?");
    /** Initial exclusive retrieval period. */
    private static final Duration EXCLUSIVE = Duration.ofSeconds(30);
    /** Total lifetime from confirmed voluntary placement. */
    private static final Duration LIFETIME = Duration.ofMinutes(15);
    /** Cell at which the owner put the piece down. */
    @ManualAttributes("cell")
    private final Cell cell;
    /** Same piece and identity the player previously carried. */
    @StoredAttribute("piece")
    private final ItemPiece piece;
    /** Original owner for a voluntary, timed drop. Old free placements have no owner. */
    @ManualAttributes("owner")
    private final String owner;
    /** Exact instant at which the voluntary drop becomes visible and collectible by anyone. */
    @ManualAttributes("publicAt")
    private final Instant publicAt;
    /** Exact terminal deadline, independent of server uptime. */
    @ManualAttributes("expiresAt")
    private final Instant expiresAt;

    /**
     * Place an existing piece on the ground.
     * @param cell accepted ground position
     * @param piece former carried item
     */
    GroundDrop(Cell cell, ItemPiece piece) {
        this(cell, piece, "", null, null);
    }

    /**
     * Record a confirmed voluntary placement with both real-time boundaries.
     * @param cell accepted ground position
     * @param piece former carried item
     * @param owner same canonical identity as the dropping visit
     * @param now authoritative decision time
     */
    GroundDrop(Cell cell, ItemPiece piece, String owner, Instant now) {
        this(cell, piece, owner, now.plus(EXCLUSIVE), now.plus(LIFETIME));
    }

    /**
     * Reconstitute either a public legacy placement or both timed boundaries of a voluntary one.
     * @param cell walkable position
     * @param piece exact loose item
     * @param owner canonical original owner or empty for a public placement
     * @param publicAt exact end of exclusive access, null for a public placement
     * @param expiresAt exact lifetime end, null for a persistent placement
     */
    private GroundDrop(Cell cell, ItemPiece piece, String owner, Instant publicAt, Instant expiresAt) {
        super(piece.pieceId().toString());
        this.cell = Objects.requireNonNull(cell, "drop cell");
        this.piece = piece;
        this.owner = Objects.requireNonNull(owner, "drop owner");
        this.publicAt = publicAt;
        this.expiresAt = expiresAt;
        if (owner.isEmpty() ? publicAt != null || expiresAt != null : !PLAYER.matcher(owner).matches()
                || publicAt == null || expiresAt == null
                || !expiresAt.equals(publicAt.plus(LIFETIME.minus(EXCLUSIVE)))) {
            throw new IllegalArgumentException("Invalid timed ground placement");
        }
    }

    /**
     * Restore a loose piece and its location.
     * @param attributes saved ground drop
     * @param piece saved piece value
     * @throws IllegalArgumentException if the saved location or identity is invalid
     * @throws ArithmeticException if a coordinate exceeds the integer range
     */
    @RestoreConstructor
    GroundDrop(Attributes attributes, ItemPiece piece) {
        this(Cell.read(attributes.require("cell", AttributeMap.class)), piece, attributes.valueOr("owner",
                String.class, ""), time(attributes, "publicAt"), time(attributes, "expiresAt"));
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Ground drop ID does not match its piece");
        }
    }

    /**
     * Restore an optional controlled UTC deadline.
     * @param attributes saved ground drop
     * @param key exact stored field
     * @return saved time or null for a legacy placement
     */
    private static Instant time(Attributes attributes, String key) {
        return attributes.map().values().containsKey(key) ? Instant.parse(attributes.require(key, String.class)) : null;
    }

    /**
     * Determine whether a voluntary drop's absolute lifetime has ended.
     * @param now authoritative clock
     * @return whether the item is permanently no longer collectible
     */
    public boolean expired(Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    /**
     * Check both the owner-protection boundary and permanent disappearance.
     * @param viewer exact authorized player key, or empty for public access
     * @param now authoritative clock
     * @return whether the drop can be released or collected
     */
    public boolean available(String viewer, Instant now) {
        return !expired(now) && (publicAt == null || !now.isBefore(publicAt) || owner.equals(viewer));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(java.util.Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("cell", cell.attributes());
        if (publicAt != null) {
            attributes.put("owner", owner);
            attributes.put("publicAt", publicAt.toString());
            attributes.put("expiresAt", expiresAt.toString());
        }
    }
}
