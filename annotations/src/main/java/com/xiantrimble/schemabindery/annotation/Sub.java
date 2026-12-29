package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A schema inside another one.
 *
 * <p>Either the schema has a Java class of its own, which then holds its keywords, or it is written
 * here as JSON text.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD})
public @interface Sub {
  /** The class made from the schema. */
  Class<?> value() default None.class;

  /** The schema as JSON text. Long text may be split over several strings. */
  String[] json() default {};

  /** Says that the schema has no class. */
  final class None {
    private None() {}
  }
}
