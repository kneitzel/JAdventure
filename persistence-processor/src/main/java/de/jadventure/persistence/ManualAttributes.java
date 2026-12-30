package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Declares keys handled by the domain class's explicit attribute methods. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.FIELD, ElementType.TYPE})
public @interface ManualAttributes {
    /** @return snapshot keys covered by the explicit adapter */
    String[] value();
}
