package de.jadventure.application.world.authoring;

import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.npc.NpcBalance;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Expose a checked project's definitions and provenance to the graphical editor.
 *
 * <p>Tabs follow manifest UUIDs, including through a rename and its undo. One
 * edit writes a single local value through {@link WorldDraft}; resetting
 * removes the override so the common catalogue can resolve its parent again.
 * A scope rejected by the existing validator never enters history.</p>
 */
final class DefinitionDraft {
    /** Reasonable maximum length of one interactively pasted field document. */
    private static final int MAX_FIELD_LENGTH = 65_536;

    /** The same complete project used by the map canvas. */
    private final WorldDraft draft;

    /**
     * Bind the inspector to the active editor history.
     * @param draft validated offline world draft
     */
    DefinitionDraft(WorldDraft draft) {
        this.draft = draft;
    }

    /**
     * Locate the definition currently carrying a tab's stable identity.
     * @param identity manifest UUID
     * @return matching definition
     * @throws IllegalArgumentException if the identity has been removed from the current revision
     */
    WorldDefinition definition(UUID identity) {
        return draft.catalog().definitions().stream().filter(entry -> entry.identity().equals(identity))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Definition absent from this draft: " + identity));
    }

    /**
     * Compare local and effective first-level fields, including immutable embedded JSON data.
     * @param identity current definition's identity
     * @return ordered inspector rows with the address and declared origin of the effective value
     */
    List<Field> fields(UUID identity) {
        var definition = definition(identity);
        var effective = draft.catalog().resolved().get(definition.address().storeId()).values();
        var rows = new ArrayList<Field>();
        var keys = new java.util.TreeSet<>(definition.attributes().values().keySet());
        keys.addAll(effective.keySet());
        for (String key : keys) {
            var owner = fieldOwner(definition, key);
            rows.add(new Field(key, definition.attributes().values().get(key), effective.get(key),
                    owner.address().value(), owner.origin()));
        }
        return List.copyOf(rows);
    }

    /**
     * Find the first local value on the catalogue's already validated parent chain.
     * @param definition inspected definition
     * @param field field key shown in the effective table
     * @return owning definition or inspected definition for a local metadata field
     */
    private WorldDefinition fieldOwner(WorldDefinition definition, String field) {
        var owner = definition;
        while (!owner.attributes().values().containsKey(field)
                && owner.attributes().values().get("extends") instanceof String parent) {
            owner = draft.catalog().definitions().stream().filter(candidate -> candidate.address().value().equals(parent))
                    .findFirst().orElseThrow();
        }
        return owner;
    }

    /**
     * Replace one field with JSON accepted by the common attribute codec.
     * @param identity manifest UUID
     * @param field top-level key, possibly holding a typed embedded document
     * @param json author-supplied JSON value
     * @throws IOException if parsing or whole-world validation fails
     */
    void set(UUID identity, String field, String json) throws IOException {
        if (json.length() > MAX_FIELD_LENGTH) {
            throw new IllegalArgumentException("The selected field exceeds " + MAX_FIELD_LENGTH + " characters");
        }
        var values = JsonAttributeStore.parseAttributes("{\"field\":" + json + "}").values();
        if (values.size() != 1 || values.get("field") == null) {
            throw new IllegalArgumentException("Enter one non-null JSON value");
        }
        setValue(definition(identity), field, values.get("field"));
    }

    /**
     * Remove an existing local override and revalidate the inherited/default value.
     * @param identity manifest UUID
     * @param field first-level local key
     * @throws IOException if the definition cannot be validated after removing the override
     */
    void reset(UUID identity, String field) throws IOException {
        setValue(definition(identity), field, null);
    }

    /**
     * Apply one local attribute change without crossing the map tool's layer controls.
     * @param definition checked definition being edited
     * @param field top-level field selected in the inspector
     * @param value new decoded value, or null to remove the override
     * @throws IOException if the resulting world is invalid
     */
    private void setValue(WorldDefinition definition, String field, Object value) throws IOException {
        if (!editable(definition, field)) {
            throw new IllegalArgumentException("Use the map or Rename tools for " + definition.address().value() + " /" + field);
        }
        String pointer = "/" + field.replace("~", "~0").replace("/", "~1");
        var attributes = new java.util.LinkedHashMap<String, Object>();
        attributes.put("id", definition.address().value());
        attributes.put("path", pointer);
        if (value != null) {
            attributes.put("value", value);
        }
        draft.apply(new AttributeMap(java.util.Map.of("changes", List.of(new AttributeMap(attributes)))));
    }

    /**
     * Identify the keys accessible through the graphical definition inspector.
     * @param definition selected catalog entry
     * @param field field to edit or reset
     * @return whether the field is editable through this workbench
     */
    static boolean editable(WorldDefinition definition, String field) {
        return definition.address().objectType() != Map.class && !field.isBlank()
                && !"class".equals(field) && !WorldDefinition.keyField(definition.address()).equals(field);
    }

    /**
     * Encode one field with the snapshot codec for display and subsequent editing.
     * @param value decoded field value, or null when absent
     * @param formatted whether to expand nested documents
     * @return JSON scalar or document, empty for an absent field
     * @throws IOException if the field is outside the snapshot domain
     */
    static String json(Object value, boolean formatted) throws IOException {
        if (value == null) {
            return "";
        }
        var wrapped = new AttributeMap(java.util.Map.of("value", value));
        String document = formatted ? JsonAttributeStore.formatAttributes(wrapped) : JsonAttributeStore.encode(wrapped);
        return document.substring(document.indexOf(':') + 1, document.lastIndexOf('}')).strip();
    }

    /**
     * Rename a definition and all its typed uses in the existing undo history.
     * @param identity stable manifest UUID
     * @param replacement replacement address of the same kind
     * @return rewritten reference paths
     * @throws IOException if a reference or the reconstructed world is invalid
     */
    List<String> rename(UUID identity, String replacement) throws IOException {
        return draft.rename(definition(identity).address(), new WorldAddress(replacement));
    }

    /**
     * Read the actual resolved allocations, or propose the balanced reference for a legacy NPC.
     * @param identity selected template identity
     * @return existing checked budget or editable reference allocation
     */
    NpcBalance allocation(UUID identity) {
        var address = definition(identity).address();
        if (!address.value().startsWith("npc:")) {
            throw new IllegalArgumentException("Select an NPC definition to compare its budget");
        }
        var values = draft.catalog().resolved().get(address.storeId()).values();
        return values.get("balance") instanceof AttributeMap balance ? NpcBalance.read(balance)
                : new NpcBalance(NpcBalance.REFERENCE);
    }

    /**
     * Redistribute integer points while preserving locked axes and the explicitly edited axis.
     *
     * <p>Supply or remove one point per free axis in stable key order, stopping
     * at the limits owned by {@link NpcBalance}. If the free axes cannot absorb
     * the requested amount there is no candidate to apply or export.</p>
     * @param initial current complete allocation
     * @param locked exact axis keys reserved by the author
     * @param axis edited axis
     * @param requested new whole-point value for the edited axis
     * @return complete checked distribution
     * @throws IllegalArgumentException if a lock or any mathematical bound prevents the requested distribution
     */
    static NpcBalance allocate(NpcBalance initial, Set<String> locked, String axis, int requested) {
        var range = NpcBalance.range(axis);
        if (requested < range.minimum() || requested > range.maximum()) {
            throw new IllegalArgumentException(axis + " must be " + range.minimum() + "–" + range.maximum());
        }
        if (locked.contains(axis) && initial.shares().get(axis) != requested) {
            throw new IllegalArgumentException(axis + " is locked at " + initial.shares().get(axis));
        }
        var shares = new TreeMap<>(initial.shares());
        int remainder = shares.put(axis, requested) - requested;
        var available = shares.keySet().stream().filter(key -> !key.equals(axis) && !locked.contains(key)).toList();
        while (remainder != 0) {
            int before = remainder;
            for (String key : available) {
                var bounds = NpcBalance.range(key);
                int change = Integer.signum(remainder);
                int value = shares.get(key) + change;
                if (value >= bounds.minimum() && value <= bounds.maximum()) {
                    shares.put(key, value);
                    remainder -= change;
                }
            }
            if (before == remainder) {
                var limits = available.stream().map(key -> key + "=" + NpcBalance.range(key)).toList();
                throw new IllegalArgumentException(axis + "=" + requested + " (allowed " + range.minimum() + "–" + range.maximum()
                        + ") leaves " + remainder + " points to distribute within the free limits "
                        + limits + ". Locked axes: " + new java.util.TreeSet<>(locked));
            }
        }
        return new NpcBalance(shares);
    }

    /**
     * Publish one already redistributed set of shares into the checked draft.
     * @param identity selected NPC definition identity
     * @param budget full exact allocation
     * @throws IOException if behavior cost or another world rule rejects the candidate
     */
    void setBudget(UUID identity, NpcBalance budget) throws IOException {
        var definition = definition(identity);
        if (!definition.address().value().startsWith("npc:")) {
            throw new IllegalArgumentException("Select an NPC definition to apply its budget");
        }
        setValue(definition, "balance", budget.attributes());
    }

    /**
     * Publish one checked draft only after verifying all protected input catalogs.
     * @param inputs checked source versions contributing to the current draft
     * @param protectedPaths every inspected directory that must never be overwritten, including undone imports
     * @param output unused destination for the candidate
     * @throws IOException if a source changed or the new copy cannot be published
     */
    void export(java.util.Map<Path, WorldCatalog> inputs, Set<Path> protectedPaths, Path output) throws IOException {
        for (var input : inputs.entrySet()) {
            requireOriginal(input.getKey(), input.getValue());
        }
        WorldFolder.publish(draft.catalog(), output, List.copyOf(protectedPaths));
    }

    /**
     * Verify the originally inspected file content still represents this checked project base.
     * @param source originally opened folder
     * @param original exact checked values and media from the original folder
     * @throws IOException if the source became unavailable or externally changed
     */
    static void requireOriginal(Path source, WorldCatalog original) throws IOException {
        try {
            var disk = WorldFolder.read(source);
            var changes = original.differences(disk);
            if (!original.identity().equals(disk.identity()) || !changes.isEmpty()) {
                throw new IOException(changes.isEmpty() ? "World identity changed" : changes.getFirst());
            }
        } catch (IOException changed) {
            throw new IOException("External conflict at " + source + ": " + changed.getMessage()
                    + ". The checked draft and its history are still open.", changed);
        }
    }

    /** Update-free projection of one row in the definition inspector.
     * @param key exact stored field key
     * @param local value supplied by this definition, or null for inheritance
     * @param effective value present after typed parent resolution
     * @param owner source definition address for the value
     * @param origin provenance described by the source manifest
     */
    record Field(String key, Object local, Object effective, String owner, String origin) {
    }
}
