package de.jadventure.application.world.authoring;

import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Edit one checked offline world catalog with bounded undo and redo.
 *
 * <p>Apply a data-only change document as one edit. The complete candidate must pass catalog validation before it can
 * replace the prior state. Failed edits leave the current draft and its history available. Undo and redo move between
 * complete checked catalog states and restore the original inputs of staged imports.</p>
 */
final class WorldDraft {
    /** Largest edit input, in bytes. */
    private static final int EDIT_LIMIT = 256 * 1024;
    /** Maximum project states kept on either side of the current draft. */
    private static final int HISTORY_LIMIT = 16;
    /** Current checked candidate including edits to several definitions. */
    @Getter
    @Accessors(fluent = true)
    private WorldCatalog catalog;
    /** Earlier checked states, most recent first. */
    private final ArrayDeque<Revision> undo = new ArrayDeque<>();
    /** Later states available after undoing. */
    private final ArrayDeque<Revision> redo = new ArrayDeque<>();
    /** Imported source versions contributing to the current checked draft. */
    @Getter
    @Accessors(fluent = true)
    private Map<Path, WorldCatalog> importedInputs = Map.of();

    /**
     * Start editing the validated authoring package.
     * @param catalog originally opened world
     */
    WorldDraft(WorldCatalog catalog) {
        this.catalog = catalog;
    }

    /**
     * Load one bounded data-only change document and validate it as a single transaction.
     * @param file local edit file
     * @throws IOException if the input, reference or complete candidate is invalid
     * @throws IllegalArgumentException if the edit does not name a valid field or operation
     */
    void apply(Path file) throws IOException {
        apply(readEditFile(file));
    }

    /**
     * Apply non-map definition edits from the graphical editor's catalogue tools.
     * Grid edits enter through their typed tools, which enforce the author's layer locks.
     * @param file local catalogue edit document
     * @throws IOException if the file or checked candidate is invalid
     * @throws IllegalArgumentException if it contains a direct map change
     */
    void applyCatalogue(Path file) throws IOException {
        var edit = readEditFile(file);
        for (var change : edit.requireList("changes", AttributeMap.class)) {
            var address = new WorldAddress(change.require("id", String.class));
            if (address.objectType() == de.jadventure.business.world.area.Map.class) {
                throw new IllegalArgumentException(address.value() + " " + change.require("path", String.class)
                        + ": Use the map tools so layer locks apply");
            }
        }
        apply(edit);
    }

    /**
     * Apply structured changes from an authoring tool through the same whole-world validation.
     * @param edit one change document using the terminal editor's attribute paths
     * @throws IOException if the complete candidate is invalid
     * @throws IllegalArgumentException if a change is malformed
     */
    void apply(AttributeMap edit) throws IOException {
        List<AttributeMap> changes = edit.requireList("changes", AttributeMap.class);
        if (!edit.values().keySet().equals(Set.of("changes")) || changes.isEmpty() || changes.size() > 128) {
            throw new IllegalArgumentException("Expected 1 to 128 changes");
        }
        var definitions = new LinkedHashMap<WorldAddress, WorldDefinition>();
        catalog.definitions().forEach(definition -> definitions.put(definition.address(), definition));
        for (AttributeMap change : changes) {
            var address = new WorldAddress(change.require("id", String.class));
            String pointer = change.require("path", String.class);
            try {
                WorldDefinition original = definitions.get(address);
                if (original == null) {
                    throw new IllegalArgumentException("Unknown definition");
                }
                Object replacement = change.values().get("value");
                boolean remove = change.values().keySet().equals(Set.of("id", "path"));
                if (!remove && (!change.values().keySet().equals(Set.of("id", "path", "value")) || replacement == null)) {
                    throw new IllegalArgumentException("Expected id, path and optional non-null value");
                }
                List<String> path = path(pointer);
                AttributeMap attributes = (AttributeMap) replace(original.attributes(), path, replacement, remove);
                definitions.put(address, new WorldDefinition(address, original.identity(), original.origin(),
                        original.license(), original.media(), attributes));
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException(address.value() + " " + pointer + ": " + invalid.getMessage(), invalid);
            }
        }
        accept(new WorldCatalog(catalog.identity(), List.copyOf(definitions.values()), catalog.media()));
    }

    /**
     * Add a first or additional authored definition with recorded provenance.
     * @param file complete definition metadata and attributes supplied by the author
     * @throws IOException if the file or resulting world is invalid
     * @throws IllegalArgumentException if the definition fields or identities are invalid
     */
    void add(Path file) throws IOException {
        AttributeMap fields = readEditFile(file);
        if (!fields.values().keySet().equals(Set.of("id", "uuid", "origin", "license", "media", "attributes"))) {
            throw new IllegalArgumentException("Expected id, uuid, origin, license, media and attributes");
        }
        var added = new WorldDefinition(new WorldAddress(fields.require("id", String.class)),
                WorldAddress.uuid(fields.require("uuid", String.class)), fields.require("origin", String.class),
                fields.require("license", String.class), fields.requireList("media", String.class),
                fields.require("attributes", AttributeMap.class));
        var definitions = new ArrayList<>(catalog.definitions());
        definitions.add(added);
        accept(new WorldCatalog(catalog.identity(), definitions, catalog.media()));
    }

    /**
     * Read author-supplied data through the shared JSON codec with a hard size bound.
     * @param file supplied local change or definition file
     * @return valid top-level attribute object
     * @throws IOException if the input is irregular, oversized or malformed
     */
    private static AttributeMap readEditFile(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Expected a regular edit file: " + file);
        }
        return JsonAttributeStore.readAttributes(file, EDIT_LIMIT);
    }

    /**
     * Remove an unreferenced definition in its own reversible edit.
     * @param id exact definition address
     * @throws IOException if the remaining graph is invalid
     * @throws IllegalArgumentException if there is no such definition
     */
    void remove(WorldAddress id) throws IOException {
        var definitions = new ArrayList<>(catalog.definitions());
        if (!definitions.removeIf(entry -> entry.address().equals(id))) {
            throw new IllegalArgumentException("Unknown definition: " + id.value());
        }
        accept(new WorldCatalog(catalog.identity(), definitions, catalog.media()));
    }

    /**
     * Rename a definition using the common typed link rewrite.
     * @param from previous address
     * @param to same-type replacement address
     * @return locations of rewritten references
     * @throws IOException if the rename or resulting graph is invalid
     */
    List<String> rename(WorldAddress from, WorldAddress to) throws IOException {
        var links = new ArrayList<String>();
        accept(catalog.rename(from, to, links));
        return List.copyOf(links);
    }

    /**
     * Import a checked definition package as one reversible project operation.
     * @param incoming complete validated source package
     * @throws IOException if a definition, media or identity conflicts with the draft
     */
    void merge(WorldCatalog incoming) throws IOException {
        accept(catalog.merge(incoming));
    }

    /**
     * Import a graphical source and record its checked version with the resulting revision.
     * A no-op import creates neither a history entry nor a new source dependency.
     * @param incoming complete validated source package
     * @param path canonical source directory
     * @throws IOException if a definition, media or identity conflicts with the draft
     */
    void merge(WorldCatalog incoming, Path path) throws IOException {
        var inputs = new LinkedHashMap<>(importedInputs);
        inputs.put(path, incoming);
        accept(catalog.merge(incoming), Map.copyOf(inputs));
    }

    /**
     * Restore the prior checked project and remember the outgoing revision for redo.
     * @return whether a prior checked project was recovered
     */
    boolean undo() {
        if (undo.isEmpty()) {
            return false;
        }
        redo.addFirst(new Revision(catalog, importedInputs));
        restore(undo.removeFirst());
        return true;
    }

    /**
     * Reapply a later checked project from the current edit history.
     * @return whether an undone checked project was recovered
     */
    boolean redo() {
        if (redo.isEmpty()) {
            return false;
        }
        undo.addFirst(new Revision(catalog, importedInputs));
        restore(redo.removeFirst());
        return true;
    }

    /**
     * Publish a previously validated state into this editor's local history.
     * @param candidate complete candidate already accepted by the common loader
     * @throws IOException if a newly authored opponent has no approved budget
     */
    private void accept(WorldCatalog candidate) throws IOException {
        accept(candidate, importedInputs);
    }

    /**
     * Publish one checked state and its exact inherited input obligations together.
     * @param candidate complete next catalog
     * @param inputs immutable imported source versions associated with the candidate
     * @throws IOException if a newly authored opponent has no approved budget
     */
    private void accept(WorldCatalog candidate, Map<Path, WorldCatalog> inputs) throws IOException {
        WorldBalance.checkPublication(catalog, candidate);
        if (!catalog.differences(candidate).isEmpty()) {
            if (undo.size() == HISTORY_LIMIT) {
                undo.removeLast();
            }
            undo.addFirst(new Revision(catalog, importedInputs));
            catalog = candidate;
            importedInputs = inputs;
            redo.clear();
        }
    }

    /**
     * Restore a catalogue and the input versions required by the same draft.
     * @param checked prior accepted revision
     */
    private void restore(Revision checked) {
        catalog = checked.catalog();
        importedInputs = checked.inputs();
    }

    /** Immutable catalogue revision and the imported versions that contributed to it.
     * @param catalog accepted world
     * @param inputs original checked versions by canonical local directory
     */
    private record Revision(WorldCatalog catalog, Map<Path, WorldCatalog> inputs) {
    }

    /**
     * Decode a non-empty JSON Pointer with bounded nesting.
     * @param pointer author-facing path in the attribute document
     * @return decoded member names or array indices
     * @throws IllegalArgumentException if the path is invalid or too deep
     */
    private static List<String> path(String pointer) {
        if (!pointer.startsWith("/") || pointer.length() > 1024) {
            throw new IllegalArgumentException("Expected a JSON Pointer of at most 1024 characters");
        }
        String[] parts = pointer.substring(1).split("/", -1);
        if (parts.length > 16) {
            throw new IllegalArgumentException("Edit pointer exceeds 16 levels");
        }
        var result = new ArrayList<String>(parts.length);
        for (String part : parts) {
            if (part.matches(".*~(?:[^01]|$).*")) {
                throw new IllegalArgumentException("Invalid escape in edit pointer");
            }
            result.add(part.replace("~1", "/").replace("~0", "~"));
        }
        return result;
    }

    /**
     * Rebuild only the containers on one edited path and preserve other values.
     * @param container current object or list containing the next member
     * @param path remaining keys or indices
     * @param replacement replacement value or null for removal
     * @param remove whether to remove the final member
     * @return rebuilt attribute object or list
     * @throws IllegalArgumentException if an intermediate path does not exist
     */
    private static Object replace(Object container, List<String> path, Object replacement, boolean remove) {
        String key = path.getFirst();
        boolean leaf = path.size() == 1;
        if (container instanceof AttributeMap map) {
            var values = new HashMap<>(map.values());
            if (leaf && remove) {
                if (!values.containsKey(key)) {
                    throw new IllegalArgumentException("No field named " + key);
                }
                values.remove(key);
            } else {
                values.put(key, leaf ? replacement : replace(values.get(key), path.subList(1, path.size()), replacement, remove));
            }
            return new AttributeMap(values);
        }
        if (container instanceof List<?> list) {
            var values = new ArrayList<Object>(list);
            if (leaf && !remove && key.equals("-")) {
                values.add(replacement);
            } else {
                if (!key.matches("0|[1-9][0-9]{0,8}") || Integer.parseInt(key) >= values.size()) {
                    throw new IllegalArgumentException("No list entry at " + key);
                }
                int index = Integer.parseInt(key);
                if (leaf && remove) {
                    values.remove(index);
                } else {
                    values.set(index, leaf ? replacement : replace(values.get(index), path.subList(1, path.size()), replacement, remove));
                }
            }
            return List.copyOf(values);
        }
        throw new IllegalArgumentException("Path does not lead to an object or list at " + key);
    }
}
