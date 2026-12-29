package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.AttributeObject;
import de.jadventure.model.world.Attributes;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.Objects;

/** Saves, loads and copies game objects using the concrete classes named in their snapshots. */
public final class Persistence {
    /** Storage port for snapshots addressed by ID. */
    private final Store store;

    /**
     * Configure the store used for addressed snapshots.
     * @param store selected storage adapter
     */
    public Persistence(Store store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Save a root object and its embedded state under an ID derived from the object.
     * @param object object to save
     * @throws IOException if the snapshot cannot be written
     * @throws IllegalArgumentException if the class has no ID rule or public attribute constructor,
     *                                  or if the store rejects the derived ID
     */
    public void save(GameObject object) throws IOException {
        String id = PersistenceId.getId(object);
        AttributeMap attributes = object.attributes();
        attributes.requireClass(object.getClass());
        attributesConstructor(object.getClass());
        store.save(id, attributes);
    }

    /**
     * Load the snapshot by ID and invoke the constructor recorded in its class attribute.
     * @param id snapshot address
     * @param <T> game object type expected by the caller
     * @return restored object of the saved concrete class
     * @throws IOException if the snapshot is missing, malformed or cannot restore a game object
     */
    @SuppressWarnings("unchecked")
    public <T extends GameObject> T load(String id) throws IOException {
        AttributeMap attributes = store.load(id);
        try {
            // The assignment at the call site checks any narrower type than GameObject.
            return (T) restore(attributes, GameObject.class);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid snapshot for " + id + ": " + invalid.getMessage(), invalid);
        }
    }

    /**
     * Reconstruct an existing game object and its embedded state in memory.
     * @param source game object whose attributes to copy
     * @param <T> type of the source game object
     * @return a new object with the source's concrete class and saved state
     * @throws IllegalArgumentException if the object's attributes cannot be restored
     */
    @SuppressWarnings("unchecked")
    public <T extends GameObject> T copy(T source) {
        // GameObject.attributes() records the source's concrete class, which is a subtype of T.
        return (T) restore(source.attributes(), source.getClass());
    }

    /**
     * Construct an object from its own map and the same resolver for its children.
     * @param attributes saved object snapshot
     * @param expectedType expected type at this position in the object tree
     * @param <V> expected object type
     * @return restored object
     */
    private <V extends AttributeObject> V restore(AttributeMap attributes, Class<V> expectedType) {
        Constructor<? extends V> constructor = constructor(attributes, expectedType);
        try {
            return constructor.newInstance(new Attributes(attributes, this::restore));
        } catch (InvocationTargetException invalid) {
            Throwable cause = invalid.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            if (cause instanceof IllegalArgumentException argument) {
                throw argument;
            }
            throw new IllegalArgumentException("Cannot restore " + constructor.getDeclaringClass().getName(), cause);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalArgumentException("Cannot invoke " + constructor, failure);
        }
    }

    /**
     * Resolve the saved class without initializing it, then check its restoration contract.
     * @param attributes saved object snapshot
     * @param expectedType expected type at this position
     * @param <V> expected object type
     * @return saved concrete class's attribute constructor
     */
    private static <V extends AttributeObject> Constructor<? extends V> constructor(
            AttributeMap attributes, Class<V> expectedType) {
        String className = attributes.require("class", String.class);
        Class<?> savedClass;
        try {
            savedClass = Class.forName(className, false, Persistence.class.getClassLoader());
        } catch (ClassNotFoundException missing) {
            throw new IllegalArgumentException("Unknown saved class " + className, missing);
        }
        if (!expectedType.isAssignableFrom(savedClass)) {
            throw new IllegalArgumentException("Unexpected saved class " + className
                    + " for " + expectedType.getName());
        }
        return attributesConstructor(savedClass.asSubclass(expectedType));
    }

    /**
     * Verify the public restoration contract of a concrete class.
     * @param type class to inspect
     * @param <V> attribute object type
     * @return its public attribute constructor
     */
    private static <V extends AttributeObject> Constructor<V> attributesConstructor(Class<V> type) {
        if (!Modifier.isPublic(type.getModifiers()) || Modifier.isAbstract(type.getModifiers())) {
            throw new IllegalArgumentException("Expected a public concrete saved type: " + type.getName());
        }
        try {
            return type.getConstructor(Attributes.class);
        } catch (NoSuchMethodException missing) {
            throw new IllegalArgumentException("Missing public Attributes constructor on " + type.getName(), missing);
        }
    }

    /** Storage port for snapshots addressed by ID. */
    public interface Store {
        /**
         * Write a snapshot under an ID.
         * @param id snapshot address
         * @param attributes complete saved object
         * @throws IOException if writing fails
         */
        void save(String id, AttributeMap attributes) throws IOException;

        /**
         * Read the snapshot at an ID.
         * @param id snapshot address
         * @return decoded attribute map
         * @throws IOException if loading or decoding fails
         */
        AttributeMap load(String id) throws IOException;
    }
}
