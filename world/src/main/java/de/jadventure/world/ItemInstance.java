package de.jadventure.world;

import org.jadv.protocol.Game;
import org.jadv.protocol.Point;

import java.util.UUID;

/**
 * A single piece in exactly one location. Only a loose offer references its spawn.
 * @param id server-generated UUID
 * @param typeId catalog key
 * @param position ground position, null for an owned piece
 * @param spawnId optional source of the current offer
 * @param owner controlling profile, null on the ground
 * @param equipped true for a worn piece
 */
public record ItemInstance(String id, String typeId, Point position, String spawnId,
                           String owner, boolean equipped) {

    /** Verify location and identity even when restoring from disk. */
    public ItemInstance {
        if (!UUID.fromString(id).toString().equals(id) || !Game.ITEM_TYPES.containsKey(typeId)
                || (owner == null) == (position == null) || (owner == null && equipped)
                || (owner != null && spawnId != null)) {
            throw new IllegalArgumentException("Ungültiges Exemplar");
        }
        if (position != null) validate(typeId, position);
    }

    /** Validates a loose item's type and point, independent of temporary actor positions.
     * @param typeId catalog key
     * @param point proposed position
     */
    static void validate(String typeId, Point point) {
        if (typeId == null || !Game.ITEM_TYPES.containsKey(typeId) || point == null
                || !Double.isFinite(point.x()) || !Double.isFinite(point.y())) {
            throw new IllegalArgumentException("Ungültiger Gegenstand oder Fundort");
        }
    }

    /** Allocates an independent piece.
     * @param typeId catalog key
     * @param point ground position
     * @param spawnId site key or null for a free placement
     * @return new piece
     */
    static ItemInstance create(String typeId, Point point, String spawnId) {
        return new ItemInstance(UUID.randomUUID().toString(), typeId, point, spawnId, null, false);
    }

    /** Preserves identity when changing ownership or equipment.
     * @param profile owner
     * @param worn equipment flag
     * @return proposed held state
     */
    ItemInstance held(String profile, boolean worn) {
        return new ItemInstance(id, typeId, null, null, profile, worn);
    }
}
