package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** One entry of a keyword whose value is an object, such as {@code $defs}. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({})
public @interface Named {
  /** The entry's name. */
  String name();

  /** The class made from the entry's schema. */
  Class<?> value() default Sub.None.class;

  /** The entry as JSON text. Long text may be split over several strings. */
  String[] json() default {};
}
