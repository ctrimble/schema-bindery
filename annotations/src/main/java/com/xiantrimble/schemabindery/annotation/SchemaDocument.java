package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks the class around all the types that were made from one document. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface SchemaDocument {
  /** The address the document was given to the generator under. */
  String uri();

  /** The version of JSON Schema the document is written in. */
  Draft draft();

  /** True when the document has no {@code $schema}, so the generator was told the version. */
  boolean assumed() default false;

  /** The type made from the root of the document. */
  Class<?> root();

  /** The class that lists all documents of the set. */
  Class<?> catalog();
}
