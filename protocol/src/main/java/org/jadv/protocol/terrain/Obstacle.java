package org.jadv.protocol.terrain;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Circular scenery or collision footprint.
 * @param kind scenery type
 * @param x center X
 * @param y center Y
 * @param radius footprint radius
 * @param collides explicit movement rule, absent for legacy objects
 * @param blocksVision explicit optical rule, absent for legacy objects
 */
public record Obstacle(String kind,
                       @JsonProperty(required = true) double x,
                       @JsonProperty(required = true) double y,
                       double radius,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Boolean collides,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Boolean blocksVision) {
    /**
     * @param kind legacy scenery type
     * @param x centre X
     * @param y centre Y
     * @param radius footprint radius
     */
    public Obstacle(String kind, double x, double y, double radius) {
        this(kind, x, y, radius, null, null);
    }

    /** @return whether the footprint blocks movement */
    public boolean solid() { return collides == null || collides; }

    /** @return whether the footprint blocks line of sight */
    public boolean opaque() {
        return blocksVision == null ? "rock".equals(kind) || "pine".equals(kind) : blocksVision;
    }

    /** @return the original authored preset represented by this footprint, if any */
    public Scenery scenery() { return collides != null && kind != null ? Scenery.byKind(kind) : null; }
}
