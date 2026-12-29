package de.jadventure.data.world;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.application.world.Persistence;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Reads and writes recursive attribute maps by ID in a local directory. */
public final class JsonAttributeStore implements Persistence.Store {
    /** Read unambiguous JSON with exact numeric values. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    /** Address syntax used to derive a flat file name within the directory. */
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]*/[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?");

    /** Existing directory for the addressed snapshot files, when configured. */
    private final Optional<Path> directory;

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
        this.directory = directory.map(path -> path.toAbsolutePath().normalize());
    }

    /** {@inheritDoc} */
    @Override
    public void save(String id, AttributeMap attributes) throws IOException {
        Path file = file(id);
        ObjectNode document = toObject(attributes);
        Path temporary = Files.createTempFile(file.getParent(), "snapshot-", ".json.tmp");
        try {
            JSON.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), document);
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
    public AttributeMap load(String id) throws IOException {
        Path file = file(id);
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            if (!(JSON.readTree(input) instanceof ObjectNode object)) {
                throw new IOException("Expected an attribute object in " + file);
            }
            return fromObject(object);
        }
    }

    /**
     * Map a {@code type/name[#number]} address to one file inside the snapshot directory.
     * @param id snapshot address
     * @return addressed snapshot file
     * @throws IllegalArgumentException if the ID does not have the expected syntax
     * @throws IOException if no snapshot directory is configured
     */
    private Path file(String id) throws IOException {
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid snapshot ID: " + id);
        }
        return directory.orElseThrow(() -> new IOException("Snapshot directory is not configured"))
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
