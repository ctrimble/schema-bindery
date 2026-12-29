package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a generated type and says which schema it was made from. The class around it, marked with
 * {@link SchemaDocument}, says which document that is in.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface JsonSchema {
  /** Where the schema is in the document, as a JSON Pointer. Empty for the document's root. */
  String at() default "";

  /**
   * The version of JSON Schema whose rules apply here, if it isn't the document's. A part of a
   * document can have a {@code $schema} of its own.
   */
  Draft[] draft() default {};

  /**
   * True when the keywords are on the enclosing type. That is so for a type that covers only a part
   * of the schema's values, such as the objects of a schema that also allows strings, and for the
   * record around an option of a union.
   */
  boolean part() default false;

  /**
   * True on an interface with the getters that a class shares with those that build on its schema.
   * That class has the same place, and the keywords.
   */
  boolean shared() default false;
}
