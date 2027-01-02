package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code unevaluatedProperties} keyword: the schema for the properties that no other keyword
 * was about, also in the schemas that this one is put together from.
 */
@JsonKeyword(value = "unevaluatedProperties", form = JsonKeyword.Form.SCHEMA)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface UnevaluatedProperties {
  /** The schema. */
  Sub value();
}
