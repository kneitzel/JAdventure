package de.jadventure.application.world.authoring;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.craft.CraftRecipe;
import de.jadventure.business.world.craft.GatheringSite;
import de.jadventure.business.world.dungeon.RunCatalog;
import de.jadventure.business.world.trade.Market;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.EquipmentProfile;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.quest.QuestCatalog;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Represent a canonical typed address for an independently authored definition.
 *
 * <p>Keep the colon form while editing and comparing definitions. The storage conversion uses the slash form accepted
 * by the world store. A definition also carries a stable authoring identity, which survives an address change and is
 * used by {@link WorldReconciliation}.</p>
 *
 * @param value canonical type and key separated by a colon
 */
record WorldAddress(String value) implements Comparable<WorldAddress> {
    /** A package contains only the definition types understood by the test world. */
    private static final Pattern ID = Pattern.compile("(?:(?:map|npc|item|market|recipe|gathering-site):[a-z0-9][a-z0-9_-]*|(?:quest-catalog|run-catalog|equipment-profile):world)");

    /**
     * Reject runtime snapshot types and invalid keys in a world folder.
     * @throws IllegalArgumentException if the syntax or kind is invalid
     */
    WorldAddress {
        if (!ID.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid world definition ID: " + value);
        }
    }

    /**
     * Resolve the definition type used by the normal attributes loader.
     * @return expected concrete game object class
     */
    Class<? extends GameObject> objectType() {
        return switch (value.substring(0, value.indexOf(':'))) {
            case "map" -> Map.class;
            case "npc" -> NpcTemplate.class;
            case "item" -> ItemTemplate.class;
            case "quest-catalog" -> QuestCatalog.class;
            case "run-catalog" -> RunCatalog.class;
            case "market" -> Market.class;
            case "equipment-profile" -> EquipmentProfile.class;
            case "recipe" -> CraftRecipe.class;
            case "gathering-site" -> GatheringSite.class;
            default -> throw new IllegalStateException("Unsupported definition " + value);
        };
    }

    /** @return key after the type delimiter */
    String key() {
        return value.substring(value.indexOf(':') + 1);
    }

    /** @return server snapshot address for the same object */
    String storeId() {
        return value.replace(':', '/');
    }

    /** @return stable local filename for the corresponding V2 attribute document */
    String filename() {
        return value.replace(':', '~') + ".json";
    }

    /**
     * Parse a stable package or definition identity without accepting aliases.
     * @param value serialized UUID
     * @return canonical UUID
     * @throws IllegalArgumentException if the value is invalid or noncanonical
     */
    static UUID uuid(String value) {
        UUID result = UUID.fromString(value);
        if (!result.toString().equals(value)) {
            throw new IllegalArgumentException("Non-canonical world UUID: " + value);
        }
        return result;
    }

    /** {@inheritDoc} */
    @Override
    public int compareTo(WorldAddress other) {
        return value.compareTo(other.value);
    }
}
