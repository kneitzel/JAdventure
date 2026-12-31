package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Construct a typed restore default when the input lacks a value.
 *
 * <p>The generated reader calls a new provider's {@code get()} method on the missing
 * input path. The provider needs an accessible no-argument constructor, and its
 * result must fit the receiving parameter type. This is a restoration policy
 * and does not replace the ordinary construction default of the object.
 * Use {@link RestoreDefault} for a constant.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.PARAMETER, ElementType.FIELD, ElementType.METHOD})
public @interface RestoreDefaultProvider {
    /** {@return accessible provider with a no-argument constructor} */
    Class<? extends java.util.function.Supplier<?>> value();
}
