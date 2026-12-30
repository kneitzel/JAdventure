package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Supplies a value from a typed provider when a stored value is absent. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.PARAMETER, ElementType.FIELD, ElementType.METHOD})
public @interface RestoreDefaultProvider {
    /** @return accessible provider with a no-argument constructor */
    Class<? extends java.util.function.Supplier<?>> value();
}
