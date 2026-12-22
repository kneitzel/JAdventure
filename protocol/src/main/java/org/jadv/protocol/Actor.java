package org.jadv.protocol;

import java.util.Set;

/** The public state of one visible character.
 * @param name character name
 * @param x world X
 * @param y world depth
 * @param heading degrees clockwise from negative Y toward positive X
 * @param action current animation
 * @param elapsed seconds into this action
 * @param equipped visible item IDs
 * @param target destination or null
 */
public record Actor(String name,
                    double x,
                    double y,
                    double heading,
                    String action,
                    double elapsed,
                    Set<String> equipped,
                    Point target) {}
