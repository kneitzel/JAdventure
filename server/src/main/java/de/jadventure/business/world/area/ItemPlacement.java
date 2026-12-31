package de.jadventure.business.world.area;

import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Preset starting ground location and refill settings in a map definition.
 *
 * <p>The placement ID identifies a site across loads. The template supplies the piece's initial attributes.
 * Each area owns a separate {@link FindSite} that records removal and refilling independently of other
 * loads of the same map.</p>
 *
 * @param id stable placement ID within the map
 * @param position initial ground cell
 * @param templateId stored item template address
 * @param refillSeconds delay after a successful removal in seconds
 */
public record ItemPlacement(String id, Map.Cell position, String templateId, int refillSeconds) {
    /** Authored placement identifiers are lower-case keys. */
    private static final Pattern KEY = Pattern.compile("[a-z0-9][a-z0-9_-]*");

    /**
     * Require a position, valid identifiers and a positive refill delay.
     * @throws IllegalArgumentException if the placement, template address or delay is invalid
     */
    public ItemPlacement {
        Objects.requireNonNull(position, "item placement position");
        requireId(id);
        if (refillSeconds < 1) {
            throw new IllegalArgumentException("Invalid refill delay for " + id);
        }
        ItemTemplate.requireId(templateId);
    }

    /**
     * Check the shared placement and site key format.
     * @param id authored placement ID
     * @throws IllegalArgumentException if the syntax is invalid
     */
    static void requireId(String id) {
        if (!KEY.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid item placement ID: " + id);
        }
    }

    /**
     * Read a placement from its map definition.
     * @param attributes saved placement definition
     * @return placement with its authored settings
     * @throws IllegalArgumentException if the saved fields or definition are invalid
     * @throws ArithmeticException if a numeric field exceeds the integer range
     */
    static ItemPlacement read(AttributeMap attributes) {
        return new ItemPlacement(attributes.require("id", String.class),
                Map.Cell.read(attributes.require("position", AttributeMap.class)),
                attributes.require("template", String.class),
                attributes.require("refillSeconds", BigInteger.class).intValueExact());
    }

    /**
     * Write the settings without the state of any loaded area.
     * @return placement attributes
     */
    AttributeMap attributes() {
        return new AttributeMap(java.util.Map.of("id", id, "position", position.attributes(),
                "template", templateId, "refillSeconds", refillSeconds));
    }
}
