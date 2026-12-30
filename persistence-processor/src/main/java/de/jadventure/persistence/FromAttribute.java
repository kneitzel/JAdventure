package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Bind a restore constructor parameter to the named snapshot key.
 *
 * <p>Use this parameter annotation when the Java argument name differs from the
 * stable key declared with {@link StoredAttribute}. The generated constructor
 * call reads that property with its declared type. See {@link RestoreConstructor}
 * for choosing the constructor.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.PARAMETER})
public @interface FromAttribute {
    /** {@return key in the snapshot} */
    String value();
}
