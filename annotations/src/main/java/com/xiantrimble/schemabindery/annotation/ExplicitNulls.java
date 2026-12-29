package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The set of names that are {@code null} in the JSON, where a record holds {@code null} for both. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface ExplicitNulls {
  /** The properties, or the positions of a tuple, that the set keeps track of. */
  String[] value();
}
