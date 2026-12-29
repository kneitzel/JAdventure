package org.jadv.server.simulation;

import de.jadventure.world.inventory.InventoryReceipt;
import java.util.function.BiConsumer;
import org.jadv.server.inventory.InventoryWrite;

/** Simulation-side admission contract. The queue retains ownership of ordering and fairness. */
public interface Ledger {
    /** One writer for the lifetime of an activation or the shared death pass. */
    final class Demand {
        /** New writer identity. */
        public Demand() {}
    }

    /** Require exclusive access to stock. */
    void requireLedger();

    /** @param source current writer
     * @return the ledger is available for this effect */
    boolean due(Demand source);

    /** @param source writer ending this pass */
    void finish(Demand source);

    /** @param source retired writer */
    void retire(Demand source);

    /** @param source current writer
     * @return a physical attack can proceed */
    boolean reserveCost(Demand source);

    /** Release the current cost after combat settlement. */
    void releaseCost();

    /** @param request authorized change
     * @param completion durable receipt or reason */
    void reserve(InventoryWrite request,BiConsumer<InventoryReceipt,String> completion);
}
