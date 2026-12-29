package org.jadv.protocol.model;

import java.util.List;

/** Reusable equipment definition shared by independent instances.
 * @param id stable identifier
 * @param name German label
 * @param slots occupied equipment slots
 * @param modelId visual resource key
 */
public record ItemType(String id,
                   String name,
                   List<String> slots,
                   String modelId) {
    /** Keep slot membership immutable. */
    public ItemType {
        slots = List.copyOf(slots);
    }
}
