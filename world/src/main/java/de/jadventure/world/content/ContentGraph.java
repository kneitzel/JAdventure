package de.jadventure.world.content;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject.Definition;
import de.jadventure.world.content.WorldProject.Kind;
import de.jadventure.world.content.WorldProject.Reference;
import de.jadventure.world.encounter.EncounterPlan;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemUpgrades;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Vocation;

/** Checked references and effective authoring values for a world snapshot. */
public final class ContentGraph {
    /** Metadata is local to the file, outside inherited fields. */
    private static final Set<String> METADATA =
            Set.of("$schema", "format", "id", "revision", "extends", "features", "lists");

    /** Definition kinds whose concrete authoring records carry a name. */
    private static final Set<Kind> NAMED =
            Set.of(Kind.NPCS, Kind.LEVELS, Kind.RACES, Kind.CLASSES, Kind.SKILLS, Kind.ITEMS, Kind.ENCHANTMENTS, Kind.QUESTS);

    /** Level fields containing concrete NPC placements. */
    private static final List<String> PLACEMENTS = List.of("services", "areas");

    /** Local field values as applied along the definition or placement chain.
     * @param values resolved fields
     * @param origins source for each changed field
     */
    public record Effective(ObjectNode values, Map<String, String> origins) {
        /** Copies the resolved state away from its builder.
         * @param values resolved JSON
         * @param origins source of each field change
         */
        public Effective {
            values = values.deepCopy();
            origins = Map.copyOf(origins);
        }

        /** @return an independent copy of the resolved values */
        @Override
        public ObjectNode values() {
            return values.deepCopy();
        }
    }

    /** Stable key of a placement within its level.
     * @param level stable level identity
     * @param key local placement name
     */
    private record Placement(UUID level, String key) { }

    /** A local authored placement and its possible ordinary slot indices. */
    private record PlacedNpc(UUID blueprint,int count,Effective effective) {}

    /**
     * @param definition referenced encounter
     * @param index declaration index in the effective level
     * @param anchor exact decisive opponent
     * @param participants exact additional participants, in declaration order
     */
    public record EncounterBinding(Definition definition,int index,EncounterPlan.Slot anchor,
                                   List<EncounterPlan.Slot> participants) {
        /** Retain independent immutable slot assignments. */
        public EncounterBinding {
            participants=List.copyOf(participants);
        }
    }

    /**
     * @param npc concrete blueprint of the summoned body
     * @param key local summon identity
     * @param parent local parent identity, or null for a direct summon
     * @param index source position in the effective encounter list
     */
    public record EncounterSummon(Definition npc,String key,String parent,int index) {}

    /** Input snapshot shared by the client tools and future release checks. */
    private final WorldProject project;
    /** Default locale for effective translated fields. */
    private final String language;
    /** Ordered and deduplicated diagnostics from all checked definitions. */
    private final Set<String> problems = new LinkedHashSet<>();
    /** Resolved fields per definition. */
    private final Map<UUID, Effective> effective = new LinkedHashMap<>();
    /** Resolved NPC fields per level and placement. */
    private final Map<Placement, PlacedNpc> placements = new LinkedHashMap<>();
    /** Checked encounter references and local slots for each concrete level. */
    private final Map<UUID,List<EncounterBinding>> encounters = new HashMap<>();
    /** Checked summon ancestry and blueprint references indexed by encounter identity. */
    private final Map<UUID,List<EncounterSummon>> summons = new HashMap<>();
    /** Incoming edges indexed by target, then source identity. */
    private final Map<UUID, Map<UUID, Set<String>>> incoming = new HashMap<>();
    /** Outgoing definition identities for reconstructing dependency closures. */
    private final Map<UUID, Set<UUID>> outgoing = new HashMap<>();
    /** Definitions currently being resolved on the parent chain. */
    private final Set<UUID> parents = new LinkedHashSet<>();
    /** One effective profile for all valued gear in this project. */
    private ItemBudget itemBudget;
    /** Checked item templates indexed by their stable definition identifier. */
    private final Map<UUID, ItemBudget.Appraisal> itemAppraisals = new HashMap<>();
    /** Requirements and original enchantments stored at issuance. */
    private final Map<UUID, ItemUpgrades.Base> itemUpgradeBases = new HashMap<>();
    /** Checked recipes available for explicitly configured services. */
    private final Map<UUID, ItemUpgrades.Recipe> itemUpgrades = new HashMap<>();
    /** Creation limits at the same effective balancing revision. */
    private Map<Craft.Quality, ItemUpgrades.QualityRule> qualityRules = Map.of();

    /** Sets the scope for a project check.
     * @param project structurally valid project
     */
    private ContentGraph(WorldProject project) {
        this.project = project;
        language = project.definitions().getFirst().data().get("defaultLocale").asText();
    }

    /** Resolves inheritance and checks references without writing to the project.
     * @param project authoring snapshot
     * @return checked graph with diagnostics and computed values
     */
    public static ContentGraph check(WorldProject project) {
        var graph = new ContentGraph(project);
        var definitions = project.definitions();
        for (Definition definition : definitions) {
            graph.compute(definition);
        }
        for (Definition definition : definitions) {
            graph.checkDefinition(definition);
        }
        graph.checkItemBudgets();
        return graph;
    }

    /** @return issues found in the candidate project, in discovery order */
    public List<String> problems() {
        return List.copyOf(problems);
    }

    /** @return the shared item profile, or null when the project has no item balancing section */
    public ItemBudget itemBudget() {
        return itemBudget;
    }

    /** @param id stable definition identifier
     * @return the item level and immutable assignment to issue, or null on an unvalued definition */
    public ItemBudget.Appraisal itemAppraisal(UUID id) {
        return itemAppraisals.get(id);
    }

    /** @param id stable item definition identifier
     * @return checked base structure for valued items, or null */
    public ItemUpgrades.Base itemUpgradeBase(UUID id) {
        return itemUpgradeBases.get(id);
    }

    /** @param id stable enchantment definition identifier
     * @return checked permanent addition, or null on an unrelated definition */
    public ItemUpgrades.Recipe itemUpgrade(UUID id) {
        return itemUpgrades.get(id);
    }

    /** Checks explicit authored values in the same graph used by local checks and server release. */
    private void checkItemBudgets() {
        var root = project.definitions().getFirst();
        var link = effective.get(root.id()).values.path("balance");
        if (link.isTextual()) {
            var profile = bind(root, "balance", Kind.BALANCING, link.textValue());
            if (profile != null) {
                var items = effective.get(profile.definition().id()).values.path("items");
                if (!items.isMissingNode()) {
                    try {
                        itemBudget = ItemBudget.fromProfile(items, itemAttributes());
                        qualityRules = ItemUpgrades.qualityRules(items);
                    } catch (IllegalArgumentException invalid) {
                        itemBudget = null;
                        problem(profile.definition(), "items", invalid.getMessage());
                    }
                }
            }
        }
        for (var item : project.definitions()) {
            var fields = effective.get(item.id()).values;
            if (item.kind() == Kind.ENCHANTMENTS && fields.has("points")) {
                checkItemUpgrade(item, fields);
                continue;
            }
            if (item.kind() != Kind.ITEMS) continue;
            if (!fields.has("allocationPercent") && !fields.has("directValues")) {
                if (fields.has("requirements")) problem(item, "requirements", "Ein bewerteter Grundgegenstand ist erforderlich.");
                continue;
            }
            try {
                if (fields.has("allocationPercent") && fields.has("directValues")) {
                    throw new IllegalArgumentException("Genau eine Werteverteilung ist erforderlich.");
                }
                if (itemBudget == null) throw new IllegalArgumentException("Das gemeinsame Wertebudget fehlt.");
                var slot = ItemBudget.Slot.valueOf(fields.path("slot").asText());
                if (slot != valueSlot(fields.path("type").asText())) {
                    throw new IllegalArgumentException("Unpassender Platz für den Gegenstandstyp.");
                }
                var level = fields.path("itemLevel");
                if (!level.isMissingNode() && !level.isNumber()) {
                    throw new IllegalArgumentException("Ungültiges Itemlevel.");
                }
                var appraisal = itemBudget.appraisal(item.id(), item.revision(), slot,
                        level.isMissingNode() ? null : level.decimalValue().intValueExact(),
                        valueMap(fields.path("allocationPercent")),
                        valueMap(fields.path("directValues")));
                var base = itemUpgradeBase(item, fields, appraisal);
                itemAppraisals.put(item.id(), appraisal);
                itemUpgradeBases.put(item.id(), base);
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                problem(item, "Wertebudget", invalid.getMessage());
            }
        }
    }

    /** @param item checked item source @param fields effective item definition
     * @param appraisal checked initial distribution @return the durable original graded structure */
    private ItemUpgrades.Base itemUpgradeBase(Definition item, ObjectNode fields, ItemBudget.Appraisal appraisal) {
        var grade = Craft.Quality.authored(fields.path("quality").asText());
        var intrinsic = appraisal.origin().points().entrySet().stream()
                .filter(row -> row.getValue().signum() > 0 && ItemUpgrades.intrinsic(row.getKey()))
                .map(Map.Entry::getKey).sorted().toList();
        qualityRules.get(grade).check(grade, appraisal.level(), intrinsic.size());
        var linked = new LinkedHashSet<String>();
        for (var entry : fields.path("enchantments")) {
            var link = bind(item, "enchantments", Kind.ENCHANTMENTS, entry.asText());
            if (link == null) continue;
            var enchantment = effective.get(link.definition().id()).values;
            var effect = enchantment.path("effect").asText();
            if (enchantment.path("additional").asBoolean() || !intrinsic.contains(effect) || !linked.add(effect))
                throw new IllegalArgumentException("Eigenverzauberung braucht eine eigene bewertete Wirkung.");
        }
        var direct = itemBudget.effects(appraisal.origin(), Gear.Profession.WARRIOR);
        var requirements = fields.path("requirements");
        int reduction = direct.value("requirementReduction").intValueExact();
        if (reduction > appraisal.level() - 1) throw new IllegalArgumentException("Stufenabsenkung ist größer als möglich.");
        int minimum = whole(requirements, "level", appraisal.level() - reduction);
        int primary = whole(requirements, "primary", 0);
        if (minimum == 0 && primary == 0 || Math.max(0, appraisal.level() - Math.max(1, minimum)) != reduction) {
            throw new IllegalArgumentException("Abgesenkte Anforderungen benötigen eine bewertete Wirkung.");
        }
        int slots = whole(fields, "sockets", 0);
        if (direct.value("socket").compareTo(BigDecimal.valueOf(slots)) != 0) {
            throw new IllegalArgumentException("Jeder Sockel braucht genau seine eigene bewertete Möglichkeit.");
        }
        return new ItemUpgrades.Base(minimum, primary, slots, intrinsic);
    }

    /** @param source released enchantment @param fields effective recipe definition */
    private void checkItemUpgrade(Definition source, ObjectNode fields) {
        try {
            if (itemBudget == null || !fields.path("additional").asBoolean()) {
                throw new IllegalArgumentException("Zusatzverzauberung braucht ein gemeinsames Wertebudget.");
            }
            var need = fields.path("requires");
            if (need.has("skill")) throw new IllegalArgumentException("Bewertete Zusätze prüfen den Ausbildungswert unter training.");
            var recipe = new ItemUpgrades.Recipe(source.id(), source.revision(), fields.path("name").path(language).asText(),
                    whole(need, "itemLevel", 1), whole(need, "artisanLevel", 1), whole(need, "training", 0),
                    whole(need, "wearerLevel", 1), whole(need, "primary", 0), valueMap(fields.path("points")));
            itemBudget.effects(recipe.origin(ItemBudget.Slot.ONE_HAND), Gear.Profession.WARRIOR);
            itemUpgrades.put(source.id(), recipe);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            problem(source, "points", invalid.getMessage());
        }
    }

    /** @param values effective definition @param key optional integral field @param defaultValue fallback value
     * @return exact integer without silently rounding an out-of-range value */
    private static int whole(JsonNode values, String key, int defaultValue) {
        var value = values.get(key);
        return value == null ? defaultValue : value.decimalValue().intValueExact();
    }

    /** @return explicitly authored primary and secondary attributes for playable classes */
    private Map<Gear.Profession, List<String>> itemAttributes() {
        var attributes = new EnumMap<Gear.Profession, List<String>>(Gear.Profession.class);
        for (var definition : project.definitions()) {
            if (definition.kind() != Kind.CLASSES) continue;
            var fields = effective.get(definition.id()).values;
            var secondary = fields.path("secondary");
            if (!fields.has("vocation") || !fields.has("primary") || secondary.size() != 2) continue;
            try {
                var vocation = Gear.Profession.valueOf(Vocation.require(fields.path("vocation").asText()).family());
                var order = List.of(attributeKey(fields.path("primary")), attributeKey(secondary.get(0)),
                        attributeKey(secondary.get(1)));
                if (attributes.putIfAbsent(vocation, order) != null) {
                    problem(definition, "primary", "Mehrere Attributreihenfolgen für dieselbe Klasse.");
                }
            } catch (IllegalArgumentException invalid) {
                problem(definition, "primary", invalid.getMessage());
            }
        }
        return attributes;
    }

    /** @param attribute released class attribute @return combat attribute key */
    private static String attributeKey(JsonNode attribute) {
        String key = attribute.asText().toLowerCase(Locale.ROOT);
        return key.equals("intelligence") ? "intellect" : key;
    }

    /** @param type registered item kind @return the matching budget slot, or null for non-equipment */
    private static ItemBudget.Slot valueSlot(String type) {
        var item = Game.ACCOUNT_TYPES.get(type);
        if (item == null) return null;
        var slots = item.slots();
        if (slots.contains("main") && slots.contains("off")) return ItemBudget.Slot.TWO_HAND;
        if (type.equals("shield")) return ItemBudget.Slot.SHIELD;
        if (type.equals("ring")) return ItemBudget.Slot.RING;
        if (slots.contains("main") || type.equals("dagger")) return ItemBudget.Slot.ONE_HAND;
        if (slots.contains("chest")) return ItemBudget.Slot.CHEST;
        if (slots.contains("legs")) return ItemBudget.Slot.LEGS;
        if (slots.contains("head")) return ItemBudget.Slot.HEAD;
        if (slots.contains("feet")) return ItemBudget.Slot.BOOTS;
        return null;
    }

    /** @param values schema-checked cost fields @return decimal inputs without binary arithmetic */
    private static Map<String, BigDecimal> valueMap(JsonNode values) {
        var result = new LinkedHashMap<String, BigDecimal>();
        values.properties().forEach(entry -> {
            if (!entry.getValue().isNumber()) throw new IllegalArgumentException("Zahl erwartet: " + entry.getKey());
            result.put(entry.getKey(), entry.getValue().decimalValue());
        });
        return result;
    }

    /** Returns the computed state following parent and package overlays.
     * @param id identity of the source definition
     * @return effective fields and provenance
     */
    public Effective effective(UUID id) {
        return effective.get(id);
    }

    /** Returns the computed state for a particular placed NPC.
     * @param level level identity
     * @param key local NPC placement key
     * @return resolved placement if found
     */
    public Optional<Effective> placement(UUID level, String key) {
        return Optional.ofNullable(placements.get(new Placement(level, key))).map(PlacedNpc::effective);
    }

    /** @param level stable level identity @return its checked local encounters in declaration order */
    public List<EncounterBinding> encounters(UUID level) {
        return encounters.getOrDefault(level,List.of());
    }

    /** @param encounter stable encounter identity @return its checked summon bindings in declaration order */
    public List<EncounterSummon> summons(UUID encounter) {
        return summons.getOrDefault(encounter,List.of());
    }

    /** Returns downstream references, following dependency edges transitively.
     * @param id identity of the changed definition
     * @return affected path and field pairs in lexical order
     */
    public List<String> uses(UUID id) {
        var pending = new ArrayDeque<UUID>();
        var seen = new LinkedHashSet<UUID>();
        var results = new TreeSet<String>();
        pending.add(id);
        seen.add(id);
        while (!pending.isEmpty()) {
            incoming.getOrDefault(pending.removeFirst(), Map.of()).forEach((source, fields) -> {
                results.addAll(fields);
                if (seen.add(source)) {
                    pending.addLast(source);
                }
            });
        }
        return List.copyOf(results);
    }

    /** Returns the immediate neighboring dependencies of a definition.
     * @param id source definition identity
     * @return referenced definition identities
     */
    public Set<UUID> directDependencies(UUID id) {
        return Set.copyOf(outgoing.getOrDefault(id, Set.of()));
    }

    /** Computes the field precedence, following only parent and package edges.
     * @param definition local definition to resolve
     * @return effective fields used to construct descendants
     */
    private Effective compute(Definition definition) {
        var id = definition.id();
        var existing = effective.get(id);
        if (existing != null) {
            return existing;
        }
        var values = new Values();
        if (!parents.add(id)) {
            String cycle = parents.stream().dropWhile(parent -> !parent.equals(id))
                    .map(parent -> project.definition(parent).orElseThrow().path())
                    .collect(Collectors.joining(" → "));
            problem(definition, "extends", "inheritance cycle " + cycle + " → " + definition.path());
            return values.finish();
        }
        ObjectNode data = definition.data();
        if (definition.kind() == Kind.NPCS) {
            values.fields.put("protected", false).put("roam", 0).put("abstract", false)
                    .put("helpers", 0).put("relay", false);
            values.fields.fieldNames().forEachRemaining(field -> values.origins.put(field, "defaults"));
        }
        if (definition.kind() == Kind.FEATURES) {
            var body = data.get("values");
            var kind = Kind.byPrefix(data.get("kind").asText());
            checkShape(definition, kind, (ObjectNode) body, "values");
            var stack = new LinkedHashSet<UUID>();
            stack.add(id);
            applyFeatures(definition, kind, data.path("features"), values, stack);
            values.overlay(body, definition.path());
            applyLists(definition, kind, data.path("lists"), values);
        } else {
            if (data.has("extends")) {
                Reference parent = bind(definition, "extends", definition.kind(), data.get("extends").asText());
                if (parent != null) {
                    var inherited = compute(parent.definition());
                    values.fields.setAll(inherited.values);
                    values.origins.putAll(inherited.origins);
                    if (definition.kind() == Kind.NPCS) {
                        values.fields.put("abstract", false);
                        values.origins.put("abstract", "defaults");
                    }
                }
            }
            applyFeatures(definition, definition.kind(), data.path("features"), values, new LinkedHashSet<>());
            values.overlay(data, definition.path());
            applyLists(definition, definition.kind(), data.path("lists"), values);
        }
        parents.remove(id);
        var result = values.finish();
        effective.put(id, result);
        return result;
    }

    /** Applies package references and their own preceding packages in declaration order.
     * @param owner source file containing the references
     * @param kind target definition kind
     * @param refs ordered referenced packages
     * @param values result being updated
     * @param stack active feature chains for cycle detection
     */
    private void applyFeatures(Definition owner, Kind kind, JsonNode refs, Values values, Set<UUID> stack) {
        for (int index = 0; index < refs.size(); index++) {
            String field = "features[" + index + "]";
            Reference link = bind(owner, field, Kind.FEATURES, refs.get(index).asText());
            if (link == null) {
                continue;
            }
            var feature = link.definition();
            var data = feature.data();
            if (!data.path("kind").asText().equals(kind.getPrefix())) {
                problem(owner, field, "package " + feature.path() + " targets another definition kind");
            } else if (!stack.add(feature.id())) {
                problem(owner, field, "feature package cycle through " + feature.path());
            } else {
                applyFeatures(feature, kind, data.path("features"), values, stack);
                values.overlay(data.get("values"), feature.path());
                applyLists(feature, kind, data.path("lists"), values);
                stack.remove(feature.id());
            }
        }
    }

    /** Validates each list operand using the list field's own schema.
     * @param source definition or feature containing the operation
     * @param kind field's document kind
     * @param lists authored list operations
     */
    private void checkListOperations(Definition source, Kind kind, JsonNode lists) {
        lists.properties().forEach(operation -> {
            String field = operation.getKey();
            operation.getValue().properties().forEach(edit -> {
                var operand = JsonNodeFactory.instance.objectNode();
                operand.set(field, edit.getValue());
                checkShape(source, kind, operand, "lists." + field + "." + edit.getKey());
                checkLinks(source, kind, operand, "lists." + field + "." + edit.getKey());
            });
        });
    }

    /** Applies replace, remove and append to the inherited values.
     * @param source definition or feature supplying the operation
     * @param kind target definition kind
     * @param lists authored list operations
     * @param values result being updated
     */
    private void applyLists(Definition source, Kind kind, JsonNode lists, Values values) {
        lists.properties().forEach(entry -> {
            String field = entry.getKey();
            JsonNode edit = entry.getValue();
            JsonNode current = values.fields.path(field);
            if (!current.isMissingNode() && !current.isArray() || METADATA.contains(field)) {
                problem(source, "lists." + field, "expected a list field in " + kind.getDirectory());
                return;
            }
            ArrayNode updated = JsonNodeFactory.instance.arrayNode();
            if (edit.has("replace")) {
                edit.get("replace").forEach(updated::add);
            } else {
                for (JsonNode value : current) {
                    if (edit.path("remove").valueStream().noneMatch(value::equals)) {
                        updated.add(value);
                    }
                }
                edit.path("append").forEach(updated::add);
            }
            values.fields.set(field, updated);
            values.origins.put(field, source.path());
        });
    }

    /** Checks effective fields and the remaining references after resolution.
     * @param definition definition being checked
     */
    private void checkDefinition(Definition definition) {
        var kind = definition.kind();
        var data = definition.data();
        var fields = effective.get(definition.id()).values;
        checkLinks(definition, kind, data, "");
        if (kind == Kind.FEATURES) {
            var target = Kind.byPrefix(data.path("kind").asText());
            checkLinks(definition, target, (ObjectNode) data.get("values"), "values");
            checkListOperations(definition, target, data.path("lists"));
            return;
        }
        checkListOperations(definition, kind, data.path("lists"));
        checkShape(definition, kind, fields, "");
        WorldProject.checkLanguage(kind, definition.path(), fields, language, problems::add);
        if (NAMED.contains(kind) && !fields.path("abstract").asBoolean() && !fields.has("name")) {
            problem(definition, "name." + language, "missing default text");
        }
        checkBehavior(definition, fields);
        if (kind==Kind.CLASSES && fields.has("growth") && !fields.path("abstract").asBoolean()) {
            try {
                org.jadv.protocol.message.Game.JSON.convertValue(fields.get("growth"),ClassGrowth.class);
            } catch (IllegalArgumentException invalid) {
                problem(definition,"growth","Ungültige Entwicklung der Klassenattribute");
            }
        }
        if (kind == Kind.LEVELS) {
            checkPlacements(definition, fields);
            checkEncounters(definition,fields);
        }
        if (kind == Kind.ENCOUNTERS && !fields.path("exampleOnly").asBoolean()) {
            checkSummons(definition,fields);
        }
    }

    /** Checks the Java behavior keys supported by this authoring format.
     * @param definition definition being checked
     * @param fields effective field values
     */
    private void checkBehavior(Definition definition, ObjectNode fields) {
        String behavior = fields.path("behavior").asText("");
        if (!behavior.isEmpty() && (definition.kind() == Kind.NPCS && Population.Behavior.find(behavior)==null
                || definition.kind() == Kind.SKILLS && !behavior.equals("MELEE"))) {
            problem(definition, "behavior", "unknown Java behavior " + behavior);
        }
    }

    /** Checks local placement identities and applies allowed overrides to a concrete NPC.
     * @param level definition owning placements
     * @param fields effective level fields
     */
    private void checkPlacements(Definition level, ObjectNode fields) {
        for (String section : PLACEMENTS) {
            JsonNode entries = fields.path(section);
            for (int index = 0; index < entries.size(); index++) {
                JsonNode entry = entries.get(index);
                String location = section + "[" + index + "]";
                Reference target = bind(level, location + ".npc", Kind.NPCS, entry.path("npc").asText());
                if (target == null) {
                    continue;
                }
                var base = effective.get(target.definition().id());
                if (base.values.path("abstract").asBoolean()) {
                    problem(level, location + ".npc", "abstract NPC " + target.definition().path() + " cannot be placed");
                    continue;
                }
                var result = new Values();
                result.fields.setAll(base.values);
                result.origins.putAll(base.origins);
                result.overlay(entry.path("overrides"), level.path() + " " + location + ".overrides");
                var key = new Placement(level.id(), entry.path("key").asText());
                var count=entry.path("count");
                int slots="services".equals(section)?1:count.isIntegralNumber() && count.canConvertToInt()?count.intValue():0;
                var placed=new PlacedNpc(target.definition().id(),slots,result.finish());
                if (placements.putIfAbsent(key, placed) != null) {
                    problem(level, location + ".key", "duplicate NPC placement key " + key.key);
                }
            }
        }
    }

    /** Resolve slot names on the referring level so the editor and server share the same binding. */
    private void checkEncounters(Definition level,ObjectNode fields) {
        var references=fields.path("encounters");
        String access=fields.path("visibility").asText();
        if (references.isEmpty() || !("PUBLIC".equals(access) || "PRIVATE".equals(access))) return;
        var seen=new LinkedHashSet<UUID>();
        var owners=new LinkedHashSet<EncounterPlan.Slot>();
        var result=new ArrayList<EncounterBinding>();
        for (int index=0;index<references.size();index++) {
            String location="encounters["+index+"]";
            var target=bind(level,location,Kind.ENCOUNTERS,references.get(index).asText());
            if (target==null) continue;
            var definition=target.definition();
            var encounter=effective.get(definition.id()).values;
            if (encounter.path("exampleOnly").asBoolean()) continue;
            try {
                if (target.fragment()!=null) throw new IllegalArgumentException("Begegnungsverweis ohne Teilziel angeben.");
                if (!seen.add(definition.id())) throw new IllegalArgumentException("Begegnung doppelt aufgeführt.");
                var anchor=encounterSlot(encounter.path("anchor"),"anchor");
                var participants=encounterParticipants(level,definition,encounter);
                var assigned=new LinkedHashSet<EncounterPlan.Slot>();
                claimEncounterSlot(level,anchor,"anchor",assigned,owners);
                for (var participant:participants) {
                    claimEncounterSlot(level,participant.slot(),participant.field(),assigned,owners);
                }
                owners.addAll(assigned);
                result.add(new EncounterBinding(definition,index,anchor,participants.stream().map(ParticipantSlot::slot).toList()));
            } catch (IllegalArgumentException invalid) {
                problem(level,location+" → "+definition.path(),invalid.getMessage());
            }
        }
        encounters.put(level.id(),List.copyOf(result));
    }

    private record ParticipantSlot(EncounterPlan.Slot slot,String field) {}

    private List<ParticipantSlot> encounterParticipants(Definition level,Definition definition,JsonNode encounter) {
        var result=new ArrayList<ParticipantSlot>();
        var explicit=encounter.path("participantSlots");
        for (int i=0;i<explicit.size();i++) {
            String field="participantSlots["+i+"]";
            result.add(new ParticipantSlot(encounterSlot(explicit.get(i),field),field));
        }
        var inherited=encounter.path("participants");
        for (int i=0;i<inherited.size();i++) {
            String field="participants["+i+"]";
            var target=bind(definition,field,Kind.NPCS,inherited.get(i).asText());
            if (target==null) continue;
            var matching=placements.entrySet().stream().filter(entry->entry.getKey().level.equals(level.id())
                    && entry.getValue().count()>0 && entry.getValue().blueprint().equals(target.definition().id())).toList();
            if (target.fragment()!=null || matching.size()!=1 || matching.getFirst().getValue().count()!=1)
                throw new IllegalArgumentException(field+": NPC-Vorlage muss genau einem Platz entsprechen. Einen exakten Slot angeben.");
            result.add(new ParticipantSlot(new EncounterPlan.Slot(matching.getFirst().getKey().key,0),field));
        }
        return result;
    }

    private static EncounterPlan.Slot encounterSlot(JsonNode input,String field) {
        var slot=input.path("slot");
        if (input.path("placement").asText().isBlank() || !slot.isIntegralNumber() || !slot.canConvertToInt() || slot.intValue()<0)
            throw new IllegalArgumentException(field+": Platzierung und Slot ab 0 sind erforderlich.");
        return new EncounterPlan.Slot(input.path("placement").asText(),slot.intValue());
    }

    private void claimEncounterSlot(Definition level,EncounterPlan.Slot slot,String field,Set<EncounterPlan.Slot> assigned,
                                    Set<EncounterPlan.Slot> owners) {
        String label=slot.placement()+"["+slot.slot()+"]";
        var body=placements.get(new Placement(level.id(),slot.placement()));
        if (body==null || slot.slot()>=body.count())
            throw new IllegalArgumentException(field+": Unbekannter Platz im selben Gebiet: "+label);
        if (body.effective().values.path("protected").asBoolean())
            throw new IllegalArgumentException(field+": Geschützter NPC ist kein Gegner: "+label);
        if (!assigned.add(slot)) throw new IllegalArgumentException(field+": Begegnungsplatz doppelt belegt: "+label);
        if (owners.contains(slot)) throw new IllegalArgumentException(field+": Platz bereits einer Begegnung zugeordnet: "+label);
    }

    /** Check local ancestry and reserve the encounter's dependency edges for editor and release. */
    private void checkSummons(Definition encounter,JsonNode fields) {
        var authored=fields.path("summons");
        if ("BUDGETED".equals(fields.path("summonReward").asText()) && authored.isEmpty()) {
            problem(encounter,"summonReward","BUDGETED benötigt mindestens eine Beschwörung.");
        }
        if (authored.isEmpty() || authored.size()>32) return;
        var byKey=new LinkedHashMap<String,EncounterSummon>();
        boolean valid=true;
        int obstacles=0,pulses=0;
        for (int i=0;i<authored.size();i++) {
            var entry=authored.get(i);
            String field="summons["+i+"]";
            obstacles+=entry.path("obstacles").size();
            pulses+=entry.path("pulses").size();
            String key=entry.path("key").asText();
            String parent=entry.path("parent").asText(null);
            var target=bind(encounter,field+".npc",Kind.NPCS,entry.path("npc").asText());
            if (target==null || key.isBlank()) {
                valid=false;
                continue;
            }
            var body=effective.get(target.definition().id()).values;
            if (target.fragment()!=null || body.path("abstract").asBoolean() || body.path("protected").asBoolean()) {
                problem(encounter,field+".npc","Beschwörung benötigt eine konkrete, ungeschützte NPC-Vorlage.");
                valid=false;
                continue;
            }
            if (byKey.putIfAbsent(key,new EncounterSummon(target.definition(),key,parent,i))!=null) {
                problem(encounter,field+".key","Beschwörungsschlüssel doppelt: "+key);
                valid=false;
            }
        }
        if (obstacles>32 || pulses>32) {
            problem(encounter,"summons","Je Begegnung sind höchstens 32 Hindernisse und 32 Pulsfolgen erlaubt.");
            valid=false;
        }
        for (var entry:byKey.values()) {
            var ancestors=new LinkedHashSet<String>();
            var current=entry;
            while (current.parent()!=null) {
                ancestors.add(current.key());
                if (ancestors.contains(current.parent())) {
                    problem(encounter,"summons["+current.index()+"].parent","Zyklische Beschwörung über "+current.parent()+".");
                    valid=false;
                    break;
                }
                var parent=byKey.get(current.parent());
                if (parent==null) {
                    problem(encounter,"summons["+current.index()+"].parent","Unbekannte Elternbeschwörung: "+current.parent());
                    valid=false;
                    break;
                }
                current=parent;
            }
        }
        if (valid) summons.put(encounter.id(),List.copyOf(byKey.values()));
    }

    /** Validates local metadata plus a set of fields under the selected schema.
     * @param owner original definition for diagnostics and metadata
     * @param kind effective type of the fields
     * @param fields effective fields or a partial package overlay
     * @param prefix enclosing field for an overlay, or empty
     */
    private void checkShape(Definition owner, Kind kind, ObjectNode fields, String prefix) {
        if (!prefix.isEmpty()) {
            ContentSchema.validateFields(kind.getDirectory(), fields,
                    failure -> problem(owner, join(prefix, failure.field()), failure.message()));
            return;
        }
        var data = fields.deepCopy();
        var source = owner.data();
        for (String field : List.of("format", "id", "revision")) {
            data.set(field, source.get(field));
        }
        ContentSchema.validate(kind.getDirectory(), data,
                failure -> problem(owner, join(prefix, failure.field()), failure.message()));
    }

    /** Resolves the typed references marked by the applicable schema.
     * @param owner source of a reference
     * @param kind type describing this set of fields
     * @param fields original fields or an overlay
     * @param prefix enclosing field path for overlays, or empty
     */
    private void checkLinks(Definition owner, Kind kind, ObjectNode fields, String prefix) {
        ContentSchema.visit(kind.getDirectory(), fields, (field, value, schema) -> {
            JsonNode directory = schema.path("x-jadv-reference");
            if (!directory.isTextual() || !value.isTextual()) {
                return;
            }
            for (Kind target : Kind.values()) {
                if (target.getDirectory().equals(directory.asText())) {
                    String location = join(prefix, field);
                    var link = bind(owner, location, target, value.asText());
                    if (link != null && link.fragment() != null) {
                        checkFragment(owner, location, link, schema.path("x-jadv-fragment").asText());
                    }
                    break;
                }
            }
        });
    }

    /** Checks a named position or placement against the resolved level fields.
     * @param owner file containing the reference
     * @param field field containing the reference
     * @param link target level and fragment
     * @param type schema annotation naming the permitted fragment kind
     */
    private void checkFragment(Definition owner, String field, Reference link, String type) {
        JsonNode level = effective.get(link.definition().id()).values;
        String key = link.fragment();
        boolean valid = switch (type) {
            case "position" -> key.contains(",") || level.path("points").has(key);
            case "placement" -> PLACEMENTS.stream().map(level::path)
                    .anyMatch(entries -> entries.valueStream().anyMatch(entry -> entry.path("key").asText().equals(key)));
            default -> false;
        };
        if (!valid) {
            problem(owner, field, "missing " + type + " " + key + " in " + link.definition().path());
        }
    }

    /** Attempts to bind a reference and records the edge for project commands.
     * @param owner source definition
     * @param field reference field
     * @param kind expected target kind
     * @param reference readable reference
     * @return bound reference, or null if unavailable
     */
    private Reference bind(Definition owner, String field, Kind kind, String reference) {
        try {
            Reference result = project.resolve(kind, reference);
            UUID target = result.definition().id();
            outgoing.computeIfAbsent(owner.id(), ignored -> new LinkedHashSet<>()).add(target);
            incoming.computeIfAbsent(target, ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(owner.id(), ignored -> new LinkedHashSet<>()).add(owner.path() + " " + field);
            return result;
        } catch (IllegalArgumentException error) {
            problem(owner, field, error.getMessage());
            return null;
        }
    }

    /** Adds a location and message without duplicating earlier reports.
     * @param source original file
     * @param field field path
     * @param message reason
     */
    private void problem(Definition source, String field, String message) {
        problems.add(source.path() + " " + field + ": " + message);
    }

    /** Combines a nested validation path with its enclosing file field.
     * @param prefix enclosing field
     * @param field nested field
     * @return readable dot path
     */
    private static String join(String prefix, String field) {
        if (prefix.isEmpty() || field.isEmpty()) {
            return prefix + field;
        }
        return prefix + "." + field;
    }

    /** Accumulator used for an individual definition or placement only. */
    private static final class Values {
        /** Effective value for each field. */
        final ObjectNode fields = JsonNodeFactory.instance.objectNode();
        /** Source of each changed field. */
        final Map<String, String> origins = new LinkedHashMap<>();

        /** Adds local fields, replacing arrays and allowing individual object keys to override.
         * @param patch overlay properties
         * @param source provenance label
         */
        void overlay(JsonNode patch, String source) {
            merge(fields, patch, source, "");
        }

        /** Merges fields recursively so changes in distinct object keys survive.
         * @param target destination object owned by this accumulator
         * @param patch updated values
         * @param source provenance label
         * @param prefix property path for nested entries
         */
        private void merge(ObjectNode target, JsonNode patch, String source, String prefix) {
            patch.properties().forEach(entry -> {
                String field = entry.getKey();
                if (prefix.isEmpty() && METADATA.contains(field)) {
                    return;
                }
                String path = join(prefix, field);
                JsonNode value = entry.getValue();
                if (value.isObject()) {
                    ObjectNode child = target.path(field) instanceof ObjectNode existing
                            ? existing.deepCopy() : JsonNodeFactory.instance.objectNode();
                    merge(child, value, source, path);
                    target.set(field, child);
                } else {
                    origins.keySet().removeIf(key -> key.startsWith(path + "."));
                    target.set(field, value);
                }
                origins.put(path, source);
            });
        }

        /** @return independently readable results */
        Effective finish() {
            return new Effective(fields, origins);
        }
    }
}
