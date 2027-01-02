package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code items} keyword: the schema for the items of an array. Beside {@link PrefixItems} it is
 * for those after them. Up to draft 2019-09 it can also be a list with one for each position.
 */
@JsonKeyword(value = "items", form = JsonKeyword.Form.SCHEMA_OR_SCHEMAS)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface Items {
  /** The one schema, or one for each position. */
  Sub[] value();

  /** True when the schema wrote a list of schemas, one per position. */
  boolean list() default false;
}
