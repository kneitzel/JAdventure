package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declare the snapshot keys whose representation belongs to an explicit adapter.
 *
 * <p>Use this annotation for a field or type when the owner needs to project values
 * together, represent a typed reference or preserve an existing custom format.
 * The processor includes the declared keys in its duplicate-key checks.
 * The owner writes and restores these values through its domain methods.
 * Use {@link StoredAttribute} for ordinary generated projections.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.FIELD, ElementType.TYPE})
public @interface ManualAttributes {
    /** {@return snapshot keys covered by the explicit adapter} */
    String[] value();
}
