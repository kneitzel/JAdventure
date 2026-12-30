package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Selects the constructor used by the generated restoration function. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.CONSTRUCTOR, ElementType.TYPE})
public @interface RestoreConstructor {
    /** @return ordered argument types when selecting a generated constructor on the type */
    Class<?>[] value() default {};

    /** @return ordered snapshot keys for a constructor selected on the type */
    String[] keys() default {};

    /** @return inherited keys whose values follow from an explicit construction invariant */
    String[] derivedKeys() default {};
}
