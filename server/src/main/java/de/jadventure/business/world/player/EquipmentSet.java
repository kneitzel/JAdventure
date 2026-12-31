package de.jadventure.business.world.player;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Named selection of exact equipment pieces assigned to confirmed slots.
 *
 * <p>A saved outfit records equipment slot names and exact piece UUIDs. The same two-handed
 * weapon can occupy both hands. The set can remain stored even after a piece leaves inventory.
 * {@link Possessions#applyEquipmentSet(String)} determines whether the arrangement is
 * currently available and builds the proposed change.</p>
 */
@Getter
@Accessors(fluent = true)
public final class EquipmentSet extends GameObject {
    /** User-facing set label. */
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} _-]{0,31}");
    /** Current slot vocabulary shared with the equipped view. */
    private static final Set<String> SLOTS = Set.of("MAIN", "OFF", "FEET", "BACK", "CHEST", "LEGS", "HEAD", "RING_LEFT", "RING_RIGHT",
            "BAG_1", "BAG_2", "BAG_3", "BAG_4");
    /** Exact piece assigned to each included equipment slot. */
    @ManualAttributes("entries")
    private final Map<String, UUID> entries;

    /**
     * Remember a named arrangement of owned pieces without copying them.
     * @param name displayed stable label
     * @param entries exact typed slot values
     * @throws IllegalArgumentException if the label, slot or identity combination is invalid
     */
    public EquipmentSet(String name, Map<String, UUID> entries) {
        super(name);
        if (!NAME.matcher(name).matches() || !name.equals(name.strip()) || entries.isEmpty()
                || !SLOTS.containsAll(entries.keySet())) {
            throw new IllegalArgumentException("Invalid equipment set");
        }
        this.entries = Map.copyOf(entries);
        var firstSlots = new HashMap<UUID, String>();
        this.entries.forEach((slot, piece) -> {
            String first = firstSlots.putIfAbsent(piece, slot);
            if (first != null && !handPair(first, slot)) {
                throw new IllegalArgumentException("Equipment set reuses a piece outside its hand pair");
            }
        });
    }

    /**
     * Permit the only multiple assignment of one piece, a two-handed weapon's two slots.
     * @param first earlier slot for the exact piece
     * @param second newly visited slot for the same piece
     * @return whether the pair names the two hands
     */
    private static boolean handPair(String first, String second) {
        return "MAIN".equals(first) && "OFF".equals(second) || "OFF".equals(first) && "MAIN".equals(second);
    }

    /**
     * Restore exact slot bindings while allowing pieces which have since left the inventory.
     * @param attributes saved equipment set
     */
    @RestoreConstructor
    EquipmentSet(Attributes attributes) {
        this(attributes.require("name", String.class), decode(attributes));
    }

    /**
     * Read persisted slot strings as canonical piece identities.
     * @param attributes saved equipment set
     * @return exact restored slot bindings
     */
    private static Map<String, UUID> decode(Attributes attributes) {
        var encoded = attributes.require("entries", AttributeMap.class);
        var decoded = new LinkedHashMap<String, UUID>();
        encoded.values().forEach((slot, raw) -> {
            if (!(raw instanceof String value)) {
                throw new IllegalArgumentException("Invalid equipment set identity");
            }
            UUID id = UUID.fromString(value);
            if (!id.toString().equals(value)) {
                throw new IllegalArgumentException("Invalid equipment set identity");
            }
            decoded.put(slot, id);
        });
        return decoded;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        var encoded = new LinkedHashMap<String, String>();
        entries.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> encoded.put(entry.getKey(), entry.getValue().toString()));
        attributes.put("entries", new AttributeMap(new LinkedHashMap<>(encoded)));
    }
}
