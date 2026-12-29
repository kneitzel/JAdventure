package de.jadventure.world.inventory;

import java.util.Map;

/** Original result. Never replace the current view with a historical receipt.
 * @param order verified inputs
 * @param revision resulting inventory revision
 * @param at server UTC milliseconds
 * @param message feedback
 * @param owned original owned UUIDs with equipment flags
 * @param amounts material quantities keyed by owned UUID */
public record InventoryReceipt(InventoryOrder order, long revision, long at, String message, Map<String,Boolean> owned, Map<String,Integer> amounts) {
    /** Freeze even when read from storage. */
    public InventoryReceipt {
        owned = Map.copyOf(owned);
        amounts = amounts==null ? Map.of() : Map.copyOf(amounts);
    }

    /** @param input proposed replay
     * @return this receipt for the same intent */
    public InventoryReceipt match(InventoryOrder input) {
        if (!order.equals(input)) throw new IllegalArgumentException("Vorgangs-ID bereits anders verwendet.");
        return this;
    }
}
