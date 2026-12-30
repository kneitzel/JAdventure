package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Binds a constructor parameter to a stable snapshot key. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.PARAMETER})
public @interface FromAttribute {
    /** @return key in the snapshot */
    String value();
}
