package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Define a constant used when the restoration input does not contain a stored value.
 *
 * <p>The constant is expressed in the property's stored representation. By default
 * an explicit null is still a supplied value. Opt in with {@link #acceptNull()}
 * when a legacy format requires treating it as absent. Set {@link #omit()} on
 * the stored declaration when the generated writer may skip a value equal to
 * the default.
 * Choose a restore default where old snapshots may lack an optional key, or
 * where a constructor argument deliberately has no saved representation. Use
 * {@link RestoreDefaultProvider} when the default needs typed construction.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.PARAMETER, ElementType.FIELD, ElementType.METHOD})
public @interface RestoreDefault {
    /** {@return constant in the stored representation} */
    String value();

    /** {@return whether the writer omits this value} */
    boolean omit() default false;

    /** {@return whether the legacy format treats an explicit null as a missing value} */
    boolean acceptNull() default false;
}
