package org.jadv.server.cluster;

import java.io.IOException;
import java.util.UUID;

/** One admission contract, invoked directly or over the separate authenticated listener. */
@FunctionalInterface
public interface Placement {
    /** One temporary seat. No account credentials or permission to play travel with a reservation.
     * @param operation stable retry key
     * @param until absolute UTC deadline in milliseconds
     * @param sender current caller
     * @param target expected activation and owner number */
    record Request(UUID operation,long until,Registry.Owner sender,Registry.Owner target) {}

    /** Reserve capacity once for a current assignment.
     * @param request bounded command
     * @return true for a reservation, false on capacity refusal
     * @throws IOException if the address must be resolved again or the result is unknown */
    boolean reserve(Request request) throws IOException;
}
