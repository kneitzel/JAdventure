package de.jadventure.world.content.exchange;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** Compares a checked package and its common basis with the current authors' definitions. */
public final class ContentMerge {
    /** Name of the immutable definition revision field. */
    private static final String REVISION = "revision";

    /** Utility class. */
    private ContentMerge() {}

    /**
     * @param id definition identity, or world identity for a media conflict
     * @param field field path, {@code $path} for a file move or {@code $definition} for the whole definition
     * @param base common starting value, null when absent
     * @param current current value, null when absent
     * @param incoming value from the package, null when absent
     */
    public record Conflict(UUID id, String field, JsonNode base, JsonNode current, JsonNode incoming) {
        /** Copies supplied JSON values into the conflict. */
        public Conflict {
            base = copy(base);
            current = copy(current);
            incoming = copy(incoming);
        }

        /** @return an independent copy of the starting value, or null */
        @Override public JsonNode base() { return copy(base); }

        /** @return an independent copy of the current value, or null */
        @Override public JsonNode current() { return copy(current); }

        /** @return an independent copy of the incoming value, or null */
        @Override public JsonNode incoming() { return copy(incoming); }
    }

    /** Sides offered for an actual conflict in a checked comparison. */
    public enum Choice {
        /** Common exported value. */ BASE,
        /** Currently active value. */ CURRENT,
        /** Locally submitted value. */ INCOMING
    }

    /** @param id stable definition or world identity @param field conflict label emitted by this comparison */
    public record Address(UUID id,String field) {}

    /** @param selected author choices @param pending remaining conflicts @param used exact choices consumed */
    private record Decisions(Map<Address,Choice> selected,List<Conflict> pending,Set<Address> used) {
        /** @param id conflict identity @param field conflict address @param base common value
         * @param current active value @param incoming submitted value @return chosen value or provisional active value */
        JsonNode choose(UUID id,String field,JsonNode base,JsonNode current,JsonNode incoming) {
            var key=new Address(id,field);
            var choice=selected.get(key);
            if (choice==null) {
                pending.add(new Conflict(id,field,base,current,incoming));
                return current;
            }
            used.add(key);
            return switch (choice) {
                case BASE -> base;
                case CURRENT -> current;
                case INCOMING -> incoming;
            };
        }
    }

    /**
     * @param definitions complete candidate definitions, with conflicted definitions kept at their current value
     * @param conflicts competing edits requiring a decision
     * @param removals unchanged current definitions eligible for removal
     * @param problems invalid revisions, paths, references or confirmations
     * @param media candidate metadata for checked runtime files
     */
    public record Plan(List<WorldProject.Definition> definitions, List<Conflict> conflicts,
                       List<WorldProject.Definition> removals, List<String> problems,
                       List<ContentPackage.Media> media) {
        /** Freezes the preview lists. */
        public Plan {
            definitions = List.copyOf(definitions);
            conflicts = List.copyOf(conflicts);
            removals = List.copyOf(removals);
            problems = List.copyOf(problems);
            media = List.copyOf(media);
        }

        /**
         * Unconfirmed removals leave their original definitions in the candidate.
         * @return whether the candidate has no outstanding validation problems or conflicts
         */
        public boolean ready() { return conflicts.isEmpty() && problems.isEmpty(); }
    }

    /**
     * Compares full snapshots with a full or partial incoming package on the same basis.
     * @param base full common starting snapshot
     * @param current full current snapshot
     * @param incoming proposed full or partial package
     * @param confirmedRemovals identities explicitly approved for removal
     * @return candidate, conflicts, possible removals and validation problems
     * @throws IllegalArgumentException if editions cannot be compared or their indexes are invalid
     */
    public static Plan compare(ContentPackage.Edition base, ContentPackage.Edition current,
                               ContentPackage.Edition incoming, Set<UUID> confirmedRemovals) {
        return compare(base,current,incoming,confirmedRemovals,Map.of());
    }

    /** @param base checked exported basis @param current current full edition @param incoming offline edition
     * @param confirmedRemovals exact acknowledged deletion offers @param choices decisions for actual conflicts
     * @return prospective complete edition and unresolved findings */
    public static Plan compare(ContentPackage.Edition base,ContentPackage.Edition current,ContentPackage.Edition incoming,
                               Set<UUID> confirmedRemovals,Map<Address,Choice> choices) {
        if (base.mode() != ContentPackage.Mode.FULL || current.mode() != ContentPackage.Mode.FULL)
            throw new IllegalArgumentException("base and current editions must be full snapshots");
        if (!base.world().equals(incoming.world()) || !base.world().equals(current.world()))
            throw new IllegalArgumentException("editions belong to different worlds");
        if (!base.fingerprint().equals(incoming.baseFingerprint()))
            throw new IllegalArgumentException("incoming edition does not name this base fingerprint");

        var starting = index(base);
        var active = index(current);
        var proposed = index(incoming);
        var identities = new TreeSet<>(starting.keySet());
        identities.addAll(active.keySet());
        identities.addAll(proposed.keySet());

        var candidate = new ArrayList<WorldProject.Definition>();
        var conflicts = new ArrayList<Conflict>();
        var decisions=new Decisions(Map.copyOf(choices),conflicts,new HashSet<>());
        var removals = new ArrayList<WorldProject.Definition>();
        var problems = new ArrayList<String>();
        for (UUID id : identities) {
            var original = starting.get(id);
            var existing = active.get(id);
            var offered = proposed.get(id);
            WorldProject.Definition selected = existing;
            boolean currentValid = validRevision(original, existing, problems);
            boolean incomingValid = validRevision(original, offered, problems);
            if (currentValid && incomingValid) {
                if (offered != null) {
                    selected = merge(id, original, existing, offered, decisions, problems);
                    if (selected==null && existing!=null) {
                        removals.add(existing);
                        if (!confirmedRemovals.contains(id)) selected=existing;
                    }
                } else if (incoming.mode() == ContentPackage.Mode.FULL && original != null && existing != null) {
                    var value=same(original,existing)?null:decisions.choose(id,"$definition",
                            definitionValue(original),definitionValue(existing),null);
                    if (value==null) {
                        removals.add(existing);
                        if (confirmedRemovals.contains(id)) selected=null;
                    } else if (value.equals(definitionValue(original))) selected=original;
                }
            }
            if (selected != null) candidate.add(selected);
        }

        var eligible = new HashSet<UUID>();
        for (var removal : removals) eligible.add(removal.id());
        for (var confirmed : new TreeSet<>(confirmedRemovals)) {
            if (!eligible.contains(confirmed))
                problems.add("removal confirmation does not match an offered definition: " + confirmed);
        }

        candidate.sort(Comparator.comparing(WorldProject.Definition::path));
        removals.sort(Comparator.comparing(WorldProject.Definition::path));
        var media = mergeMedia(base, current, incoming, decisions, problems);
        for (var selection:choices.keySet()) if (!decisions.used().contains(selection))
            problems.add("conflict selection does not match the candidate: "+selection.field());
        if (conflicts.isEmpty() && problems.isEmpty()) validate(candidate, media, problems);
        return new Plan(candidate, conflicts, removals, problems, media);
    }

    /**
     * @param edition source of definitions
     * @return identity index
     * @throws IllegalArgumentException if an identity is duplicated or the world manifest is inconsistent
     */
    private static Map<UUID, WorldProject.Definition> index(ContentPackage.Edition edition) {
        var index = new LinkedHashMap<UUID, WorldProject.Definition>();
        int manifests = 0;
        for (var definition : edition.definitions()) {
            if (index.putIfAbsent(definition.id(), definition) != null)
                throw new IllegalArgumentException("duplicate definition identity: " + definition.id());
            if (definition.kind() == WorldProject.Kind.WORLD) {
                if (!definition.id().equals(edition.world()))
                    throw new IllegalArgumentException("World.json identity differs from edition");
                manifests++;
            }
        }
        if (edition.mode() == ContentPackage.Mode.FULL && manifests != 1)
            throw new IllegalArgumentException("a full edition must include exactly one World.json");
        return index;
    }

    /**
     * @param base common starting definition, possibly absent
     * @param branch definition from one branch, possibly absent
     * @param problems validation message collector
     * @return whether the branch can be compared with the basis
     */
    private static boolean validRevision(WorldProject.Definition base, WorldProject.Definition branch,
                                         List<String> problems) {
        if (base == null || branch == null) return true;
        if (base.kind() != branch.kind()) {
            problems.add(branch.path() + ": definition changes kind under the same UUID");
            return false;
        }
        if (branch.revision() < base.revision()) {
            problems.add(branch.path() + ": definition revision precedes the base");
            return false;
        }
        if (branch.revision() == base.revision() && !body(base).equals(body(branch))) {
            problems.add(branch.path() + ": definition revision must advance when the content changes");
            return false;
        }
        return true;
    }

    /**
     * @param id definition under comparison
     * @param base common starting definition, possibly absent
     * @param current current definition, possibly absent
     * @param incoming offered definition
     * @param decisions competing edits and chosen values
     * @param problems invalid prospective revisions
     * @return resulting definition, possibly absent
     */
    private static WorldProject.Definition merge(UUID id, WorldProject.Definition base, WorldProject.Definition current,
                                                 WorldProject.Definition incoming, Decisions decisions,
                                                 List<String> problems) {
        if (base == null && current == null) return incoming;
        if (current == null && same(base, incoming)) return null;
        if (current != null && same(current, incoming))
            return current.revision() >= incoming.revision() ? current : incoming;
        if (base == null || current == null) {
            var value=decisions.choose(id,"$definition",definitionValue(base),definitionValue(current),definitionValue(incoming));
            if (value==null) return null;
            if (value.equals(definitionValue(incoming))) return incoming;
            if (value.equals(definitionValue(base))) return base;
            return current;
        }

        int before = decisions.pending().size();
        var path = mergeValue(id, "$path", TextNode.valueOf(base.path()), TextNode.valueOf(current.path()),
                TextNode.valueOf(incoming.path()), decisions);
        var currentBody = body(current);
        var incomingBody = body(incoming);
        var merged = (ObjectNode) mergeValue(id, "", body(base), currentBody, incomingBody, decisions);
        if (before != decisions.pending().size()) return current;
        String destination = path.textValue();
        if (merged.equals(currentBody)) {
            return destination.equals(current.path()) ? current :
                    new WorldProject.Definition(current.kind(), id, current.revision(), destination, current.data());
        }
        if (merged.equals(incomingBody) && incoming.revision() > current.revision()) {
            return destination.equals(incoming.path()) ? incoming :
                    new WorldProject.Definition(incoming.kind(), id, incoming.revision(), destination, incoming.data());
        }
        long last = Math.max(current.revision(), incoming.revision());
        if (last == Long.MAX_VALUE) {
            problems.add(current.path() + ": no definition revision available for the merged content");
            return current;
        }
        long revision = last + 1;
        return new WorldProject.Definition(base.kind(), id, revision, destination, merged.put(REVISION, revision));
    }

    /**
     * @param id definition identity for conflict reporting
     * @param field location inside the definition or its path
     * @param base common starting value, null when absent
     * @param current current value, null when absent
     * @param incoming package value, null when absent
     * @param decisions competing edits and chosen values
     * @return selected value, null for absence
     */
    private static JsonNode mergeValue(UUID id, String field, JsonNode base, JsonNode current, JsonNode incoming,
                                       Decisions decisions) {
        if (Objects.equals(current, incoming) || Objects.equals(base, incoming)) return current;
        if (Objects.equals(base, current)) return incoming;
        if (current != null && incoming != null) {
            if ((base == null || base.isObject()) && current.isObject() && incoming.isObject()) {
                var fields = new TreeSet<String>();
                if (base != null) base.propertyStream().forEach(entry -> fields.add(entry.getKey()));
                current.propertyStream().forEach(entry -> fields.add(entry.getKey()));
                incoming.propertyStream().forEach(entry -> fields.add(entry.getKey()));
                var result = JsonNodeFactory.instance.objectNode();
                for (String name : fields) {
                    var value = mergeValue(id, child(field, name), base == null ? null : base.get(name),
                            current.get(name), incoming.get(name), decisions);
                    if (value != null) result.set(name, value);
                }
                return result;
            }
            if (aligned(base, current, incoming)) {
                var result = JsonNodeFactory.instance.arrayNode(base.size());
                for (int i = 0; i < base.size(); i++)
                    result.add(mergeValue(id, field + "[" + i + "]", base.get(i), current.get(i), incoming.get(i), decisions));
                return result;
            }
        }
        return decisions.choose(id,field,base,current,incoming);
    }

    /**
     * @param base common starting array or other value
     * @param current current value
     * @param incoming incoming value
     * @return whether these arrays have corresponding positions and unchanged local keys
     */
    private static boolean aligned(JsonNode base, JsonNode current, JsonNode incoming) {
        if (base == null || !base.isArray() || !current.isArray() || !incoming.isArray() ||
                base.size() != current.size() || base.size() != incoming.size()) return false;
        for (int i = 0; i < base.size(); i++) {
            var key = base.get(i).path("key");
            if (!key.equals(current.get(i).path("key")) || !key.equals(incoming.get(i).path("key"))) return false;
        }
        return true;
    }

    /**
     * @param parent parent field path
     * @param name JSON property name
     * @return child path preserving punctuation in property names
     */
    private static String child(String parent, String name) {
        if (!name.matches("[A-Za-z_][A-Za-z0-9_-]*")) return parent + "[" + TextNode.valueOf(name) + "]";
        return parent.isEmpty() ? name : parent + "." + name;
    }

    /**
     * @param first starting definition
     * @param second candidate definition
     * @return whether their kind, authored fields and paths are equal regardless of revision
     */
    private static boolean same(WorldProject.Definition first, WorldProject.Definition second) {
        return first.kind() == second.kind() && first.path().equals(second.path()) && body(first).equals(body(second));
    }

    /**
     * @param definition any source definition
     * @return authored fields without their revision envelope
     */
    private static ObjectNode body(WorldProject.Definition definition) {
        var result = definition.data();
        result.remove(REVISION);
        return result;
    }

    /**
     * @param definition any source definition or absent
     * @return full conflict value including its file path, or absent
     */
    private static JsonNode definitionValue(WorldProject.Definition definition) {
        return definition == null ? null : definition.data().put("$path", definition.path());
    }

    /**
     * @param value JSON data or absent
     * @return independently editable JSON data or absent
     */
    private static JsonNode copy(JsonNode value) { return value == null ? null : value.deepCopy(); }

    /**
     * @param candidate complete internally consistent merged definitions
     * @param media metadata carried by the candidate editions
     * @param problems validation message collector
     */
    private static void validate(List<WorldProject.Definition> candidate, List<ContentPackage.Media> media,
                                 List<String> problems) {
        try {
            var graph = ContentGraph.check(WorldProject.fromDefinitions(candidate));
            problems.addAll(graph.problems());
            if (!problems.isEmpty()) return;

            var assets = new LinkedHashMap<String, ContentPackage.Media>();
            for (var entry : media) assets.put(entry.path(), entry);
            for (var reference : ContentPackage.mediaReferences(candidate, graph).entrySet()) {
                var asset = assets.get(reference.getKey());
                if (asset == null) problems.add(reference.getKey() + ": missing approved media");
                else if (!reference.getValue().isEmpty() && !reference.getValue().equals(asset.sha256()))
                    problems.add(asset.path() + ": merged model origin does not match the approved media digest");
            }
        } catch (IOException invalid) {
            problems.addAll(invalid.getMessage().lines().toList());
        }
    }

    /**
     * Compare approved media records as indivisible entries. A missing entry omits transport of the media.
     * @param base common starting snapshot
     * @param current current snapshot
     * @param incoming offered package
     * @param decisions competing records and chosen values
     * @param problems invalid candidate media paths
     * @return metadata for current and explicitly supplied media
     */
    private static List<ContentPackage.Media> mergeMedia(ContentPackage.Edition base, ContentPackage.Edition current,
                                                         ContentPackage.Edition incoming, Decisions decisions,
                                                         List<String> problems) {
        var starting = mediaIndex(base);
        var selected = mediaIndex(current);
        for (var offered : mediaIndex(incoming).values()) {
            var existing = selected.get(offered.path());
            var original = starting.get(offered.path());
            if (Objects.equals(original, offered) || Objects.equals(existing, offered)) continue;
            if (Objects.equals(original, existing)) {
                selected.put(offered.path(), offered);
            } else {
                var value=decisions.choose(base.world(),child("$media",offered.path()),
                        mediaValue(original),mediaValue(existing),mediaValue(offered));
                if (value==null) selected.remove(offered.path());
                else if (value.equals(mediaValue(offered))) selected.put(offered.path(),offered);
                else if (value.equals(mediaValue(original))) selected.put(offered.path(),original);
            }
        }
        var portablePaths = new HashSet<String>();
        var media = selected.values().stream().sorted(Comparator.comparing(ContentPackage.Media::path)).toList();
        for (var entry : media) {
            var portable = Normalizer.normalize(entry.path(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
            if (!portablePaths.add(portable)) problems.add(entry.path() + ": duplicate or platform-dependent media path");
        }
        return media;
    }

    /**
     * @param edition edition with approved media records
     * @return records by portable path spelling
     * @throws IllegalArgumentException if a media path is repeated in the edition
     */
    private static Map<String, ContentPackage.Media> mediaIndex(ContentPackage.Edition edition) {
        var paths = new LinkedHashMap<String, ContentPackage.Media>();
        for (var media : edition.media()) {
            if (paths.putIfAbsent(media.path(), media) != null)
                throw new IllegalArgumentException("duplicate media path: " + media.path());
        }
        return paths;
    }

    /**
     * @param media approved metadata or null
     * @return comparable data for a media conflict or null
     */
    private static JsonNode mediaValue(ContentPackage.Media media) {
        return media == null ? null : JsonNodeFactory.instance.objectNode()
                .put("path", media.path()).put("sha256", media.sha256()).put("size", media.size());
    }
}
