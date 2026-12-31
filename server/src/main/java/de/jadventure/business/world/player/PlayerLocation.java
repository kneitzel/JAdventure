package de.jadventure.business.world.player;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.model.world.AttributeMap;

import java.util.Map;
import java.util.Objects;

/**
 * Persistable location of a player in a zone or instance.
 *
 * <p>Store this value when the server has confirmed the character's position. The
 * {@link AreaId} identifies a public zone or an exact private instance, and the cell is
 * interpreted in that area's map. Resolving an area and admitting a visit are separate
 * application operations.</p>
 *
 * @param areaId destination address
 * @param cell zero-based position in the area
 */
public record PlayerLocation(AreaId areaId, Cell cell) {
    /** Require the address and both coordinates of the location. */
    public PlayerLocation {
        Objects.requireNonNull(areaId, "area ID");
        Objects.requireNonNull(cell, "cell");
    }

    /**
     * Decode the embedded player attribute without loading the area.
     * @param attributes saved address and coordinates
     * @return decoded location
     * @throws IllegalArgumentException if the saved address or coordinate types are invalid
     * @throws ArithmeticException if a coordinate exceeds the integer range
     */
    public static PlayerLocation read(AttributeMap attributes) {
        return new PlayerLocation(new AreaId(attributes.require("area", String.class)),
                Cell.read(attributes));
    }

    /**
     * Encode the address and coordinates as an embedded player attribute.
     * @return serialized location
     */
    public AttributeMap attributes() {
        return new AttributeMap(Map.of("area", areaId.value(), "x", cell.x(), "y", cell.y()));
    }
}
