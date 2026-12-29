package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The types that a value of a generated interface can have. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Union {
  /** The types, in the order they are tried. */
  Branch[] value();

  /** One of the types. */
  @Documented
  @Retention(RetentionPolicy.RUNTIME)
  @Target({})
  @interface Branch {
    /** The Java type. */
    Class<?> type();

    /** The JSON types it is for. Empty means any. */
    String[] when() default {};

    /**
     * The schema a value must match, as a JSON Pointer from the interface's own schema. Empty means
     * that the JSON type alone decides.
     */
    String at() default "";
  }
}
