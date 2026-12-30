package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declare a stable snapshot key with generated access to its value.
 *
 * <p>Place the annotation on a field or accessor. Set {@link #accessor()} when the
 * callable reader has a different name. The processor includes the key in the
 * type and hierarchy contract, and generates a writer and a matching typed read.
 * A rename of the Java declaration can preserve the saved representation when
 * the key stays the same. Use {@link ManualAttributes} when the representation
 * requires an explicit domain adapter.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.FIELD, ElementType.METHOD})
public @interface StoredAttribute {
    /** {@return key in the snapshot} */
    String value();

    /** {@return accessor name, or the field or annotated method name when empty} */
    String accessor() default "";

    /** {@return whether a UUID must use the canonical string representation} */
    boolean canonicalUuid() default false;
}
