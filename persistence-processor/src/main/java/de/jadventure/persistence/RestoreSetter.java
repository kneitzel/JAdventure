package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Choose a method that applies one stored property after construction.
 *
 * <p>The generated code reads the declared key, calls the constructor and invokes this
 * one-argument instance method on the new object. Keep the method accessible
 * from the generated package companion and give it a parameter of the property's
 * type. It must leave the candidate ready for validation before publication.
 * Use {@link RestoreConstructor} for invariants that need to hold as soon as the
 * object exists.</p>
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.METHOD})
public @interface RestoreSetter {
    /** {@return key in the snapshot} */
    String value();
}
