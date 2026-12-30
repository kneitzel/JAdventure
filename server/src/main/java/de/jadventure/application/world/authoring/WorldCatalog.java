package de.jadventure.application.world.authoring;

import de.jadventure.application.world.ObjectManagement;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.Store;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.EquipmentValuation;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.craft.CraftRecipe;
import de.jadventure.business.world.craft.GatheringSite;
import de.jadventure.business.world.craft.WorkDefinition;
import de.jadventure.business.world.dungeon.RunCatalog;
import de.jadventure.business.world.trade.Market;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.quest.QuestCatalog;
import de.jadventure.business.world.quest.QuestDefinition;
import de.jadventure.model.world.AttributeMap;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Validate a complete offline set of definitions and expose the resolved snapshots.
 *
 * <p>Construct a catalog from one world identity and its definitions and media. Validation checks identities and
 * references together and restores definitions through the server's ordinary persistence contract. A successful catalog
 * supplies the complete definition set used for previews and imports.</p>
 *
 * <p>{@link WorldFolder} owns the manifest layout and filesystem validation. {@link WorldPublication} owns activation
 * and saved-state compatibility.</p>
 */
@Getter
@Accessors(fluent = true)
final class WorldCatalog {
    /** Identity of the offline project, retained by import into it. */
    private final UUID identity;
    /** Definitions ordered by their typed addresses. */
    private final List<WorldDefinition> definitions;
    /** Media ordered by their names. */
    private final List<WorldMedia> media;
    /** Checked attributes flattened for the original V2 definition constructors. */
    private final java.util.Map<String, AttributeMap> resolved;

    /**
     * Index and validate a world without access to bundled data or existing saves.
     * @param identity project identity recorded by the author
     * @param definitions manifest declarations and their attributes
     * @param media verified media and evidence
     * @throws IOException if a definition, reference or startup is invalid
     */
    WorldCatalog(UUID identity, List<WorldDefinition> definitions, List<WorldMedia> media) throws IOException {
        this.identity = identity;
        var addresses = new TreeMap<WorldAddress, WorldDefinition>();
        var identities = new HashMap<UUID, WorldAddress>();
        var files = new TreeMap<String, WorldMedia>();
        for (WorldMedia resource : media) {
            if (files.putIfAbsent(resource.name(), resource) != null) {
                throw new IOException("Duplicate media name: " + resource.name());
            }
        }
        if (media.stream().mapToLong(WorldMedia::byteCount).sum() > WorldMedia.MAX_TOTAL_BYTES) {
            throw new IOException("Total media exceeds 64 MiB");
        }
        for (WorldDefinition definition : definitions) {
            WorldAddress address = definition.address();
            if (addresses.putIfAbsent(address, definition) != null) {
                throw new IOException("Duplicate definition ID: " + address.value());
            }
            WorldAddress previous = identities.putIfAbsent(definition.identity(), address);
            if (previous != null) {
                throw new IOException("Duplicate definition UUID " + definition.identity()
                        + " at " + previous.value() + " and " + address.value());
            }
            for (String file : definition.media()) {
                if (!files.containsKey(file)) {
                    throw new IOException("Missing media " + file + " referenced by " + address.value());
                }
            }
        }
        this.definitions = List.copyOf(addresses.values());
        this.media = List.copyOf(files.values());
        var inherited = new HashMap<String, AttributeMap>();
        for (WorldAddress address : addresses.keySet()) {
            resolve(address, addresses, inherited);
        }
        resolved = java.util.Map.copyOf(inherited);
        validateRuntime();
    }

    /**
     * Resolve actual inherited template attributes without recursing on Java's stack.
     * @param address definition requested by the caller
     * @param definitions declared authored definitions
     * @param cache previously resolved V2 attributes by server store ID
     * @throws IOException when a parent is missing, wrongly typed or cyclic
     */
    private static void resolve(WorldAddress address, java.util.Map<WorldAddress, WorldDefinition> definitions,
                                java.util.Map<String, AttributeMap> cache) throws IOException {
        var pending = new LinkedHashMap<WorldAddress, WorldDefinition>();
        WorldAddress current = address;
        AttributeMap parent;
        while (true) {
            parent = cache.get(current.storeId());
            if (parent != null) {
                break;
            }
            WorldDefinition definition = definitions.get(current);
            if (definition == null) {
                throw new IOException("Missing parent " + current.value() + " referenced by "
                        + pending.lastEntry().getKey().value());
            }
            if (pending.putIfAbsent(current, definition) != null) {
                String chain = String.join(" -> ", pending.keySet().stream().map(WorldAddress::value).toList());
                throw new IOException("Definition inheritance cycle: " + chain + " -> " + current.value());
            }
            if (!definition.attributes().values().containsKey("extends")) {
                break;
            }
            current = parentAddress(definition);
        }
        for (WorldDefinition definition : pending.reversed().values()) {
            var attributes = new LinkedHashMap<String, Object>();
            if (parent != null) {
                attributes.putAll(parent.values());
            }
            attributes.putAll(definition.attributes().values());
            attributes.remove("extends");
            parent = new AttributeMap(attributes);
            cache.put(definition.address().storeId(), parent);
        }
    }

    /**
     * Parse a same-kind template parent address.
     * @param child template that inherits initial attributes
     * @return parent address of the same kind
     * @throws IOException if inheritance is unsupported or the address is invalid
     */
    private static WorldAddress parentAddress(WorldDefinition child) throws IOException {
        try {
            var parent = new WorldAddress(child.attributes().require("extends", String.class));
            if ((child.address().objectType() != NpcTemplate.class && child.address().objectType() != ItemTemplate.class)
                    || child.address().objectType() != parent.objectType()) {
                throw new IllegalArgumentException("Expected a parent of the same template type, found " + parent.value());
            }
            return parent;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid parent reference in " + child.address().value() + ": " + invalid.getMessage(), invalid);
        }
    }

    /**
     * Restore every definition, including unused templates, and exercise each map's startup.
     * @throws IOException if the server rejects an attribute document or a used reference
     */
    private void validateRuntime() throws IOException {
        Persistence persistence;
        try {
            persistence = new Persistence(newIsolatedStore());
            persistence.equipmentProfile();
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid definition equipment-profile:world: " + invalid.getMessage(), invalid);
        }
        var objects = new ObjectManagement(persistence);
        var world = new WorldMaps(objects);
        boolean hasMap = false;
        for (WorldDefinition definition : definitions) {
            var address = definition.address();
            try {
                var restored = persistence.load(address.storeId());
                switch (restored) {
                    case QuestCatalog quests -> validateQuests(persistence, quests);
                    case RunCatalog runs -> validateRuns(persistence, runs);
                    case CraftRecipe recipe -> validateRecipe(persistence, recipe);
                    case GatheringSite source -> validateGathering(persistence, source);
                    case Market market -> validateMarket(persistence, market);
                    default -> { }
                }
                if (restored instanceof NpcTemplate npc) {
                    for (String reward : npc.rewardMaterials()) {
                        var definitionObject = persistence.load(new WorldAddress(reward).storeId());
                        if (!(definitionObject instanceof ItemTemplate item) || item.kind() != ItemTemplate.Kind.MATERIAL) {
                            throw new IllegalArgumentException("NPC reward is not a material: " + reward);
                        }
                    }
                    if (npc.loot().isPresent()) {
                        for (var source : npc.loot().orElseThrow().sources()) {
                            for (var choice : source.choices()) {
                                choice.verify(persistence.load(new WorldAddress(choice.template()).storeId()));
                            }
                        }
                        var required = npc.loot().orElseThrow().required();
                        if (!required.isEmpty()) {
                            QuestCatalog quests = persistence.load(QuestCatalog.ADDRESS);
                            for (var entry : required) {
                                ItemTemplate item = persistence.load(new WorldAddress(entry.template()).storeId());
                                if (item.kind() != ItemTemplate.Kind.MATERIAL || quests.definitions().stream().noneMatch(quest ->
                                        quest.name().equals(entry.quest()) && quest.delivery().equals(entry.template())
                                                && quest.objective().supplier().equals(npc.id()))) {
                                    throw new IllegalArgumentException("Invalid loot.required for quest " + entry.quest());
                                }
                            }
                        }
                    }
                }
            } catch (IOException | IllegalArgumentException | ClassCastException | ArithmeticException invalid) {
                throw new IOException("Invalid definition " + address.value() + ": " + invalid.getMessage(), invalid);
            }
        }
        for (WorldDefinition definition : definitions) {
            var address = definition.address();
            if (address.objectType() != Map.class) {
                continue;
            }
            hasMap = true;
            try {
                Instance instance = world.createInstance(address.value());
                for (Map.Transition exit : instance.map().transitions().values()) {
                    String target = exit.destination().zoneMapId().orElseThrow().replace(':', '/');
                    Map destination = persistence.load(target);
                    var entries = new ArrayList<String>();
                    entries.add(exit.entry());
                    exit.passage().ifPresent(terms -> entries.addAll(terms.alternatives()));
                    for (String entry : entries) {
                        var cell = destination.entry(entry).orElseThrow(() ->
                                new IllegalArgumentException("Unknown destination entry " + entry + " for transition " + exit.name()));
                        if (!destination.terrain().isWalkable(cell)) {
                            throw new IllegalArgumentException("Transition destination terrain is blocked: " + exit.name() + "/" + entry);
                        }
                    }
                }
                objects.unload("instance:" + instance.instanceId());
            } catch (IOException | IllegalArgumentException invalid) {
                throw new IOException("Cannot open map " + address.value() + ": " + invalid.getMessage(), invalid);
            }
        }
        if (!hasMap) {
            throw new IOException("A world folder must define at least one map");
        }
    }

    /**
     * Check every private entrance, door and future stage against the selected current map definitions.
     * @param store normal typed reader confined to this authoring graph
     * @param catalog current private-run catalogue
     * @throws IOException if a depended-on map or item template is absent
     * @throws IllegalArgumentException if a private run reference cannot apply on the map
     */
    private static void validateRuns(Persistence store, RunCatalog catalog) throws IOException {
        for (var run : catalog.definitions()) {
            Map map = store.load(run.mapId().replace(':', '/'));
            Map source = store.load(run.source().zoneMapId().orElseThrow().replace(':', '/'));
            var entry = map.entry(run.entry()).orElseThrow(() -> new IllegalArgumentException("Missing private entry " + run.entry()));
            if (!map.terrain().isWalkable(entry) || !source.terrain().isWalkable(run.entrance())) {
                throw new IllegalArgumentException("Private run has a blocked source or entry " + run.mapId());
            }
            for (var door : run.doors()) {
                if (!map.gates().containsKey(door.gate())) {
                    throw new IllegalArgumentException("Missing private door " + door.gate() + " in " + map.id());
                }
                if (!door.key().isEmpty()) {
                    store.<ItemTemplate>load(door.key().replace(':', '/'));
                }
            }
            for (var stage : run.stages()) {
                var placed = map.npcPlacements().stream().filter(npc -> npc.id().equals(stage.placement())).findFirst();
                if (placed.isEmpty() || !stage.opens().isEmpty() && !map.gates().containsKey(stage.opens())) {
                    throw new IllegalArgumentException("Missing placement or gate for private stage " + stage.id() + " in " + map.id());
                }
                if (stage.encounter().isPresent()) {
                    var profile = stage.encounter().orElseThrow();
                    var boss = placed.orElseThrow();
                    profile.validateMap(map, boss.position(), gate -> run.doors().stream()
                            .anyMatch(door -> door.gate().equals(gate) && door.personal()));
                    for (var summon : profile.summons()) {
                        NpcTemplate template = store.load(summon.template().replace(':', '/'));
                        for (int level = boss.habitat().minimumLevel(); level <= boss.habitat().maximumLevel(); level++) {
                            template.assess(level);
                        }
                    }
                }
            }
        }
    }

    /**
     * Validate reusable workshop links before the recipe can become active.
     * @param store ordinary authoring object loader
     * @param recipe current recipe snapshot
     * @throws IOException if a station or item template cannot be resolved
     * @throws IllegalArgumentException if equipment or a station is incompatible
     */
    private static void validateRecipe(Persistence store, CraftRecipe recipe) throws IOException {
        validateWorkContact(store, recipe);
        ItemTemplate result = store.load(recipe.output().replace(':', '/'));
        var rating = EquipmentValuation.rate(result, recipe.revision(), recipe.slot(), recipe.quality(), recipe.level(),
                recipe.weights(), store.equipmentProfile()).produced(recipe.nativeBonuses(), recipe.wearer());
        new ItemPiece(result).withValue(rating);
        recipe.upgrade().ifPresent(rating::improve);
        for (String id : java.util.stream.Stream.concat(recipe.materials().keySet().stream(), recipe.salvage().keySet().stream())
                .distinct().toList()) {
            store.<ItemTemplate>load(id.replace(':', '/'));
        }
    }

    /**
     * Validate that a finite source awards a usable material through its checked public contact.
     * @param store normal reader confined to the authored world
     * @param source original shared resource terms
     * @throws IOException if a depended-on definition is missing
     */
    private static void validateGathering(Persistence store, GatheringSite source) throws IOException {
        validateWorkContact(store, source);
        ItemTemplate material = store.load(source.material().replace(':', '/'));
        if (material.kind() != ItemTemplate.Kind.MATERIAL) {
            throw new IllegalArgumentException("Gathering yield is not a material: " + source.material());
        }
    }

    /**
     * Check the common contact and durable tool of an authored definition.
     * @param store normal reader confined to the authored world
     * @param work exact recipe or source contact
     * @throws IOException if a map or tool definition cannot be loaded
     */
    private static void validateWorkContact(Persistence store, WorkDefinition work) throws IOException {
        Map map = store.load(work.area().zoneMapId().orElseThrow().replace(':', '/'));
        if (map.entry(work.entry()).filter(map.terrain()::isWalkable).isEmpty()) {
            throw new IllegalArgumentException("Missing walkable station " + work.entry());
        }
        ItemTemplate tool = store.load(work.tool().replace(':', '/'));
        if (tool.toolUses() < 1) {
            throw new IllegalArgumentException("Tool does not have configured uses: " + work.tool());
        }
    }

    /**
     * Validate that a market definition seeds public stock at an actual placed merchant.
     * @param store isolated authored graph
     * @param market starting stock and market rules
     * @throws IOException if the map or any traded item is missing
     * @throws IllegalArgumentException if the draft embeds mutable trade records or a missing contact
     */
    private static void validateMarket(Persistence store, Market market) throws IOException {
        Map map = store.load(market.area().zoneMapId().orElseThrow().replace(':', '/'));
        if (market.version() != 0 || !market.buybacks().isEmpty()
                || map.npcPlacements().stream().noneMatch(npc -> npc.id().equals(market.placement()))) {
            throw new IllegalArgumentException("Invalid authored market stock or merchant placement");
        }
        for (String id : market.rates().keySet()) {
            store.<ItemTemplate>load(id.replace(':', '/'));
        }
        for (ItemPiece piece : market.stock()) {
            store.<ItemTemplate>load(piece.templateId().replace(':', '/'));
            if (piece.starter() != null) {
                throw new IllegalArgumentException("Authored stock cannot contain player-bound equipment");
            }
        }
    }

    /**
     * Check quest links through the normal store and map placements without bundled fallback.
     * @param persistence normal loader confined to the authored world
     * @param quests published quest catalogue
     * @throws IOException if a reference cannot be resolved
     * @throws IllegalArgumentException if a guide or source cannot apply to the selected map
     */
    private void validateQuests(Persistence persistence, QuestCatalog quests) throws IOException {
        var speakers = new HashSet<String>();
        for (var definition : definitions) {
            if (definition.address().objectType() == Map.class) {
                Map map = persistence.load(definition.address().storeId());
                map.npcPlacements().forEach(npc -> speakers.add(npc.templateId()));
            }
        }
        for (var quest : quests.definitions()) {
            var objective = quest.objective();
            try {
                if (!speakers.contains(quest.speaker())) {
                    throw new IllegalArgumentException("speaker has no placement: " + quest.speaker());
                }
                if (!quest.rewardRecipe().isEmpty()) {
                    validateRecipe(persistence, persistence.load("recipe/" + quest.rewardRecipe()));
                }
                var plan = quest.deliveryPlan();
                if (plan != null) {
                    if (!speakers.contains(quest.recipient()) || !speakers.containsAll(plan.recipients())) {
                        throw new IllegalArgumentException("deliveryPlan.recipient has no authored placement");
                    }
                    persistence.<ItemTemplate>load(quest.delivery().replace(':', '/'));
                    if (plan.letterGuide() != null) {
                        persistence.<ItemTemplate>load(plan.letter().replace(':', '/'));
                        validateQuestObjective(persistence, plan.letterGuide(), "deliveryPlan.letterGuide");
                    }
                }
                validateQuestObjective(persistence, objective, "objective");
            } catch (IOException | IllegalArgumentException failure) {
                throw new IOException("Quest " + quest.name() + ": " + failure.getMessage(), failure);
            }
        }
    }

    /**
     * Verify a guide against the checked map and a usable authored placement.
     * @param persistence current fully resolved author definitions
     * @param objective exact authorized guide
     * @param field containing authored field for diagnostics
     * @throws IOException if a referenced template or map cannot be resolved
     * @throws IllegalArgumentException if the field does not identify a usable placed contact
     */
    private static void validateQuestObjective(Persistence persistence, QuestDefinition.Objective objective, String field)
            throws IOException {
        persistence.<NpcTemplate>load(objective.supplier().replace(':', '/'));
        String map = objective.area().zoneMapId().orElseThrow(() ->
                new IllegalArgumentException(field + ".area must identify an authored public zone"));
        Map target = persistence.load(map.replace(':', '/'));
        if (!target.terrain().isWalkable(new Cell(objective.east(), objective.north()))) {
            throw new IllegalArgumentException(field + " guide point is blocked or outside " + map);
        }
        if (target.npcPlacements().stream().noneMatch(npc -> npc.templateId().equals(objective.supplier()))) {
            throw new IllegalArgumentException(field + ".supplier has no placement in " + map);
        }
    }

    /**
     * Start a completely independent runtime snapshot store with the resolved definitions.
     * @return store used only by the caller's probe
     */
    Store newIsolatedStore() {
        return new IsolatedStore(resolved);
    }

    /**
     * Open a map with new visits and items in a fresh server directory.
     * @param address exact map ID in this folder
     * @return independently initialized test instance
     * @throws IOException if the selected map cannot be opened
     */
    Instance open(WorldAddress address) throws IOException {
        if (address.objectType() != Map.class) {
            throw new IOException("Expected a map ID for the test world: " + address.value());
        }
        var world = new WorldMaps(new ObjectManagement(new Persistence(newIsolatedStore())));
        return world.createInstance(address.value());
    }

    /**
     * Rewrite links and keep identity and provenance information.
     * @param from previous definition address
     * @param to destination of the same type
     * @param changes receiving descriptions for the rename
     * @return validated copy
     * @throws IOException if the requested rename is ambiguous or invalid
     */
    WorldCatalog rename(WorldAddress from, WorldAddress to, List<String> changes) throws IOException {
        if (from.objectType() != to.objectType() || definitions.stream().noneMatch(entry -> entry.address().equals(from))
                || definitions.stream().anyMatch(entry -> entry.address().equals(to))) {
            throw new IOException("Cannot rename " + from.value() + " to " + to.value());
        }
        return new WorldCatalog(identity, definitions.stream().map(entry -> entry.rename(from, to, changes)).toList(), media);
    }

    /**
     * Import a complete validated bundle, preserving target identity and rejecting conflicting values.
     * @param incoming source bundle
     * @return validated merged catalog
     * @throws IOException if a definition identity, address, media or dependency conflicts
     */
    WorldCatalog merge(WorldCatalog incoming) throws IOException {
        var merged = new LinkedHashMap<WorldAddress, WorldDefinition>();
        definitions.forEach(entry -> merged.put(entry.address(), entry));
        for (WorldDefinition definition : incoming.definitions) {
            var existing = merged.putIfAbsent(definition.address(), definition);
            if (existing != null && !existing.equals(definition)) {
                throw new IOException("Conflicting definition at " + definition.address().value());
            }
        }
        var resources = new LinkedHashMap<String, WorldMedia>();
        media.forEach(entry -> resources.put(entry.name(), entry));
        for (WorldMedia resource : incoming.media) {
            var existing = resources.putIfAbsent(resource.name(), resource);
            if (existing != null && !existing.evidence().equals(resource.evidence())) {
                throw new IOException("Conflicting media evidence or contents for " + resource.name());
            }
        }
        return new WorldCatalog(identity, List.copyOf(merged.values()), List.copyOf(resources.values()));
    }

    /**
     * Compare definitions by stable identity and media by filename and evidence.
     * @param other world being compared with this one
     * @return ordered, human-readable differences
     */
    List<String> differences(WorldCatalog other) {
        var differences = new ArrayList<String>();
        if (!identity.equals(other.identity)) {
            differences.add("World UUID: " + identity + " -> " + other.identity);
        }
        var otherById = new TreeMap<UUID, WorldDefinition>();
        other.definitions.forEach(entry -> otherById.put(entry.identity(), entry));
        for (WorldDefinition entry : definitions) {
            var counterpart = otherById.remove(entry.identity());
            if (counterpart == null) {
                differences.add("Removed definition " + entry.address().value());
            } else if (!entry.equals(counterpart)) {
                var fields = changedFields(entry.attributes(), counterpart.attributes());
                var metadata = changedFields(entry.manifestEntry(), counterpart.manifestEntry());
                differences.add("Changed definition " + entry.address().value() + " -> " + counterpart.address().value()
                        + " (" + entry.identity() + "), attributes " + fields + ", manifest " + metadata);
            }
        }
        otherById.values().forEach(entry -> differences.add("Added definition " + entry.address().value()));
        var left = new TreeMap<String, AttributeMap>();
        var right = new TreeMap<String, AttributeMap>();
        media.forEach(entry -> left.put(entry.name(), entry.evidence()));
        other.media.forEach(entry -> right.put(entry.name(), entry.evidence()));
        var filenames = new TreeSet<>(left.keySet());
        filenames.addAll(right.keySet());
        for (String filename : filenames) {
            if (!java.util.Objects.equals(left.get(filename), right.get(filename))) {
                differences.add("Changed media " + filename + ": " + left.get(filename) + " -> " + right.get(filename));
            }
        }
        return List.copyOf(differences);
    }

    /**
     * List changed keys without reproducing large authored values such as terrain.
     * @param before original attribute or manifest values
     * @param after comparison values
     * @return sorted changed field names
     */
    private static Set<String> changedFields(AttributeMap before, AttributeMap after) {
        var fields = new TreeSet<>(before.values().keySet());
        fields.addAll(after.values().keySet());
        fields.removeIf(field -> before.values().containsKey(field) == after.values().containsKey(field)
                && java.util.Objects.equals(before.values().get(field), after.values().get(field)));
        return fields;
    }

    /** Store for previews. Definitions come exclusively from the validated package. */
    private static final class IsolatedStore implements Store {
        /** Actual V2 definition addresses and the validated attributes for loading them. */
        private final java.util.Map<String, AttributeMap> definitions;
        /** Area snapshot values for this preview only. */
        private final java.util.Map<String, AttributeMap> snapshots = new HashMap<>();

        /**
         * Start with no pre-existing snapshot or bundled fallback.
         * @param definitions immutable world definitions
         */
        private IsolatedStore(java.util.Map<String, AttributeMap> definitions) {
            this.definitions = definitions;
        }

        /** {@inheritDoc} */
        @Override
        public synchronized void save(String id, AttributeMap attributes) throws IOException {
            if (definitions.containsKey(id)) {
                throw new IOException("Cannot replace a world definition during a preview: " + id);
            }
            snapshots.put(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public synchronized void saveAll(java.util.Map<String, AttributeMap> updates) throws IOException {
            for (var entry : updates.entrySet()) {
                AttributeMap prior = snapshots.get(entry.getKey());
                long next = entry.getValue().snapshotVersion();
                if (definitions.containsKey(entry.getKey()) || (prior != null && prior.snapshotVersion() + 1 != next)
                        || (prior == null && next > 1)) {
                    throw new IOException("Invalid isolated update for " + entry.getKey());
                }
            }
            snapshots.putAll(updates);
        }

        /** {@inheritDoc} */
        @Override
        public synchronized AttributeMap load(String id) throws IOException {
            AttributeMap attributes = definitions.get(id);
            if (attributes == null) {
                attributes = snapshots.get(id);
            }
            if (attributes == null) {
                throw new NoSuchFileException(id, null, "Missing from the offline world package");
            }
            return attributes;
        }
    }
}
