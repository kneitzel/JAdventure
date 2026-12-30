package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Declares a stable key with a generated reader and writer. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.FIELD, ElementType.METHOD})
public @interface StoredAttribute {
    /** @return key in the snapshot */
    String value();

    /** @return accessor name, or the field or annotated method name when empty */
    String accessor() default "";

    /** @return whether a UUID must use the canonical string representation */
    boolean canonicalUuid() default false;
}
