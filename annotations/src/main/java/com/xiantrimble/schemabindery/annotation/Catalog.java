package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Lists the documents that a set of generated classes was made from. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Catalog {
  /** The documents. */
  Document[] value();

  /** One document. */
  @Documented
  @Retention(RetentionPolicy.RUNTIME)
  @Target({})
  @interface Document {
    /** The address it was given to the generator under. */
    String uri();

    /** The class made from its root. */
    Class<?> type();

    /** The version of JSON Schema the document is written in. */
    Draft draft();

    /** True when the document has no {@code $schema}, so the generator was told the version. */
    boolean assumed() default false;
  }
}
