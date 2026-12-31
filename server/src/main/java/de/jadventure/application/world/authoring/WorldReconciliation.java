package de.jadventure.application.world.authoring;

import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

/**
 * Reconcile base, active and proposed offline worlds by stable definition identity.
 *
 * <p>Track each definition by its authoring UUID, including when its address changes. Reconcile disjoint edits to its
 * data paths and report conflicts when the same input changed incompatibly. Return a checked candidate for a separate
 * publication decision.</p>
 */
final class WorldReconciliation {
    /** Distinguish an absent field from an explicitly represented null attribute. */
    private static final Object ABSENT = new Object();

    /** Prevent instantiation. */
    private WorldReconciliation() {
    }

    /**
     * Combine independent changes against a previous approved state and validate the resulting graph.
     * @param base saved common source world
     * @param active currently effective edition
     * @param candidate checked proposed changes
     * @return complete merged proposed world
     * @throws IOException if a conflict or unresolved reference prevents a common edition
     */
    static WorldCatalog combine(WorldCatalog base, WorldCatalog active, WorldCatalog candidate) throws IOException {
        if (!base.identity().equals(active.identity()) || !base.identity().equals(candidate.identity())) {
            throw new IOException("Base, active world and candidate must carry the same world UUID");
        }
        var before = index(base.definitions(), WorldDefinition::identity);
        var current = index(active.definitions(), WorldDefinition::identity);
        var proposed = index(candidate.definitions(), WorldDefinition::identity);
        var identifiers = new TreeSet<>(before.keySet());
        identifiers.addAll(current.keySet());
        identifiers.addAll(proposed.keySet());
        var definitions = new ArrayList<WorldDefinition>();
        for (UUID id : identifiers) {
            WorldDefinition merged = combine(before.get(id), current.get(id), proposed.get(id), id);
            if (merged != null) {
                definitions.add(merged);
            }
        }
        var merged = new WorldCatalog(active.identity(), definitions, media(base, active, candidate));
        WorldBalance.checkPublication(active, merged);
        return merged;
    }

    /**
     * Resolve one identity, merging object-valued attributes when all editions retain it.
     * @param base saved ancestor entry, if present
     * @param active current entry, if present
     * @param candidate proposed entry, if present
     * @param id stable authoring identity used in conflicts
     * @return merged entry, or null after an uncontested removal
     * @throws IOException if edits overlap inconsistently
     */
    private static WorldDefinition combine(WorldDefinition base, WorldDefinition active, WorldDefinition candidate, UUID id)
            throws IOException {
        if (Objects.equals(active, candidate) || Objects.equals(candidate, base)) {
            return active;
        }
        if (Objects.equals(active, base)) {
            return candidate;
        }
        if (base == null || active == null || candidate == null) {
            throw new IOException("Conflicting definition presence for " + id);
        }
        String label = base.address().value() + " (" + id + ")";
        var address = choose(base.address(), active.address(), candidate.address(), label + ".id");
        var origin = choose(base.origin(), active.origin(), candidate.origin(), label + ".origin");
        var license = choose(base.license(), active.license(), candidate.license(), label + ".license");
        var references = choose(base.media(), active.media(), candidate.media(), label + ".media");
        var attributes = fields(base.attributes(), active.attributes(), candidate.attributes(), label);
        return new WorldDefinition(address, id, origin, license, references, attributes);
    }

    /**
     * Merge independent nested edits while treating each list as an ordered unit.
     * @param base earlier attribute fields
     * @param active active attributes
     * @param candidate proposed attributes
     * @param label full path for diagnostics
     * @return all merged fields
     * @throws IOException if different changes claim the same field or list
     */
    private static AttributeMap fields(AttributeMap base, AttributeMap active, AttributeMap candidate, String label) throws IOException {
        var keys = new TreeSet<>(base.values().keySet());
        keys.addAll(active.values().keySet());
        keys.addAll(candidate.values().keySet());
        var result = new TreeMap<String, Object>();
        for (String key : keys) {
            Object a = base.values().getOrDefault(key, ABSENT);
            Object b = active.values().getOrDefault(key, ABSENT);
            Object c = candidate.values().getOrDefault(key, ABSENT);
            String path = label + "." + key;
            Object value = a instanceof AttributeMap first && b instanceof AttributeMap second && c instanceof AttributeMap third
                    ? fields(first, second, third, path) : choose(a, b, c, path);
            if (value != ABSENT) {
                result.put(key, value);
            }
        }
        return new AttributeMap(result);
    }

    /**
     * Resolve a scalar, list or immutable authoring metadata field by its exact baseline value.
     * @param base shared ancestor value
     * @param active current value
     * @param candidate proposed value
     * @param label field label for explicit conflict resolution
     * @param <T> compared value type
     * @return the shared or independently changed value
     * @throws IOException if both sides changed to different values
     */
    private static <T> T choose(T base, T active, T candidate, String label) throws IOException {
        if (Objects.equals(active, candidate) || Objects.equals(candidate, base)) {
            return active;
        }
        if (Objects.equals(active, base)) {
            return candidate;
        }
        throw new IOException("Conflicting edit at " + label);
    }

    /**
     * Merge checked media by filename and recorded provenance, which binds the exact file bytes.
     * @param base saved source media
     * @param active active media
     * @param candidate proposed media
     * @return whole verified media files selected from one of the checked worlds
     * @throws IOException if a filename has conflicting contents or rights metadata
     */
    private static List<WorldMedia> media(WorldCatalog base, WorldCatalog active, WorldCatalog candidate) throws IOException {
        var before = index(base.media(), WorldMedia::name);
        var current = index(active.media(), WorldMedia::name);
        var proposed = index(candidate.media(), WorldMedia::name);
        var names = new TreeSet<>(before.keySet());
        names.addAll(current.keySet());
        names.addAll(proposed.keySet());
        var result = new ArrayList<WorldMedia>();
        for (String name : names) {
            var a = evidence(before.get(name));
            var b = evidence(current.get(name));
            var c = evidence(proposed.get(name));
            var selected = choose(a, b, c, "media/" + name);
            if (selected != null) {
                result.add(selected.equals(b) ? current.get(name) : proposed.get(name));
            }
        }
        return List.copyOf(result);
    }

    /**
     * Use evidence rather than byte-array object identity for already verified media.
     * @param media checked local file, if it exists in this edition
     * @return immutable evidence or null for absence
     */
    private static AttributeMap evidence(WorldMedia media) {
        return media == null ? null : media.evidence();
    }

    /**
     * Index already validated unique entries for one edition.
     * @param values immutable catalogue elements
     * @param identity extractor for their stable key
     * @param <K> key type
     * @param <V> element type
     * @return entries by their unique key
     */
    private static <K, V> Map<K, V> index(List<V> values, Function<V, K> identity) {
        var indexed = new HashMap<K, V>();
        values.forEach(value -> indexed.put(identity.apply(value), value));
        return indexed;
    }
}
