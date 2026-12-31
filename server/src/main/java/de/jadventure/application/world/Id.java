package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Typed address for an independently resolvable game object.
 *
 * <p>Create a link through {@link ObjectManagement#id(String, Class)}. Save {@link #id()} as an
 * attribute when a relationship needs to survive a restart. Resolution requires the manager and
 * the expected class, which the reader supplies when it reconstructs the link.</p>
 *
 * <p>Addresses use lower-case segments separated by a colon, for example {@code zone:orkvillage}.
 * A slash is accepted on input and normalized to a colon. Equality and hashing use the normalized
 * string alone, regardless of the owning manager, expected type or cached handle.</p>
 *
 * <p>Call {@link #get()} to resolve or reload. Call {@link #reference()} to inspect the last
 * handle without loading anything. See {@link ObjectManagement} for canonical addresses,
 * aliases and the lifetime of a shared handle.</p>
 *
 * @param <T> expected game object type
 */
public final class Id<T extends GameObject> {
    /** Managed addresses use a colon, with the legacy slash accepted as input. */
    private static final Pattern ADDRESS = Pattern.compile("[a-z][a-z0-9_-]*[:/][a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?");

    /** Normalized address used for identity. */
    private final String id;
    /** Runtime type check for objects obtained from the shared directory. */
    private final Class<T> type;
    /** Directory that owns resolution and invalidation. */
    private final ObjectManagement management;
    /** Snapshot address last used for this identity, guarded by the manager's monitor. */
    private String source;
    /** Whether the last resolution confirmed this ID as the object's own address. */
    private boolean resolvedOwnIdentity;
    /** Shared reference from the last successful lookup. */
    private volatile Optional<ManagedObjectReference<T>> reference = Optional.empty();

    /**
     * Create an unresolved ID bound to a manager.
     * @param id normalized identity
     * @param type expected type
     * @param management owning manager
     */
    Id(String id, Class<T> type, ObjectManagement management) {
        this.id = id;
        this.source = id;
        this.type = Objects.requireNonNull(type, "type");
        this.management = management;
    }

    /**
     * Return the normalized address for this link.
     * @return address in the form {@code type:name}
     */
    public String id() {
        return id;
    }

    /**
     * Resolve the object on first access or after the manager has unloaded it.
     * A populated cached handle can be read directly. The result is a snapshot of the current
     * resolution and carries no lease against unload or a lifecycle change.
     * @return the active object
     * @throws IOException if the snapshot cannot be read or restored
     * @throws ClassCastException if the resolved object is not compatible with the expected type
     */
    public T get() throws IOException {
        Optional<T> active = reference.flatMap(ManagedObjectReference::reference);
        if (active.isPresent()) {
            return active.get();
        }
        return management.resolve(this);
    }

    /**
     * Inspect the most recently resolved handle without loading.
     * @return the cached handle, empty if this ID has never resolved. A present handle may itself be empty
     */
    public Optional<ManagedObjectReference<T>> reference() {
        return reference;
    }

    /**
     * Access the snapshot address for a new load.
     * @return normalized snapshot address
     */
    String source() {
        return source;
    }

    /**
     * Access the requested runtime type.
     * @return expected game object type
     */
    Class<T> type() {
        return type;
    }

    /**
     * Check whether this link has resolved as the object's own ID.
     * @return true if future loads must preserve the identity
     */
    boolean resolvedOwnIdentity() {
        return resolvedOwnIdentity;
    }

    /**
     * Remember the directory's handle after successful resolution.
     * @param resolved current shared handle
     * @param canonical object's own address
     * @param source snapshot address used to restore the object
     */
    void remember(ManagedObjectReference<T> resolved, String canonical, String source) {
        resolvedOwnIdentity = id.equals(canonical);
        this.source = resolvedOwnIdentity ? source : id;
        reference = Optional.of(resolved);
    }

    /**
     * Normalize an address independently of its storage format.
     * @param address address using a colon or legacy slash
     * @return colon-delimited address
     * @throws IllegalArgumentException if the address has invalid syntax
     */
    static String normalize(String address) {
        if (!ADDRESS.matcher(address).matches()) {
            throw new IllegalArgumentException("Invalid object ID: " + address);
        }
        return address.replace('/', ':');
    }

    /** {@inheritDoc} IDs use their normalized addresses for equality. */
    @Override
    public boolean equals(Object other) {
        return other instanceof Id<?> candidate && id.equals(candidate.id);
    }

    /** {@inheritDoc} The hash code uses the normalized address. */
    @Override
    public int hashCode() {
        return id.hashCode();
    }

    /** {@inheritDoc} Returns the normalized address. */
    @Override
    public String toString() {
        return id;
    }
}
