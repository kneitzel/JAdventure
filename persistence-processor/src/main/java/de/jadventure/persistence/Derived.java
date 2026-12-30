package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Classify a snapshot field whose value is rebuilt from other restored state.
 *
 * <p>The generated snapshot omits the field. Its owner recomputes it during
 * construction or restoration using the values that are stored. Use
 * {@link RuntimeOnly} for transient state that starts afresh independently of
 * the saved values.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.FIELD})
public @interface Derived {
}
