package org.jadv.protocol;

/** Server envelope containing exactly one payload.
 * @param welcome initial data
 * @param frame per-player state
 * @param error terminal error
 */
public record Message(Welcome welcome,
                      Frame frame,
                      String error) {}
