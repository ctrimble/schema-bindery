package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a generated type and says which schema it was made from. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface JsonSchema {
  /** The class that lists all documents of the set. */
  Class<?> catalog();

  /** The document, by the address it was given to the generator under. */
  String document();

  /** Where the schema is in the document, as a JSON Pointer. */
  String at();

  /** The version of JSON Schema whose rules apply here. Documents of one set can differ. */
  Draft draft();

  /**
   * True when the type covers only a part of the schema's values, such as the objects of a schema
   * that also allows strings. The keywords are then on the enclosing type.
   */
  boolean part() default false;
}
