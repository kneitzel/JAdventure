package de.jadventure.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks state initialized afresh for each object. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.FIELD})
public @interface RuntimeOnly {
}
