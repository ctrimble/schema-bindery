package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code dependencies} keyword: what an object needs if it has a certain property. Since draft
 * 2019-09 there are {@link DependentRequired} and {@link DependentSchemas} for that.
 */
@JsonKeyword(value = "dependencies", form = JsonKeyword.Form.NAMED)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface Dependencies {
  /**
   * By the name of the property, a schema for the object or the names of other properties it needs.
   */
  Named[] value();
}
