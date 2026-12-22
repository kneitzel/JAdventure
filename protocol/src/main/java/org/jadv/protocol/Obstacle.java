package org.jadv.protocol;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Circular scenery or collision footprint.
 * @param kind scenery type
 * @param x center X
 * @param y center Y
 * @param radius footprint radius
 */
public record Obstacle(String kind,
                       @JsonProperty(required = true) double x,
                       @JsonProperty(required = true) double y,
                       double radius) {}
