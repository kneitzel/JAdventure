package de.jadventure.business.world;

import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.AttributeObject;
import de.jadventure.model.world.AttributeRegistry;
import de.jadventure.model.world.Attributes;
import de.jadventure.model.world.GeneratedAttributeRegistry;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.RestoreDefault;
import de.jadventure.persistence.RuntimeOnly;
import de.jadventure.persistence.StoredAttribute;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.SuperBuilder;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/** A named game object with an optional count and maximum stack size. */
@Getter
@SuperBuilder
@Accessors(fluent = true)
public class GameObject implements AttributeObject {
    /** Required syntax when a stack size is present. */
    private static final Pattern STACK = Pattern.compile("([0-9]+)/([0-9]+)");

    /** Display name of the object. */
    @StoredAttribute("name")
    private final String name;

    /** Empty for individual objects, otherwise count and maximum separated by a slash. */
    @NonNull
    @StoredAttribute("stackSize")
    @RestoreDefault(value = "", omit = true, acceptNull = true)
    private final String stackSize;

    /** Current lifecycle of this instance, independent of its stored attributes. */
    @RuntimeOnly
    @Getter(AccessLevel.NONE)
    private final AtomicReference<Status> status = new AtomicReference<>(Status.CREATED);

    /**
     * Create an individual game object.
     * @param name display name
     */
    public GameObject(String name) {
        this(name, "");
    }

    /**
     * Create a game object with its initial stack size.
     * @param name display name
     * @param stackSize empty, or a count and positive maximum separated by a slash
     * @throws IllegalArgumentException if the name or stack size is invalid
     */
    @RestoreConstructor
    public GameObject(String name, String stackSize) {
        if (name.isBlank()) {
            throw new IllegalArgumentException("Blank game object name");
        }
        checkStackSize(stackSize);
        this.name = name;
        this.stackSize = stackSize;
    }

    /**
     * Build an object using the same validation as direct construction.
     * @param builder object values with an optional stack size
     * @throws IllegalArgumentException if the name or stack size is invalid
     * @throws NullPointerException if the name is absent
     */
    protected GameObject(GameObjectBuilder<?, ?> builder) {
        this(builder.name, builder.stackSize == null ? "" : builder.stackSize);
    }

    /**
     * Restore the fields shared by all game objects.
     * @param attributes saved values with the configured nested-object resolver
     */
    public GameObject(Attributes attributes) {
        this(attributes.require("name", String.class), attributes.valueOr("stackSize", String.class, ""));
    }

    /** {@inheritDoc} */
    @Override
    public final synchronized AttributeMap attributes() {
        var attributes = new LinkedHashMap<String, Object>();
        GameObjectAttributeCodec.write(this, attributes);
        writeAttributes(attributes);
        AttributeRegistry.capturingOr(GeneratedAttributeRegistry.INSTANCE).writeGenerated(this, attributes);
        return AttributeMap.of(getClass(), attributes);
    }

    /**
     * Write explicit domain projections. Subclasses call their parent's hook before adding projections.
     * @param attributes destination snapshot fields
     */
    protected void writeAttributes(Map<String, Object> attributes) {
    }

    /** @return current lifecycle status of this exact Java instance */
    public final Status status() {
        return status.get();
    }

    /**
     * Validate the complete current state before admitting an object for use.
     * @return validation result for this candidate
     */
    public final synchronized ValidationResult validate() {
        Status previous = status.get();
        if (previous == Status.DELETION_PENDING || previous == Status.DELETED) {
            return deletionProblem(status.get());
        }
        var problems = new ArrayList<ValidationResult.Problem>();
        collectProblems(problems);
        var result = new ValidationResult(problems);
        if (!status.compareAndSet(previous, result.isValid() ? Status.VALIDATED : Status.INVALID)) {
            return deletionProblem(status.get());
        }
        return result;
    }

    /**
     * Add domain problems after construction and restoration have completed.
     * @param problems destination for structured diagnostics
     */
    protected void collectProblems(List<ValidationResult.Problem> problems) {
    }

    /**
     * Block further actions while the owner confirms this instance's durable end.
     * @return status to restore if the owner establishes that confirmation failed
     */
    public final Status beginDeletion() {
        synchronized (status) {
            return status.getAndUpdate(previous -> previous == Status.DELETED ? previous : Status.DELETION_PENDING);
        }
    }

    /**
     * Restore the exact previous usable status after a confirmed failure to write an end marker.
     * @param previous status from the original deletion attempt
     */
    public final void cancelDeletion(Status previous) {
        Objects.requireNonNull(previous, "previous status");
        if (previous != Status.DELETED && previous != Status.DELETION_PENDING) {
            status.compareAndSet(Status.DELETION_PENDING, previous);
        }
    }

    /**
     * Publish one in-memory change only while deletion cannot start.
     * @param publication short mutation without storage access or directory acquisition
     * @param <T> published value
     * @return the value if this instance was still validated
     */
    public final <T> Optional<T> publishWhileValidated(Supplier<T> publication) {
        synchronized (status) {
            return status.get() == Status.VALIDATED ? Optional.of(publication.get()) : Optional.empty();
        }
    }

    /** Publish the durable end of this exact instance. */
    public final void confirmDeletion() {
        status.compareAndSet(Status.DELETION_PENDING, Status.DELETED);
    }

    /**
     * Describe why a deletion prevents validation.
     * @param blocked status observed at validation
     * @return failed validation result
     */
    private static ValidationResult deletionProblem(Status blocked) {
        return new ValidationResult(List.of(new ValidationResult.Problem("object-unavailable", "", blocked.name())));
    }

    /** Lifecycle of a concrete Java instance. */
    public enum Status {
        /** Initial state after construction. */
        CREATED,
        /** Passed validation. */
        VALIDATED,
        /** Failed validation. */
        INVALID,
        /** A durable deletion or end decision is outstanding. */
        DELETION_PENDING,
        /** Permanent termination confirmed. */
        DELETED
    }

    /**
     * Check the persisted stack format and bounds when a value is present.
     * @param stackSize empty or count and maximum
     */
    private static void checkStackSize(String stackSize) {
        if (stackSize.isEmpty()) {
            return;
        }
        var parts = STACK.matcher(stackSize);
        if (!parts.matches()) {
            throw new IllegalArgumentException("Expected stack size count/maxCount");
        }
        var count = new BigInteger(parts.group(1));
        var maximum = new BigInteger(parts.group(2));
        if (maximum.signum() < 1 || count.compareTo(maximum) > 0) {
            throw new IllegalArgumentException("Stack size is outside its maximum");
        }
    }
}
