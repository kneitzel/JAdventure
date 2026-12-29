package org.jadv.protocol.terrain;

import com.fasterxml.jackson.annotation.JsonProperty;

/** A position in world coordinates.
 * @param x horizontal position
 * @param y depth on the ground
 */
public record Point(@JsonProperty(required = true) double x,
                    @JsonProperty(required = true) double y) {}
