package org.jadv.protocol.message;

/** An intention from the controlling connection.
 * @param op action name
 * @param requestId unique operation ID
 * @param item instance UUID for equipment or collection, decimal view reference for directed attacks
 * @param x move destination X
 * @param y move destination Y
 */
public record Command(String op,
                      String requestId,
                      String item,
                      double x,
                      double y) {}
