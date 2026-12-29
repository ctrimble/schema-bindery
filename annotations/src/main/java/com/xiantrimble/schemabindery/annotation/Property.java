package com.xiantrimble.schemabindery.annotation;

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
   * Where the property's schema is, when it isn't directly under this class's {@code properties}: a
   * JSON Pointer from the class's own schema, or a document's address and a pointer into it. The
   * keyword annotations on such a member are copies of what is there.
   */
  String from() default "";

  /** True when {@code null} is one of the property's values. */
  boolean nullable() default false;
}
