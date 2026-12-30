package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Choose the constructor called by generated snapshot restoration.
 *
 * <p>On a constructor, bind each argument through its name or {@link FromAttribute}.
 * On the class, supply an exact argument signature and the matching ordered
 * snapshot keys, for example when Lombok generates the constructor.
 * Use {@link #derivedKeys()} for inherited properties whose values follow from
 * the selected constructor's invariant. A custom constructor taking the
 * attributes context can also read keys declared by an explicit adapter.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.CONSTRUCTOR, ElementType.TYPE})
public @interface RestoreConstructor {
    /** {@return ordered argument types when selecting a generated constructor on the type} */
    Class<?>[] value() default {};

    /** {@return ordered snapshot keys for a constructor selected on the type} */
    String[] keys() default {};

    /** {@return inherited keys whose values follow from an explicit construction invariant} */
    String[] derivedKeys() default {};
}
