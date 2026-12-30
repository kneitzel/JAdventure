package de.jadventure.application.world.authoring;

import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.craft.GatheringSite;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.quest.QuestCatalog;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.model.world.AttributeMap;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Keep the stable identity, provenance and raw snapshot of an authored world object.
 *
 * <p>The address identifies the current server definition. The authoring UUID follows the definition across renames so
 * a three-way reconciliation can follow its edits by identity. The runtime snapshot stores the ordinary attributes and
 * references understood by persistence. {@link WorldCatalog} checks consistency across definitions and media.</p>
 *
 * @param address current typed server address
 * @param identity authoring ID retained after a rename
 * @param origin provenance of the definition
 * @param license terms recorded by the author
 * @param media filenames of the required media
 * @param attributes V2 attribute document and any authoring parent reference
 */
record WorldDefinition(WorldAddress address, UUID identity, String origin, String license, List<String> media,
                       AttributeMap attributes) {
    /**
     * Check definition identity, provenance and direct attribute format.
     * @throws IllegalArgumentException if required values are absent or inconsistent
     */
    WorldDefinition {
        Objects.requireNonNull(identity, "definition identity");
        media = List.copyOf(media);
        if (origin.isBlank() || license.isBlank() || media.stream().distinct().count() != media.size()) {
            throw new IllegalArgumentException("Invalid provenance or repeated media for " + address.value());
        }
        if (!address.objectType().getName().equals(attributes.require("class", String.class))) {
            throw new IllegalArgumentException("Wrong type for " + address.value() + ", expected "
                    + address.objectType().getName() + ", found " + attributes.require("class", String.class));
        }
        if (!address.key().equals(attributes.require(keyField(address), String.class))) {
            throw new IllegalArgumentException("Definition key does not match " + address.value());
        }
    }

    /** @return manifest entry for this definition and its provenance */
    AttributeMap manifestEntry() {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("id", address.value());
        fields.put("uuid", identity.toString());
        fields.put("origin", origin);
        fields.put("license", license);
        fields.put("media", media);
        return new AttributeMap(fields);
    }

    /**
     * Determine which V2 field carries the definition's typed address.
     * @param address definition address
     * @return address field in its attribute document
     */
    static String keyField(WorldAddress address) {
        return address.objectType() == NpcTemplate.class || address.objectType() == ItemTemplate.class ? "key" : "name";
    }

    /**
     * Rewrite references at the authored locations understood by the game.
     * @param from previous definition address
     * @param to replacement address of the same type
     * @param changes receiving descriptions for each rewritten reference
     * @return definition with rewritten fields
     */
    WorldDefinition rename(WorldAddress from, WorldAddress to, List<String> changes) {
        var updated = new LinkedHashMap<>(attributes.values());
        WorldAddress renamed = address;
        if (address.equals(from)) {
            renamed = to;
            updated.put(keyField(address), to.key());
            changes.add(from.value() + " -> " + to.value() + " (" + identity + ")");
        }
        if (from.value().equals(updated.get("extends"))) {
            updated.put("extends", to.value());
            changes.add(address.value() + ".extends -> " + to.value());
        }
        if (address.objectType() == Map.class) {
            for (String field : List.of("npcPlacements", "itemPlacements")) {
                if (updated.containsKey(field)) {
                    updated.put(field, attributes.requireList(field, AttributeMap.class).stream()
                            .map(placement -> renamePlacement(placement, field, from, to, changes)).toList());
                }
            }
            if (from.objectType() == Map.class && updated.containsKey("transitions")) {
                updated.put("transitions", attributes.requireList("transitions", AttributeMap.class).stream()
                        .map(exit -> renameExit(exit, "zone:" + from.key(), "zone:" + to.key(), changes)).toList());
            }
        }
        if (address.objectType() == GatheringSite.class) {
            if (from.objectType() == Map.class) {
                replaceLink(updated, "area", "zone:" + from.key(), "zone:" + to.key(), address.value(), changes);
            } else if (from.objectType() == ItemTemplate.class) {
                replaceLink(updated, "tool", from.value(), to.value(), address.value(), changes);
                replaceLink(updated, "material", from.value(), to.value(), address.value(), changes);
            }
        }
        if (address.objectType() == QuestCatalog.class) {
            updated.put("definitions", attributes.requireList("definitions", AttributeMap.class).stream()
                    .map(quest -> renameQuest(quest, from, to, changes)).toList());
        }
        if (address.objectType() == NpcTemplate.class && from.objectType() == ItemTemplate.class
                && updated.containsKey("rewardMaterials")) {
            updated.put("rewardMaterials", attributes.requireList("rewardMaterials", String.class).stream().map(reward -> {
                if (reward.equals(from.value())) {
                    changes.add(address.value() + ".rewardMaterials -> " + to.value());
                    return to.value();
                }
                return reward;
            }).toList());
        }
        return new WorldDefinition(renamed, identity, origin, license, media, new AttributeMap(updated));
    }

    /**
     * Update a quest's speaker, source or area when a referenced definition changes address.
     * @param quest original published definition
     * @param from previous definition address
     * @param to same-type replacement address
     * @param changes receiving edited field descriptions
     * @return quest with repaired typed links
     */
    private AttributeMap renameQuest(AttributeMap quest, WorldAddress from, WorldAddress to, List<String> changes) {
        var fields = new LinkedHashMap<>(quest.values());
        var objective = new LinkedHashMap<>(quest.require("objective", AttributeMap.class).values());
        String label = address.value() + ".definitions[" + quest.require("name", String.class) + "]";
        replaceLink(fields, "speaker", from.value(), to.value(), label, changes);
        replaceLink(objective, "supplier", from.value(), to.value(), label + ".objective", changes);
        if (from.objectType() == Map.class) {
            replaceLink(objective, "area", "zone:" + from.key(), "zone:" + to.key(), label + ".objective", changes);
        }
        fields.put("objective", new AttributeMap(objective));
        return new AttributeMap(fields);
    }

    /**
     * Replace exactly one authored link and describe the edit when it matched.
     * @param fields editable attributes
     * @param field field holding a typed reference
     * @param from previous reference
     * @param to replacement reference
     * @param label owning definition path
     * @param changes receiving edits
     */
    private static void replaceLink(java.util.Map<String, Object> fields, String field, String from, String to,
                                    String label, List<String> changes) {
        if (from.equals(fields.get(field))) {
            fields.put(field, to);
            changes.add(label + "." + field + " -> " + to);
        }
    }

    /**
     * Rewrite the public zone reference derived from a renamed map.
     * @param exit original map transition
     * @param from zone address derived from the old map key
     * @param to zone address derived from the new map key
     * @param changes receiving descriptions for updated links
     * @return exit with an updated destination if applicable
     */
    private AttributeMap renameExit(AttributeMap exit, String from, String to, List<String> changes) {
        if (!from.equals(exit.require("destination", String.class))) {
            return exit;
        }
        var updated = new LinkedHashMap<>(exit.values());
        updated.put("destination", to);
        changes.add(address.value() + ".transitions[" + exit.require("name", String.class) + "].destination -> " + to);
        return new AttributeMap(updated);
    }

    /**
     * Update a matching template link and keep the placement key and its other attributes.
     * @param placement original placement data
     * @param field containing list in the map
     * @param from address being renamed
     * @param to destination address
     * @param changes receiving change descriptions
     * @return placement with its typed reference updated when it matches
     */
    private AttributeMap renamePlacement(AttributeMap placement, String field, WorldAddress from, WorldAddress to,
                                         List<String> changes) {
        if (!from.value().equals(placement.require("template", String.class))) {
            return placement;
        }
        var updated = new LinkedHashMap<>(placement.values());
        updated.put("template", to.value());
        changes.add(address.value() + "." + field + "[" + placement.require("id", String.class)
                + "].template -> " + to.value());
        return new AttributeMap(updated);
    }
}
