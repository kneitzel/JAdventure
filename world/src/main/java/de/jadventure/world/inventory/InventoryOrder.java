package de.jadventure.world.inventory;

import java.util.Set;
import java.util.UUID;

/** Server-selected character and all meaningful inputs to one inventory operation.
 * @param hero verified character
 * @param request client key
 * @param action take, equip, unequip or manage
 * @param item target UUID or canonical management intent
 * @param expected private inventory revision or -1 for legacy commands */
public record InventoryOrder(UUID hero, String request, String action, String item, long expected) {
    /** Reject malformed orders before resource acquisition. */
    public InventoryOrder {
        if (hero == null || request == null || request.isBlank() || request.length() > 120 || expected < -1
                || action==null || !Set.of("take", "equip", "unequip", "manage").contains(action) || item == null || item.length() > 120)
            throw new IllegalArgumentException("Ungültiger Auftrag.");
    }
}
