package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a setter that safely restores an attribute before publication. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.METHOD})
public @interface RestoreSetter {
    /** @return key in the snapshot */
    String value();
}
