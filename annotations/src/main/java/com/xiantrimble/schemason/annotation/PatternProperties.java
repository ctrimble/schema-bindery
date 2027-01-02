package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code patternProperties} keyword: the schemas for properties whose names match a regular
 * expression.
 */
@JsonKeyword(value = "patternProperties", form = JsonKeyword.Form.NAMED)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface PatternProperties {
  /** The schemas by the expressions. */
  Named[] value();
}
