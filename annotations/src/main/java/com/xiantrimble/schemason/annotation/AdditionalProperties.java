package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code additionalProperties} keyword: the schema for the properties that neither
 * {@code properties} nor {@link PatternProperties} is about.
 */
@JsonKeyword(value = "additionalProperties", form = JsonKeyword.Form.SCHEMA)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface AdditionalProperties {
  /** The schema. */
  Sub value();
}
