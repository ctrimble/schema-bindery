package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code additionalItems} keyword: the schema for the items after those that {@code items}
 * lists. Up to draft 2019-09.
 */
@JsonKeyword(value = "additionalItems", form = JsonKeyword.Form.SCHEMA)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface AdditionalItems {
  /** The schema. */
  Sub value();
}
