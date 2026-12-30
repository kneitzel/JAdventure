package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Supplies a constant when a constructor argument or optional attribute has no stored value. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.PARAMETER, ElementType.FIELD, ElementType.METHOD})
public @interface RestoreDefault {
    /** @return constant in the stored representation */
    String value();

    /** @return whether the writer omits this value */
    boolean omit() default false;

    /** @return whether the legacy format treats an explicit null as a missing value */
    boolean acceptNull() default false;
}
