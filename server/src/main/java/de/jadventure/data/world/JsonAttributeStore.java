package de.jadventure.data.world;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.application.world.Store;
import de.jadventure.model.world.AttributeMap;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Persist recursive snapshots in a local directory with optional authored world definitions.
 *
 * <p>Ordinary loads consult the current committed snapshot image and saved files, with bundled definitions available
 * where applicable. When an active world is supplied, its edition controls authored definition lookup. Retired
 * addresses stay absent.</p>
 *
 * <p>An atomic batch replaces the complete commit image after applying the version and retirement checks in {@link
 * Store}. Single snapshot files and commit images are written through the same complete-document replacement
 * helper.</p>
 */
public final class JsonAttributeStore implements Store {
    /** Read unambiguous JSON with exact numeric values. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    /** Address syntax used to derive a flat file name within the directory. */
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]*/[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?");
    /** Resource directories for bundled definitions by address type. */
    private static final Map<String, String> BUNDLED_DIRECTORIES =
            Map.of("map", "/maps/", "npc", "/npcs/", "item", "/items/",
                    "quest-catalog", "/quest-catalogs/", "market", "/markets/", "recipe", "/recipes/",
                    "gathering-site", "/gathering-sites/");
    /** Types whose definitions belong to the independently selected offline world. */
    private static final Set<String> WORLD_DEFINITIONS = Set.of("map", "npc", "item", "quest-catalog", "run-catalog", "market", "recipe", "gathering-site", "equipment-profile");
    /** One authoritative file for all addresses enrolled in atomic snapshots. */
    private static final String COMMITTED_FILE = ".possessions.json";

    /** A retired address shadows any old standalone file or bundled definition. */
    private static final String RETIRED = "retired";

    /** Existing directory for the addressed snapshot files, when configured. */
    private final Optional<Path> directory;
    /** Configured complete authoring edition, independent of the snapshot directory. */
    private final Optional<Map<String, AttributeMap>> world;

    /**
     * Select a directory for subsequent saves and loads.
     * @param directory snapshot directory
     */
    public JsonAttributeStore(Path directory) {
        this(Optional.of(directory));
    }

    /**
     * Select a directory or leave file access disabled until one is configured.
     * @param directory snapshot directory, when configured
     */
    public JsonAttributeStore(Optional<Path> directory) {
        this(directory, Optional.empty());
    }

    /**
     * Open private saves with an optional complete and immutable authoring edition.
     * @param directory snapshot directory
     * @param world captured definitions, when offline publication is configured
     */
    public JsonAttributeStore(Optional<Path> directory, Optional<Map<String, AttributeMap>> world) {
        this.directory = directory.map(path -> path.toAbsolutePath().normalize());
        this.world = world.map(Map::copyOf);
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void save(String id, AttributeMap attributes) throws IOException {
        Path file = file(id);
        Map<String, Object> committed = committed();
        requireWritable(committed, id);
        if (committed.get(id) instanceof AttributeMap previous) {
            if (previous.snapshotVersion() != attributes.snapshotVersion()) {
                throw new IOException("Snapshot changed since it was loaded: " + id);
            }
            committed.put(id, attributes);
            writeAttributes(file.resolveSibling(COMMITTED_FILE), new AttributeMap(committed));
        } else {
            writeAttributes(file, attributes);
        }
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void saveAll(Map<String, AttributeMap> snapshots) throws IOException {
        saveAll(snapshots, Set.of());
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void saveAll(Map<String, AttributeMap> snapshots, Set<String> retired) throws IOException {
        saveBatch(snapshots, retired, Set.of());
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void saveForOwners(Map<String, AttributeMap> snapshots, Set<String> required) throws IOException {
        if (required.isEmpty()) {
            saveAll(snapshots);
        } else {
            saveBatch(snapshots, Set.of(), required);
        }
    }

    /**
     * Apply version, existence and retirement checks to the same committed image.
     * @param snapshots changes to save together
     * @param retired exact addresses becoming permanently unavailable
     * @param required player snapshot addresses that must still exist
     * @throws IOException if a required snapshot or write basis no longer exists
     */
    private void saveBatch(Map<String, AttributeMap> snapshots, Set<String> retired, Set<String> required) throws IOException {
        if (snapshots.isEmpty() && retired.isEmpty()) {
            return;
        }
        Map<String, Object> committed = committed();
        for (String id : required) {
            Object value = committed.get(id);
            if (RETIRED.equals(value) || value == null && !Files.isRegularFile(file(id), LinkOption.NOFOLLOW_LINKS)) {
                throw new NoSuchFileException(id);
            }
        }
        for (var entry : snapshots.entrySet()) {
            String id = entry.getKey();
            file(id);
            requireWritable(committed, id);
            AttributeMap update = entry.getValue();
            long version = update.snapshotVersion();
            if (committed.get(id) instanceof AttributeMap previous) {
                if (version == 0 || version - 1 != previous.snapshotVersion()) {
                    throw new IOException("Snapshot changed since it was loaded: " + id);
                }
            } else if (version > 1) {
                throw new IOException("Missing earlier committed snapshot: " + id);
            }
            committed.put(id, update);
        }
        for (String id : retired) {
            file(id);
            if (snapshots.containsKey(id)) {
                throw new IOException("Cannot update and retire the same snapshot: " + id);
            }
            committed.put(id, RETIRED);
        }
        String first = snapshots.isEmpty() ? retired.iterator().next() : snapshots.keySet().iterator().next();
        writeAttributes(file(first).resolveSibling(COMMITTED_FILE), new AttributeMap(committed));
    }

    /**
     * Reject stale writes after an exact snapshot address was permanently retired.
     * @param committed authoritative current image
     * @param id addressed snapshot
     * @throws IOException if the address is retired
     */
    private void requireWritable(Map<String, Object> committed, String id) throws IOException {
        if (world.isPresent() && isDefinition(id) && !id.startsWith("market/")) {
            throw new IOException("World definitions belong to the selected offline edition: " + id);
        }
        if (RETIRED.equals(committed.get(id))) {
            throw new IOException("Snapshot address is retired: " + id);
        }
    }

    /**
     * Determine whether a canonical store address belongs to the selected definition edition.
     * @param id addressed snapshot or definition
     * @return whether the first segment names a supported definition type
     */
    private static boolean isDefinition(String id) {
        return id.indexOf('/') > 0 && WORLD_DEFINITIONS.contains(id.substring(0, id.indexOf('/')));
    }

    /** {@inheritDoc} */
    @Override
    public synchronized Set<String> savedAddresses(String type) throws IOException {
        Path directory = file(type + "/listing").getParent();
        String prefix = type + "/";
        var addresses = new HashSet<String>();
        try (var files = Files.newDirectoryStream(directory, type + "~*.json")) {
            for (Path path : files) {
                String name = path.getFileName().toString();
                String id = prefix + name.substring(prefix.length(), name.length() - ".json".length());
                if (ID.matcher(id).matches()) {
                    addresses.add(id);
                }
            }
        }
        committed().forEach((id, snapshot) -> {
            if (id.startsWith(prefix)) {
                if (RETIRED.equals(snapshot)) {
                    addresses.remove(id);
                } else {
                    addresses.add(id);
                }
            }
        });
        return Set.copyOf(addresses);
    }

    /**
     * Replace a complete stored JSON document in one filesystem operation.
     * @param destination destination JSON file
     * @param attributes complete document
     * @throws IOException if the document cannot be written, forced or atomically replaced
     */
    public static void writeAttributes(Path destination, AttributeMap attributes) throws IOException {
        Path file = destination.toAbsolutePath();
        ObjectNode document = toObject(attributes);
        Path temporary = Files.createTempFile(file.getParent(), "snapshot-", ".json.tmp");
        try {
            JSON.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), document);
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    /** {@inheritDoc} */
    @Override
    public synchronized AttributeMap load(String id) throws IOException {
        Object entry = committed().get(id);
        if (RETIRED.equals(entry)) {
            throw new NoSuchFileException(id);
        }
        if (world.isPresent() && isDefinition(id)) {
            AttributeMap definition = world.orElseThrow().get(id);
            if (definition == null) {
                throw new NoSuchFileException(id, null, "Missing from the active world edition");
            }
            return id.startsWith("market/") ? marketDefinition(id, definition, entry) : definition;
        }
        try {
            Path file = file(id);
            if (entry instanceof AttributeMap snapshot) {
                return snapshot;
            }
            try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                return read(input, id);
            }
        } catch (NoSuchFileException missing) {
            int separator = id.indexOf('/');
            String resourceDirectory = BUNDLED_DIRECTORIES.get(id.substring(0, separator));
            if (resourceDirectory == null) {
                throw missing;
            }
            String resource = resourceDirectory + id.substring(separator + 1) + ".json";
            try (var input = JsonAttributeStore.class.getResourceAsStream(resource)) {
                if (input == null) {
                    throw missing;
                }
                return read(input, id);
            }
        }
    }

    /**
     * Use the newest persisted merchant stock or the initial authored stock when no save exists.
     * @param id canonical market address
     * @param definition checked authored market attributes
     * @param entry authoritative batch entry, if the market has entered a committed transaction
     * @return effective market for the current edition
     * @throws IOException if a saved standalone market exists but cannot be read
     */
    private AttributeMap marketDefinition(String id, AttributeMap definition, Object entry) throws IOException {
        if (entry instanceof AttributeMap snapshot) {
            return applyMarketRules(definition, snapshot);
        }
        if (directory.isPresent()) {
            try {
                return applyMarketRules(definition, readAttributes(file(id)));
            } catch (NoSuchFileException absent) {
                return definition;
            }
        }
        return definition;
    }

    /**
     * Apply the current merchant placement and tariffs to the exact saved stock and buyback grants.
     * @param definition checked authored market attributes
     * @param snapshot last saved finite stock
     * @return effective market with persistent stock, ownership and optimistic version
     */
    private static AttributeMap applyMarketRules(AttributeMap definition, AttributeMap snapshot) {
        var effective = new LinkedHashMap<>(snapshot.values());
        for (String field : List.of("area", "placement", "rates")) {
            effective.put(field, definition.values().get(field));
        }
        return new AttributeMap(effective);
    }

    /**
     * Load the current complete committed batch image, if present.
     * @return mutable map of detached snapshots used while staging a new image
     * @throws IOException if the committed image exists but cannot be read or is malformed
     */
    private Map<String, Object> committed() throws IOException {
        if (directory.isEmpty()) {
            return new LinkedHashMap<>();
        }
        try (var input = Files.newInputStream(directory.orElseThrow().resolve(COMMITTED_FILE), LinkOption.NOFOLLOW_LINKS)) {
            var snapshots = read(input, COMMITTED_FILE).values();
            for (var entry : snapshots.entrySet()) {
                if (!ID.matcher(entry.getKey()).matches()
                        || !(entry.getValue() instanceof AttributeMap) && !RETIRED.equals(entry.getValue())) {
                    throw new IOException("Invalid committed snapshot: " + entry.getKey());
                }
            }
            return new LinkedHashMap<>(snapshots);
        } catch (NoSuchFileException absent) {
            return new LinkedHashMap<>();
        }
    }

    /**
     * Read one attribute document from an exact file with no bundled fallback.
     * @param file source JSON file
     * @return decoded attribute map
     * @throws IOException if the file is absent, a symbolic link or invalid
     */
    public static AttributeMap readAttributes(Path file) throws IOException {
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return read(input, file.toString());
        }
    }

    /**
     * Read a local attribute file without consuming bytes beyond the configured bound.
     * @param file source JSON file
     * @param maximumBytes positive supported number of bytes
     * @return checked attributes
     * @throws IOException if the file exceeds the bound, is absent, a symbolic link or invalid
     * @throws IllegalArgumentException if the bound is not representable
     */
    public static AttributeMap readAttributes(Path file, int maximumBytes) throws IOException {
        if (maximumBytes <= 0 || maximumBytes == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid attribute input size bound");
        }
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(maximumBytes + 1);
            if (bytes.length > maximumBytes) {
                throw new IOException("Attribute file exceeds " + maximumBytes + " bytes: " + file);
            }
            return read(new ByteArrayInputStream(bytes), file.toString());
        }
    }

    /**
     * Format inspected attributes with the ordinary snapshot JSON encoder.
     * @param attributes canonical attributes to display
     * @return ordinary JSON object text
     * @throws IOException if the attribute document cannot be encoded
     */
    public static String formatAttributes(AttributeMap attributes) throws IOException {
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(toObject(attributes));
    }

    /**
     * Encode a database text value using the same exact attribute representation as a file.
     * @param attributes complete detached snapshot
     * @return compact JSON
     * @throws IOException if the snapshot cannot be encoded
     */
    public static String encode(AttributeMap attributes) throws IOException {
        return JSON.writeValueAsString(toObject(attributes));
    }

    /**
     * Parse an in-memory authoring document using the ordinary attribute format.
     * @param document checked-size JSON supplied by a local authoring tool
     * @return decoded attribute object
     * @throws IOException if the input is malformed or has an invalid attribute representation
     */
    public static AttributeMap parseAttributes(String document) throws IOException {
        return decode(document, "authoring fields");
    }

    /**
     * Decode a database text value by the same rules as a file.
     * @param document stored JSON snapshot
     * @param id addressed snapshot
     * @return complete detached snapshot
     * @throws IOException if the value cannot be decoded
     */
    static AttributeMap decode(String document, String id) throws IOException {
        try (var input = new java.io.ByteArrayInputStream(document.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            return read(input, id);
        }
    }

    /**
     * Check that a snapshot address can be used by every storage profile.
     * @param id snapshot address
     * @throws IllegalArgumentException if the format is invalid
     */
    static void validateId(String id) {
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid snapshot ID: " + id);
        }
    }

    /**
     * Read a disk or bundled snapshot with the same attribute decoder.
     * @param input snapshot input
     * @param id snapshot address for diagnostics
     * @return decoded attribute object
     * @throws IOException if the input cannot be decoded as attributes
     */
    private static AttributeMap read(InputStream input, String id) throws IOException {
        if (!(JSON.readTree(input) instanceof ObjectNode object)) {
            throw new IOException("Expected an attribute object in " + id);
        }
        return fromObject(object);
    }

    /**
     * Map a {@code type/name[#number]} address to one file inside the snapshot directory.
     * @param id snapshot address
     * @return addressed snapshot file
     * @throws IllegalArgumentException if the ID does not have the expected syntax
     * @throws IOException if no snapshot directory is configured
     */
    private Path file(String id) throws IOException {
        validateId(id);
        return directory.orElseThrow(() -> new NoSuchFileException(id, null, "Snapshot directory is not configured"))
                .resolve(id.replace('/', '~') + ".json");
    }

    /**
     * Encode the attributes as ordinary JSON fields.
     * @param attributes object values
     * @return JSON object with recursively encoded values
     */
    private static ObjectNode toObject(AttributeMap attributes) {
        ObjectNode object = JSON.createObjectNode();
        attributes.values().forEach((key, value) -> object.set(key, toJson(value)));
        return object;
    }

    /**
     * Encode a scalar, an object or an ordered list.
     * @param value supported attribute value
     * @return matching JSON value
     */
    private static JsonNode toJson(Object value) {
        return switch (value) {
            case AttributeMap nested -> toObject(nested);
            case List<?> items -> {
                var array = JSON.createArrayNode();
                items.forEach(item -> array.add(toJson(item)));
                yield array;
            }
            case null, default -> JSON.valueToTree(value);
        };
    }

    /**
     * Convert JSON fields to a recursive attribute map.
     * @param object JSON object
     * @return detached attributes
     * @throws IOException if a value falls outside the JSON snapshot format
     */
    private static AttributeMap fromObject(ObjectNode object) throws IOException {
        var attributes = new LinkedHashMap<String, Object>();
        for (var field : object.properties()) {
            attributes.put(field.getKey(), fromJson(field.getValue()));
        }
        return new AttributeMap(attributes);
    }

    /**
     * Decode a JSON node as a technology-independent attribute value.
     * @param node JSON node
     * @return scalar, attribute map or list
     * @throws IOException if the node type is unsupported
     */
    private static Object fromJson(JsonNode node) throws IOException {
        return switch (node.getNodeType()) {
            case OBJECT -> fromObject((ObjectNode) node);
            case ARRAY -> {
                var items = new ArrayList<>();
                for (JsonNode child : node) {
                    items.add(fromJson(child));
                }
                yield items;
            }
            case STRING -> node.textValue();
            case BOOLEAN -> node.booleanValue();
            case NUMBER -> node.isIntegralNumber() ? node.bigIntegerValue() : node.decimalValue();
            case NULL -> null;
            default -> throw new IOException("Unsupported JSON node: " + node.getNodeType());
        };
    }
}
