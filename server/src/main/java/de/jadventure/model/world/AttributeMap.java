package de.jadventure.model.world;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * An immutable snapshot of named values, nested maps and ordered lists.
 *
 * <p>Construct a map from structured attribute values or use {@link #of(Class, Map)} to add
 * the reserved concrete class marker. Construction detaches nested collections and
 * normalizes integral values. {@link #require(String, Class)} and
 * {@link #requireList(String, Class)} report a missing or incompatible value at the
 * requested key. The map contains values only; {@link Attributes} interprets a value
 * as an embedded object or an external reference.</p>
 *
 * @param values attributes in document order
 */
public record AttributeMap(Map<String, Object> values) {
    /** Optional version of a root snapshot changed by an atomic multi-object commit. */
    public static final String SNAPSHOT_VERSION = "snapshotVersion";
    /** Reserved name for the full Java class name of a typed map. */
    private static final String CLASS = "class";

    /**
     * Snapshot the attributes and any mutable lists.
     * @throws IllegalArgumentException if a value falls outside the supported JSON value types
     */
    public AttributeMap {
        var copy = new LinkedHashMap<String, Object>();
        values.forEach((key, value) -> copy.put(Objects.requireNonNull(key, "attribute name"), copyValue(value)));
        values = Collections.unmodifiableMap(copy);
    }

    /**
     * Construct an object's map with its complete Java class name.
     * @param type class of the object represented
     * @param attributes attributes owned by the object
     * @return detached typed snapshot
     * @throws IllegalArgumentException if attributes already include the reserved class key
     */
    public static AttributeMap of(Class<?> type, Map<String, ?> attributes) {
        if (attributes.containsKey(CLASS)) {
            throw new IllegalArgumentException("Reserved attribute: " + CLASS);
        }
        var values = new LinkedHashMap<String, Object>();
        values.put(CLASS, type.getName());
        values.putAll(attributes);
        return new AttributeMap(values);
    }

    /**
     * Check the persisted class against the type already chosen by the caller.
     * @param type expected class
     * @throws IllegalArgumentException if the saved class name does not match
     */
    public void requireClass(Class<?> type) {
        if (!type.getName().equals(require(CLASS, String.class))) {
            throw new IllegalArgumentException("Expected class " + type.getName());
        }
    }

    /**
     * Obtain a required attribute of the expected type.
     * @param name attribute name
     * @param type expected type
     * @param <T> expected value type
     * @return matching value
     * @throws IllegalArgumentException if the value is missing or of a different type
     */
    public <T> T require(String name, Class<T> type) {
        Object value = values.get(name);
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException("Invalid " + name + ", expected " + type.getSimpleName());
        }
        return type.cast(value);
    }

    /**
     * Obtain an ordered list with the expected element type.
     * @param name attribute name
     * @param elementType expected type of every item
     * @param <T> expected element type
     * @return immutable typed list
     * @throws IllegalArgumentException if the list or an item does not match
     */
    public <T> List<T> requireList(String name, Class<T> elementType) {
        List<?> list = require(name, List.class);
        return list.stream().map(value -> {
            if (!elementType.isInstance(value)) {
                throw new IllegalArgumentException("Invalid item in " + name + ", expected "
                        + elementType.getSimpleName());
            }
            return elementType.cast(value);
        }).toList();
    }

    /**
     * Read the committed version of a snapshot with zero as the legacy default.
     * @return nonnegative snapshot version
     * @throws IllegalArgumentException if the saved version is not a nonnegative integer
     * @throws ArithmeticException if the saved version exceeds the long range
     */
    public long snapshotVersion() {
        if (!values.containsKey(SNAPSHOT_VERSION)) {
            return 0;
        }
        long version = require(SNAPSHOT_VERSION, BigInteger.class).longValueExact();
        if (version < 0) {
            throw new IllegalArgumentException("Negative snapshot version");
        }
        return version;
    }

    /**
     * Normalize integral numbers and snapshot nested lists.
     * @param value supplied attribute value
     * @return supported immutable value
     * @throws IllegalArgumentException if the supplied type is unsupported
     */
    private static Object copyValue(Object value) {
        return switch (value) {
            case null -> null;
            case String ignored -> value;
            case Boolean ignored -> value;
            case Integer number -> BigInteger.valueOf(number.longValue());
            case Long number -> BigInteger.valueOf(number);
            case BigInteger ignored -> value;
            case BigDecimal ignored -> value;
            case AttributeMap ignored -> value;
            case List<?> list -> list.stream().map(AttributeMap::copyValue).toList();
            default -> throw new IllegalArgumentException("Unsupported attribute type: " + value.getClass().getName());
        };
    }
}
