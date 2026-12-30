package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Classify instance state that is intentionally absent from the snapshot.
 *
 * <p>Each newly constructed or restored instance initializes this state afresh,
 * such as a lifecycle flag or an active-operation counter. Use {@link Derived}
 * when the value is specifically computed from other restored values.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.FIELD})
public @interface RuntimeOnly {
}
