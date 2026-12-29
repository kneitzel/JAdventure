package de.jadventure.world.content;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** An immutable snapshot of the definitions discovered in one authoring directory. */
public final class WorldProject {

    /** Definition kinds and their on-disk directories and reference prefixes. */
    public enum Kind {
        /** Root project settings. */
        WORLD("World", "world"),
        /** Surface rules. */
        TERRAIN("Terrain", "terrain"),
        /** Maps and terrain layout. */
        MAPS("Maps", "map"),
        /** Playable levels. */
        LEVELS("Levels", "level"),
        /** Race definitions. */
        RACES("Races", "race"),
        /** Localized conversations. */
        DIALOGS("Dialogs", "dialog"),
        /** Character classes and starting equipment. */
        CLASSES("Classes", "class"),
        /** Player abilities. */
        SKILLS("Skills", "skill"),
        /** Item types. */
        ITEMS("Items", "item"),
        /** Enchantment types. */
        ENCHANTMENTS("Enchantments", "enchantment"),
        /** Non-player characters and templates. */
        NPCS("NPCs", "npc"),
        /** Loot tables. */
        LOOT_TABLES("LootTables", "loot"),
        /** Merchant offers. */
        VENDORS("Vendors", "vendor"),
        /** Quest definitions. */
        QUESTS("Quests", "quest"),
        /** Shared balancing profiles. */
        BALANCING("Balancing", "balancing"),
        /** Isolated test scenarios. */
        SCENARIOS("Scenarios", "scenario"),
        /** Encounter settings. */
        ENCOUNTERS("Encounters", "encounter"),
        /** Separately authored terrain chunks. */
        CHUNKS("Chunks", "chunk"),
        /** Model and animation assignments. */
        MODELS("Models", "model"),
        /** Ordered reusable field overlays. */
        FEATURES("Features", "feature");

        /** Directory and schema definition name. */
        @lombok.Getter
        private final String directory;
        /** Optional prefix in an author-facing reference. */
        @lombok.Getter
        private final String prefix;

        /**
         * Associates the path and reference vocabulary.
         * @param directory exact directory or root schema name
         * @param prefix reference prefix omitting the colon
         */
        Kind(String directory, String prefix) {
            this.directory = directory;
            this.prefix = prefix;
        }

        /**
         * Looks up a reference prefix.
         * @param prefix author-facing content kind
         * @return the corresponding kind
         * @throws IllegalArgumentException if it is unknown
         */
        public static Kind byPrefix(String prefix) {
            for (Kind kind : values()) {
                if (kind.prefix.equals(prefix)) {
                    return kind;
                }
            }
            throw new IllegalArgumentException("unknown reference kind " + prefix);
        }
    }

    /**
     * A file with stable identity and versioned, schema-checked data.
     * @param kind content kind inferred from the path
     * @param id stable definition identifier
     * @param revision positive authoring revision
     * @param path slash-separated project-relative file path
     * @param data parsed JSON fields
     */
    public record Definition(Kind kind, UUID id, long revision, String path, ObjectNode data) {
        /**
         * Takes a snapshot so callers cannot mutate the project's indexed data.
         * @param kind content kind
         * @param id stable identifier
         * @param revision authoring revision
         * @param path project-relative file path
         * @param data original data
         */
        public Definition {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(id);
            Objects.requireNonNull(path);
            data = data.deepCopy();
        }

        /**
         * Returns a copy suitable for constructing an edited definition.
         * @return independent copy of the parsed data
         */
        @Override
        public ObjectNode data() {
            return data.deepCopy();
        }
    }

    /**
     * A typed reference bound to a definition from this snapshot.
     * @param definition referenced definition with its identity and revision
     * @param fragment level point, coordinates or placement key, or null if absent
     */
    public record Reference(Definition definition, String fragment) { }

    /** Parser for strict UTF-8 JSON files with lossless decimal values. */
    public static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    /** Required project entry file. */
    public static final String MANIFEST = "World.json";

    /** Canonical authoring root. */
    private final Path root;
    /** Ordered index used for iteration and reference lookup. */
    private final Map<String, Definition> paths;
    /** Identity index shared across all content kinds. */
    private final Map<UUID, Definition> identities;
    /** World language used for localization fallbacks. */
    private final String language;

    /**
     * Stores a successfully read snapshot.
     * @param root canonical project directory
     * @param paths definitions ordered by portable path
     * @param identities definitions indexed by UUID
     * @param language locale of required default texts
     */
    private WorldProject(Path root, Map<String, Definition> paths, Map<UUID, Definition> identities,
                         String language) {
        this.root = root;
        this.paths = paths;
        this.identities = identities;
        this.language = language;
    }

    /**
     * Discovers content files and reports malformed definitions together.
     * @param directory path containing World.json
     * @return structurally valid project snapshot
     * @throws IOException if a file cannot be read or contains invalid data
     */
    public static WorldProject read(Path directory) throws IOException { return read(directory,null); }

    /** @param directory checked authoring folder @param bytes optional capture of the exact source bytes read
     * @return the same validated definitions visible in a normal project read
     * @throws IOException if a source is absent or invalid */
    public static WorldProject read(Path directory, Map<String,byte[]> bytes) throws IOException {
        Path root = directory.toRealPath();
        List<String> problems = new ArrayList<>();
        ObjectNode manifest = readFile(root.resolve(MANIFEST), MANIFEST, problems,bytes);
        String language = manifest == null ? "de" : manifest.path("defaultLocale").asText("de");
        Map<String, Definition> paths = new LinkedHashMap<>();
        Map<UUID, Definition> identities = new LinkedHashMap<>();
        add(Kind.WORLD, MANIFEST, manifest, language, paths, identities, problems);

        for (Kind kind : Kind.values()) {
            if (kind == Kind.WORLD) {
                continue;
            }
            Path folder = root.resolve(kind.getDirectory());
            if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
                problems.add(kind.getDirectory() + ": expected a directory without a symbolic link");
                continue;
            }
            try (var files = Files.walk(folder)) {
                for (Path file : files.sorted(Comparator.naturalOrder()).toList()) {
                    String path = portable(root.relativize(file));
                    if (Files.isSymbolicLink(file)) {
                        problems.add(path + ": symbolic links are not allowed in definition directories");
                    } else if (file.getFileName().toString().endsWith(".json") && !Files.isDirectory(file)) {
                        add(kind, path, readFile(file, path, problems,bytes), language, paths, identities, problems);
                    }
                }
            }
        }
        reject(problems);
        return new WorldProject(root, paths, identities, language);
    }

    /**
     * Checks a proposed set of definitions without touching an authoring directory.
     * @param definitions complete candidate contents, including World.json
     * @return checked, in-memory project suitable for a graph check
     * @throws IOException if a file identity, path or definition is invalid
     */
    public static WorldProject fromDefinitions(List<Definition> definitions) throws IOException {
        var roots = definitions.stream().filter(definition -> definition.path.equals(MANIFEST)).toList();
        if (roots.size() != 1) {
            throw new IOException("expected exactly one World.json");
        }
        Definition manifest = roots.getFirst();
        String language = manifest.data.path("defaultLocale").asText("de");
        List<String> problems = new ArrayList<>();
        Map<String, Definition> paths = new LinkedHashMap<>();
        Map<UUID, Definition> identities = new LinkedHashMap<>();
        Set<String> portablePaths = new HashSet<>();
        for (Definition definition : definitions.stream().sorted(Comparator
                .comparing((Definition entry) -> !entry.path.equals(MANIFEST))
                .thenComparing(Definition::path)).toList()) {
            String path = definition.path;
            if (!(definition.kind == Kind.WORLD ? MANIFEST.equals(path)
                    : path.startsWith(definition.kind.getDirectory() + "/") && path.endsWith(".json"))) {
                problems.add(path + ": path does not match definition kind");
            } else if (!portablePaths.add(Normalizer.normalize(path, Normalizer.Form.NFC).toLowerCase(Locale.ROOT))) {
                problems.add(path + ": duplicate or platform-dependent path");
            } else if (!definition.data.path("id").asText().equalsIgnoreCase(definition.id.toString())
                    || definition.data.path("revision").asLong() != definition.revision) {
                problems.add(path + ": metadata does not match the definition");
            } else {
                add(definition.kind, path, definition.data, language, paths, identities, problems);
            }
        }
        reject(problems);
        return new WorldProject(null, paths, identities, language);
    }

    /**
     * Returns the definitions in deterministic discovery order.
     * @return world followed by definitions grouped by type
     */
    public List<Definition> definitions() {
        return List.copyOf(paths.values());
    }

    /**
     * Looks up a definition independently of its current path.
     * @param id stable identity
     * @return current definition if present
     */
    public Optional<Definition> definition(UUID id) {
        return Optional.ofNullable(identities.get(id));
    }

    /**
     * Resolves a long or short reference using the known content kind.
     * @param expected kind derived from the typed field
     * @param reference readable path, with optional prefix and level fragment
     * @return target bound to a stable identity
     * @throws IllegalArgumentException if the syntax, kind or target is invalid
     */
    public Reference resolve(Kind expected, String reference) {
        String[] parts = reference.split("#", -1);
        String target = parts[0];
        String fragment = parts.length == 2 ? parts[1] : null;
        if (parts.length > 2 || fragment != null && (expected != Kind.LEVELS || fragment.isBlank())) {
            throw new IllegalArgumentException("invalid reference fragment in " + reference);
        }
        int colon = target.indexOf(':');
        if (colon >= 0) {
            Kind actual = Kind.byPrefix(target.substring(0, colon));
            if (actual != expected) {
                throw new IllegalArgumentException("expected " + expected.getPrefix() + " reference, got " + actual.getPrefix());
            }
            target = target.substring(colon + 1);
        }
        checkPath(target);
        String path = expected == Kind.WORLD && target.equals("World")
                ? MANIFEST : expected.getDirectory() + "/" + target + ".json";
        Definition definition = paths.get(path);
        if (definition == null) {
            throw new IllegalArgumentException("missing definition " + path);
        }
        return new Reference(definition, fragment);
    }

    /**
     * Writes an existing definition with canonical formatting using an atomic file replacement.
     * The snapshot is unchanged. Read it again after modifying a file.
     * @param definition existing definition or a new revision of the same identity and path
     * @throws IOException if validation or file replacement fails
     */
    public void save(Definition definition) throws IOException {
        if (root == null) {
            throw new IOException("an in-memory content preview has no authoring directory");
        }
        Definition original = paths.get(definition.path);
        if (original == null || original.kind != definition.kind || !original.id.equals(definition.id)) {
            throw new IOException(definition.path + ": save requires a definition from this project");
        }
        List<String> problems = new ArrayList<>();
        ObjectNode data = definition.data;
        String nextLanguage = definition.kind == Kind.WORLD ? data.path("defaultLocale").asText(language) : language;
        validate(definition.kind, definition.path, data, nextLanguage, problems);
        if (!nextLanguage.equals(language)) {
            for (Definition other : definitions()) {
                if (other.kind != Kind.WORLD) {
                    validate(other.kind, other.path, other.data, nextLanguage, problems);
                }
            }
        }
        if (definition.revision < original.revision
                || definition.revision == original.revision && !data.equals(original.data)) {
            problems.add(definition.path + " revision: a changed definition requires a newer revision");
        }
        if (!data.path("id").asText().equalsIgnoreCase(definition.id.toString())
                || data.path("revision").asLong() != definition.revision) {
            problems.add(definition.path + ": id and revision must match the JSON fields");
        }
        reject(problems);
        Path file = root.resolve(definition.path);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file)) {
            throw new IOException(definition.path + ": expected the original project file without symbolic links");
        }
        ObjectNode current = readFile(file, definition.path, problems,null);
        if (current != null && !current.equals(original.data)) {
            problems.add(definition.path + ": source changed since it was read");
        }
        reject(problems);
        Path temporary = Files.createTempFile(file.getParent(), ".definition-", ".tmp");
        try {
            Files.writeString(temporary, canonical(data));
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * Parses a single regular file and retains its local diagnostic on failure.
     * @param file physical file path
     * @param path portable project-relative path used in diagnostics
     * @param problems collector for read and parse errors
     * @param capture optional exact byte images beside their checked definitions
     * @return parsed JSON object, or null on error
     */
    private static ObjectNode readFile(Path file, String path, List<String> problems,Map<String,byte[]> capture) {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("expected a regular file without symbolic links");
            }
            byte[] bytes;
            try (var input=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
                bytes=input.readAllBytes();
            }
            var text=java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes));
            JsonNode data = JSON.readTree(text.toString());
            if (data instanceof ObjectNode object) {
                if (capture!=null) capture.put(path,bytes);
                return object;
            }
            problems.add(path + ": expected a JSON object");
        } catch (IOException failure) {
            problems.add(path + ": " + failure.getMessage());
        }
        return null;
    }

    /**
     * Validates one definition and attaches it to both indexes.
     * @param kind type inferred from the discovery directory
     * @param path exact project-relative path
     * @param data parsed object or null if parsing failed
     * @param language required standard locale
     * @param paths project path index
     * @param identities project UUID index
     * @param problems collector for diagnostics
     */
    private static void add(Kind kind, String path, ObjectNode data, String language,
                            Map<String, Definition> paths, Map<UUID, Definition> identities, List<String> problems) {
        if (data == null) {
            return;
        }
        int before = problems.size();
        try {
            checkPath(path);
        } catch (IllegalArgumentException failure) {
            problems.add(path + ": " + failure.getMessage());
        }
        validate(kind, path, data, language, problems);
        if (before != problems.size()) {
            return;
        }
        var definition = new Definition(kind, UUID.fromString(data.get("id").textValue()),
                data.get("revision").longValue(), path, data);
        Definition duplicate = identities.putIfAbsent(definition.id, definition);
        if (duplicate != null) {
            problems.add(path + " id: duplicate UUID " + definition.id + " already used by " + duplicate.path);
        }
        paths.put(path, definition);
    }

    /**
     * Checks local fields without requiring a referenced project or game database.
     * @param kind definition kind
     * @param path path for diagnostics
     * @param data fields under validation
     * @param language project default locale
     * @param problems collector for diagnostics
     */
    private static void validate(Kind kind, String path, ObjectNode data, String language, List<String> problems) {
        ContentSchema.validate(kind.getDirectory(), data,
                failure -> problems.add(path + " " + failure.field() + ": " + failure.message()));
        if (!data.has("extends") && data.path("features").isEmpty()) {
            checkLanguage(kind, path, data, language, problems::add);
        }
        if (data.path("id").isTextual()) {
            try {
                String value = data.get("id").textValue();
                if (!UUID.fromString(value).toString().equals(value.toLowerCase(Locale.ROOT))) {
                    problems.add(path + " id: expected a UUID");
                }
            } catch (IllegalArgumentException failure) {
                problems.add(path + " id: expected a UUID");
            }
        }
        if (!data.path("revision").canConvertToLong() || data.path("revision").asLong() < 1) {
            problems.add(path + " revision: expected a positive 64-bit integer");
        }
    }

    /**
     * Checks translations in the world default language.
     * @param kind definition kind
     * @param path diagnostic source path
     * @param data original or effective field values
     * @param language world default locale
     * @param problems collector for missing texts
     */
    static void checkLanguage(Kind kind, String path, ObjectNode data, String language, Consumer<String> problems) {
        ContentSchema.visit(kind.getDirectory(), data, (field, value, schema) -> {
            if (schema.path("x-jadv-localized").asBoolean() && value.isObject()) {
                JsonNode translation = value.path(language);
                if (!(translation.isTextual() && !translation.textValue().isBlank())
                        && !(translation.isObject() && !translation.isEmpty())) {
                    problems.accept(path + " " + field + "." + language + ": missing default text");
                }
            }
        });
    }

    /**
     * Checks that authoring paths can be used as portable project-local identifiers.
     * @param path relative path or reference without a fragment
     * @throws IllegalArgumentException if the path contains invalid segments
     */
    private static void checkPath(String path) {
        for (String segment : path.split("/", -1)) {
            if (segment.isBlank() || segment.equals(".") || segment.equals("..")
                    || segment.indexOf('\\') >= 0 || segment.indexOf(':') >= 0 || segment.indexOf('#') >= 0
                    || segment.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("invalid relative content path " + path);
            }
        }
    }

    /**
     * Converts a platform path to the authoring path notation.
     * @param relative project-relative path
     * @return slash-separated path
     */
    private static String portable(Path relative) {
        return relative.toString().replace(relative.getFileSystem().getSeparator(), "/");
    }

    /** @param value one complete source object
     * @return canonical project JSON, including its terminating newline
     * @throws IOException if the object cannot be serialized */
    public static String canonical(ObjectNode value) throws IOException {
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(sorted(value))+"\n";
    }

    /**
     * Canonicalizes object keys while preserving authored array order.
     * @param value JSON value
     * @return a value in canonical key order
     */
    private static JsonNode sorted(JsonNode value) {
        if (value instanceof ObjectNode object) {
            ObjectNode result = JSON.createObjectNode();
            object.properties().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(field -> result.set(field.getKey(), sorted(field.getValue())));
            return result;
        }
        if (value.isArray()) {
            var result = JSON.createArrayNode();
            value.forEach(child -> result.add(sorted(child)));
            return result;
        }
        return value;
    }

    /**
     * Reports all collected definition errors.
     * @param problems validation diagnostics
     * @throws IOException when at least one error occurred
     */
    private static void reject(List<String> problems) throws IOException {
        if (!problems.isEmpty()) {
            throw new IOException(String.join("\n", problems));
        }
    }
}
