package org.jadv.server.cluster;

import org.jadv.server.config.ServerSettings;
import org.jadv.server.port.Transactions;

/** Unit of work bound to the current zone activation. The fence can change at handover. */
public interface ZoneTransactions extends Transactions {
    /** @return current ownership guard or null before activation */
    ZoneFence fence();

    /** @return whether a persistent store is configured */
    boolean configured();

    /** @return deployment and gameplay configuration */
    ServerSettings getSettings();
}
