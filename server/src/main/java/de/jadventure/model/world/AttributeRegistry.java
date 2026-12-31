package de.jadventure.model.world;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Typed restoration functions indexed by their stable snapshot class names.
 *
 * <p>Each {@link Binding} describes the supported concrete type, its restoration function
 * and the generated keys it owns. {@link #require(String, Class)} resolves an explicit
 * binding compatible with the expected type. It never uses the persisted name to load an
 * arbitrary Java class.</p>
 *
 * <p>Use {@link #capture(Supplier)} when an operation must use a particular registry across
 * all nested snapshots. Generated writers add fields from the concrete type and registered ancestors. They complement the
 * explicit projections already written by their owners.</p>
 */
public final class AttributeRegistry {
    /** The registry used by one snapshot, including its embedded objects. */
    private static final ScopedValue<AttributeRegistry> CAPTURE = ScopedValue.newInstance();
    /** All compatible snapshot names in this server. */
    private final Map<String, Binding<?>> readers;
    /** Generated writers for each runtime type, including independently registered ancestors. */
    private final ClassValue<List<Binding<?>>> writers = new ClassValue<>() {
        /** {@inheritDoc} */
        @Override
        protected List<Binding<?>> computeValue(Class<?> type) {
            return readers.values().stream()
                    .filter(binding -> binding.writer() != null && binding.type().isAssignableFrom(type))
                    .sorted(Comparator.comparing(binding -> binding.type().getName()))
                    .toList();
        }
    };

    /**
     * Construct an immutable registry.
     * @param readers existing typed registrations
     */
    private AttributeRegistry(Map<String, Binding<?>> readers) {
        this.readers = Map.copyOf(readers);
    }

    /**
     * Build a registry from generated or explicitly supplied constructor functions.
     * @param bindings supported concrete object types
     * @return checked immutable registry
     */
    public static AttributeRegistry of(Binding<?>... bindings) {
        return new AttributeRegistry(Map.of()).with(bindings);
    }

    /**
     * Add explicit extension types without changing the existing registry.
     * @param bindings additional supported types
     * @return extended registry
     * @throws IllegalArgumentException if a class name is already registered
     */
    public AttributeRegistry with(Binding<?>... bindings) {
        var entries = new LinkedHashMap<>(readers);
        for (var binding : bindings) {
            var name = binding.type().getName();
            if (entries.putIfAbsent(name, binding) != null) {
                throw new IllegalArgumentException("Duplicate snapshot type " + name);
            }
        }
        return new AttributeRegistry(entries);
    }

    /**
     * Return a registered reader after checking the type requested by the caller.
     * @param name concrete type in the snapshot
     * @param expectedType expected type at this position in the object graph
     * @return reader for the compatible stored type
     */
    public Binding<?> require(String name, Class<? extends AttributeObject> expectedType) {
        var binding = readers.get(name);
        if (binding == null) {
            throw new IllegalArgumentException("Unknown saved class " + name);
        }
        if (!expectedType.isAssignableFrom(binding.type())) {
            throw new IllegalArgumentException("Unexpected saved class " + name + " for " + expectedType.getName());
        }
        return binding;
    }

    /**
     * Capture a snapshot with this registry available to embedded objects.
     * @param snapshot operation building the detached snapshot
     * @return captured attributes
     */
    public AttributeMap capture(Supplier<AttributeMap> snapshot) {
        return ScopedValue.where(CAPTURE, this).call(snapshot::get);
    }

    /**
     * Find the registry for the current snapshot operation.
     * @param fallback registry for an ordinary direct snapshot
     * @return active or default registry
     */
    public static AttributeRegistry capturingOr(AttributeRegistry fallback) {
        return CAPTURE.orElse(fallback);
    }

    /**
     * Append the generated fields of a registered concrete object and its ancestors.
     * @param object object whose explicit snapshot fields have been captured
     * @param destination destination for generated values
     */
    public void writeGenerated(AttributeObject object, Map<String, Object> destination) {
        for (var binding : writers.get(object.getClass())) {
            binding.write(object, destination);
        }
    }

    /** @return concrete types and their declared key sets */
    public Collection<Binding<?>> bindings() {
        return readers.values();
    }

    /**
     * The direct constructor call and schema for one concrete object type.
     * @param type concrete Java type
     * @param restore validated construction and attribute assignment
     * @param keys declared keys other than the class discriminator
     * @param writer generated writer for this type, or null when the type uses an explicit writer
     * @param <T> concrete attribute object
     */
    public record Binding<T extends AttributeObject>(Class<T> type, Function<Attributes, T> restore, Set<String> keys,
                                                      BiConsumer<T, Map<String, Object>> writer) {
        /** Store an immutable schema alongside the restoration function. */
        public Binding {
            Objects.requireNonNull(type, "snapshot type");
            Objects.requireNonNull(restore, "snapshot constructor");
            keys = Set.copyOf(keys);
        }

        /**
         * Register an extension that owns its snapshot writer.
         * @param type concrete Java type
         * @param restore direct construction function
         * @param keys declared snapshot keys
         */
        public Binding(Class<T> type, Function<Attributes, T> restore, Set<String> keys) {
            this(type, restore, keys, null);
        }

        /**
         * Append generated fields using the registered type.
         * @param object source instance
         * @param destination destination for generated fields
         */
        private void write(AttributeObject object, Map<String, Object> destination) {
            writer.accept(type.cast(object), destination);
        }
    }
}
