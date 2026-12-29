package com.xiantrimble.jsonschema.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The member that holds a JSON property. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface Property {
  /** The property's name in JSON. */
  String value();

  /**
   * Where the property's schema is, as a JSON Pointer from this class's own schema, when it isn't
   * directly under {@code properties}: in a branch of {@code allOf}, for example. The keyword
   * annotations on such a member are copies. The originals are in the keyword the pointer starts
   * with.
   */
  String from() default "";

  /** True when {@code null} is one of the property's values. */
  boolean nullable() default false;
}
