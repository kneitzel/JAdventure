package org.jadv.server.content.release;

import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject.Definition;
import de.jadventure.world.content.WorldProject.Kind;
import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** Plans when units of authored changes become eligible to replace their active definitions. */
public final class WorldActivation {
    /** Boundary at which dependent changes can safely become eligible together. */
    public enum Point {
        /** Eligible when the confirmed release is recorded. */
        IMMEDIATE,
        /** Eligible for the next new dialogue, with earlier conversations still pinned. */
        NEXT_DIALOGUE,
        /** Eligible for subsequent NPC creation. */
        NEXT_SPAWN,
        /** Eligible when the relevant level can be reloaded safely. */
        NEXT_LEVEL_LOAD,
        /** Eligible at a common world restart. */
        RESTART
    }

    /**
     * @param point common activation boundary
     * @param definitions identities whose revised definitions or removals take effect together
     */
    public record Group(Point point, Set<UUID> definitions) {
        /**
         * Takes an immutable copy of the identities.
         * @param point common activation boundary
         * @param definitions identities to replace or remove together
         */
        public Group {
            Objects.requireNonNull(point);
            definitions = Set.copyOf(definitions);
            if (definitions.isEmpty()) throw new IllegalArgumentException("activation group is empty");
        }
    }

    /**
     * @param groups independent groups in activation order
     */
    public record Plan(List<Group> groups) {
        /**
         * Takes an immutable copy of the activation sequence.
         * @param groups groups sorted by their eligibility boundaries
         */
        public Plan {
            groups = List.copyOf(groups);
        }
    }

    /** Utility class. */
    private WorldActivation() {}

    /**
     * Computes the earliest common boundary for each dependency group and checks the intermediate catalogues.
     * @param current active catalogue
     * @param candidate checked release contents
     * @return disjoint groups of changed identities
     * @throws IOException if a catalogue or an intermediate state would be invalid
     */
    static Plan plan(WorldProject current, WorldProject candidate) throws IOException {
        sameWorld(current, candidate);
        ContentGraph before = check(current);
        ContentGraph after = check(candidate);
        var old = index(current);
        var next = index(candidate);
        var changed = new TreeSet<>(old.keySet());
        changed.addAll(next.keySet());
        changed.removeIf(id -> Objects.equals(old.get(id), next.get(id)));

        var links = new HashMap<UUID, Set<UUID>>();
        var components = new Components();
        for (UUID id : changed) components.add(id);
        var universe = new HashSet<>(old.keySet());
        universe.addAll(next.keySet());
        for (UUID id : universe) {
            var previous = before.directDependencies(id);
            var proposed = after.directDependencies(id);
            var all = new HashSet<>(previous);
            all.addAll(proposed);
            links.put(id, all);
            if (!changed.contains(id) && !previous.equals(proposed)) {
                var rebound = new HashSet<>(all);
                rebound.removeIf(target -> previous.contains(target) && proposed.contains(target));
                components.join(rebound);
            }
        }
        joinReusedPaths(old, next, components);
        if (!locale(current).equals(locale(candidate))) components.join(changed);
        Map<UUID, Set<UUID>> users = reverse(links);
        for (UUID id : changed) {
            var dependencies = reachable(id, links);
            dependencies.add(id);
            components.join(dependencies);
        }

        Map<UUID, Set<UUID>> batches = new LinkedHashMap<>();
        for (UUID id : changed) {
            batches.computeIfAbsent(components.root(id), ignored -> new LinkedHashSet<>()).add(id);
        }
        var groups = new ArrayList<Group>();
        var world=candidate.definitions().getFirst().id();
        boolean balanceChanged=!Objects.equals(balanceIdentity(current),balanceIdentity(candidate));
        for (var batch : batches.values()) {
            Point available=balanceChanged && batch.contains(world)?Point.RESTART:Point.IMMEDIATE;
            for (UUID id : batch) {
                available = later(available, later(point(old.get(id)), point(next.get(id))));
                if (model(old.get(id)) || model(next.get(id))) {
                    available = later(available, modelPoint(id, users, old, next));
                }
            }
            groups.add(new Group(available, batch));
        }
        groups.sort(Comparator.comparing(Group::point));
        checkStages(current, candidate, groups);
        return new Plan(groups);
    }

    /** @param project checked catalogue
     * @return the selected balancing identity regardless of its reference spelling */
    private static UUID balanceIdentity(WorldProject project) {
        var link=project.definitions().getFirst().data().path("balance");
        return link.isTextual()?project.resolve(Kind.BALANCING,link.textValue()).definition().id():null;
    }

    /**
     * Checks the exact mixed catalogue immediately before applying one group.
     * @param current definitions still in effect at the activation boundary
     * @param candidate definitions retained for the confirmed release
     * @param group group ready to activate
     * @return checked catalogue for subsequent consumers
     * @throws IOException if applying the group would make the catalogue inconsistent
     */
    static WorldProject apply(WorldProject current, WorldProject candidate, Group group) throws IOException {
        sameWorld(current, candidate);
        return combined(current, candidate, group.definitions);
    }

    /**
     * @param current catalogue before activation
     * @param candidate confirmed release
     * @param groups independent groups in increasing activation scope
     * @throws IOException if an intermediate catalogue would be inconsistent
     */
    private static void checkStages(WorldProject current, WorldProject candidate, List<Group> groups) throws IOException {
        for (Point point : Point.values()) {
            var ready = new HashSet<UUID>();
            groups.stream().filter(group -> group.point == point).forEach(group -> ready.addAll(group.definitions));
            if (!ready.isEmpty()) {
                try {
                    current = combined(current, candidate, ready);
                } catch (IOException problem) {
                    throw new IOException("unsafe activation at " + point + "\n" + problem.getMessage(), problem);
                }
            }
        }
    }

    /**
     * @param current active catalogue
     * @param candidate confirmed release
     * @param changes only the identities admitted at this boundary
     * @return checked mixed catalogue
     * @throws IOException if a requested change or resulting catalogue is invalid
     */
    private static WorldProject combined(WorldProject current, WorldProject candidate, Set<UUID> changes)
            throws IOException {
        var retained = index(current);
        var next = index(candidate);
        for (UUID id : changes) {
            Definition definition = next.get(id);
            if (definition == null) {
                if (retained.remove(id) == null) throw new IOException("unknown activation identity " + id);
            } else {
                retained.put(id, definition);
            }
        }
        var mixed = WorldProject.fromDefinitions(List.copyOf(retained.values()));
        check(mixed);
        return mixed;
    }

    /**
     * @param current active catalogue
     * @param candidate confirmed release
     * @throws IOException if the catalogues do not describe the same world
     */
    private static void sameWorld(WorldProject current, WorldProject candidate) throws IOException {
        if (!current.definitions().getFirst().id().equals(candidate.definitions().getFirst().id())) {
            throw new IOException("activation requires catalogues of the same world");
        }
    }

    /**
     * @param project checked source definitions
     * @return default language of its manifest
     */
    private static String locale(WorldProject project) {
        return project.definitions().getFirst().data().path("defaultLocale").asText();
    }

    /**
     * @param project source catalogue
     * @return mutable lookup indexed by stable identity
     */
    private static Map<UUID, Definition> index(WorldProject project) {
        Map<UUID, Definition> result = new HashMap<>();
        for (var definition : project.definitions()) result.put(definition.id(), definition);
        return result;
    }

    /**
     * @param project source catalogue
     * @return graph of the supplied definitions
     * @throws IOException if a referenced definition or effective field is unusable
     */
    private static ContentGraph check(WorldProject project) throws IOException {
        var graph = ContentGraph.check(project);
        var problems = graph.problems();
        if (!problems.isEmpty()) throw new IOException(String.join("\n", problems));
        return graph;
    }

    /**
     * @param current definitions before activation
     * @param candidate confirmed replacements
     * @param components groups to unite when a path changes ownership
     */
    private static void joinReusedPaths(Map<UUID, Definition> current, Map<UUID, Definition> candidate,
                                        Components components) {
        var owners = new HashMap<String, UUID>();
        current.forEach((id, definition) -> owners.put(pathKey(definition.path()), id));
        candidate.forEach((id, definition) -> {
            UUID former = owners.get(pathKey(definition.path()));
            if (former != null && !former.equals(id)) components.join(Set.of(former, id));
        });
    }

    /**
     * @param path original authored path
     * @return portable key following the world-project path rules
     */
    private static String pathKey(String path) {
        return Normalizer.normalize(path, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    /**
     * @param links outgoing dependencies per identity
     * @return incoming dependencies per identity
     */
    private static Map<UUID, Set<UUID>> reverse(Map<UUID, Set<UUID>> links) {
        Map<UUID, Set<UUID>> users = new HashMap<>();
        links.forEach((source, targets) -> targets.forEach(target ->
                users.computeIfAbsent(target, ignored -> new HashSet<>()).add(source)));
        return users;
    }

    /**
     * @param id root identity
     * @param links edges to follow in their given direction
     * @return all identities reached by following those edges
     */
    private static Set<UUID> reachable(UUID id, Map<UUID, Set<UUID>> links) {
        var found = new HashSet<UUID>();
        var next = new ArrayDeque<UUID>();
        next.add(id);
        while (!next.isEmpty()) {
            UUID visit = next.removeFirst();
            if (found.add(visit)) next.addAll(links.getOrDefault(visit, Set.of()));
        }
        return found;
    }

    /**
     * @param definition version before or after a change, or null if absent
     * @return configured eligibility point for the authored kind
     */
    private static Point point(Definition definition) {
        if (definition == null) return Point.IMMEDIATE;
        if (definition.kind() == Kind.FEATURES) {
            return switch (definition.data().path("kind").asText()) {
                case "dialog" -> Point.NEXT_DIALOGUE;
                case "npc", "model" -> Point.NEXT_SPAWN;
                case "terrain", "map", "chunk", "level", "encounter" -> Point.NEXT_LEVEL_LOAD;
                case "balancing" -> Point.RESTART;
                default -> Point.IMMEDIATE;
            };
        }
        return switch (definition.kind()) {
            case DIALOGS -> Point.NEXT_DIALOGUE;
            case MODELS, NPCS -> Point.NEXT_SPAWN;
            case TERRAIN, MAPS, CHUNKS, LEVELS, ENCOUNTERS -> Point.NEXT_LEVEL_LOAD;
            case BALANCING -> Point.RESTART;
            default -> Point.IMMEDIATE;
        };
    }

    /**
     * @param definition version before or after a change
     * @return whether the definition supplies a reusable model directly or through a feature
     */
    private static boolean model(Definition definition) {
        return definition != null && (definition.kind() == Kind.MODELS || definition.kind() == Kind.FEATURES
                && definition.data().path("kind").asText().equals("model"));
    }

    /**
     * @param id changed model definition or overlay
     * @param users incoming dependency edges
     * @param old previous definitions
     * @param next replacement definitions
     * @return level-load boundary for static geometry, otherwise the spawn boundary
     */
    private static Point modelPoint(UUID id, Map<UUID, Set<UUID>> users, Map<UUID, Definition> old,
                                    Map<UUID, Definition> next) {
        var seen = new HashSet<UUID>();
        var pending = new ArrayDeque<>(users.getOrDefault(id, Set.of()));
        while (!pending.isEmpty()) {
            UUID user = pending.removeFirst();
            if (!seen.add(user)) continue;
            for (var source : List.of(old.getOrDefault(user, next.get(user)), next.getOrDefault(user, old.get(user)))) {
                if (source.kind() == Kind.MAPS || source.kind() == Kind.CHUNKS) return Point.NEXT_LEVEL_LOAD;
                if (model(source)) pending.addAll(users.getOrDefault(user, Set.of()));
            }
        }
        return Point.NEXT_SPAWN;
    }

    /**
     * @param left one required activation boundary
     * @param right another required activation boundary
     * @return first common boundary covering both requirements
     */
    private static Point later(Point left, Point right) {
        return left.compareTo(right) >= 0 ? left : right;
    }

    /** Index of connected sets of changed identities. */
    private static final class Components {
        /** Parent identity toward each group's minimum identity. */
        private final Map<UUID, UUID> parents = new HashMap<>();

        /**
         * @param id changed definition to initialize as its own group
         */
        private void add(UUID id) {
            parents.put(id, id);
        }

        /**
         * @param id changed definition
         * @return stable representative for the definition's current group
         */
        private UUID root(UUID id) {
            UUID cursor = id;
            while (!parents.get(cursor).equals(cursor)) cursor = parents.get(cursor);
            parents.put(id, cursor);
            return cursor;
        }

        /**
         * @param candidates identities from a dependency chain or ownership change
         */
        private void join(Set<UUID> candidates) {
            UUID representative = null;
            for (UUID candidate : candidates) {
                if (!parents.containsKey(candidate)) continue;
                UUID other = root(candidate);
                if (representative == null || representative.equals(other)) {
                    representative = other;
                } else if (representative.compareTo(other) < 0) {
                    parents.put(other, representative);
                } else {
                    parents.put(representative, other);
                    representative = other;
                }
            }
        }
    }
}
