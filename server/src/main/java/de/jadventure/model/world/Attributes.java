package de.jadventure.model.world;

import java.util.List;
import java.util.Objects;

/**
 * Constructor input for typed attributes and restoration of nested objects.
 *
 * <p>Use typed readers while constructing restored state. {@link #require(String, Class)}
 * rejects absent or incompatible data. {@link #valueOr(String, Class, Object)} supplies a
 * default only for an absent or null value. {@link #object(String, Class)} restores an
 * embedded snapshot and {@link #reference(String, Class)} delegates a saved address to the
 * configured resolver. The resolver defines how external references are loaded.</p>
 *
 * @param map saved values for the object being restored
 * @param resolver the configured resolver for nested objects
 */
public record Attributes(AttributeMap map, Resolver resolver) {
    /** Require a snapshot and resolver. */
    public Attributes {
        Objects.requireNonNull(map, "attribute map");
        Objects.requireNonNull(resolver, "object resolver");
    }

    /**
     * Read a required compatible value.
     * @param name attribute name
     * @param type expected value type
     * @param <T> requested value type
     * @return saved value
     */
    public <T> T require(String name, Class<T> type) {
        return map.require(name, type);
    }

    /**
     * Read a UUID in its canonical form.
     * @param name key holding the UUID
     * @return the exact saved identity
     */
    public java.util.UUID canonicalUuid(String name) {
        String value = require(name, String.class);
        var uuid = java.util.UUID.fromString(value);
        if (!uuid.toString().equals(value)) {
            throw new IllegalArgumentException("Non-canonical UUID at " + name + ": " + value);
        }
        return uuid;
    }

    /**
     * Read a value or its default if absent or null.
     * @param name attribute name
     * @param type expected value type
     * @param fallback value used for an absent or null attribute
     * @param <T> requested value type
     * @return restored value or fallback
     */
    public <T> T valueOr(String name, Class<T> type, T fallback) {
        return map.values().get(name) == null ? fallback : require(name, type);
    }

    /**
     * Restore a nested object using its saved concrete type.
     * @param name attribute name
     * @param type expected object type
     * @param <T> expected object type
     * @return restored nested object
     */
    public <T extends AttributeObject> T object(String name, Class<T> type) {
        return resolver.restore(require(name, AttributeMap.class), type);
    }

    /**
     * Resolve a reference to a separately stored object.
     * @param name attribute holding the object's ID
     * @param type expected object type
     * @param <T> expected object type
     * @return restored object at that ID
     * @throws IllegalArgumentException if the reference cannot be resolved
     */
    public <T extends AttributeObject> T reference(String name, Class<T> type) {
        return resolver.load(require(name, String.class), type);
    }

    /**
     * Restore the elements of an ordered list using their saved concrete types.
     * @param name attribute name
     * @param type expected element type
     * @param <T> expected element type
     * @return immutable list of restored elements
     */
    public <T extends AttributeObject> List<T> objects(String name, Class<T> type) {
        return map.requireList(name, AttributeMap.class).stream()
                .map(attributes -> resolver.restore(attributes, type))
                .toList();
    }

    /** Resolves embedded attributes and links to separately stored objects. */
    @FunctionalInterface
    public interface Resolver {
        /**
         * Restore an object compatible with the expected type.
         * @param map saved snapshot
         * @param type expected object type
         * @param <T> expected object type
         * @return restored object
         */
        <T extends AttributeObject> T restore(AttributeMap map, Class<T> type);

        /**
         * Resolve a separately stored object.
         * @param id stored object ID
         * @param type expected object type
         * @param <T> expected object type
         * @return restored object at that ID
         * @throws IllegalArgumentException if the reference cannot be resolved
         */
        default <T extends AttributeObject> T load(String id, Class<T> type) {
            throw new IllegalArgumentException("Object reference cannot be resolved: " + id);
        }
    }
}
