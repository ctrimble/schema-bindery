package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code dependentRequired} keyword: the other properties an object needs if it has a certain
 * one.
 */
@JsonKeyword(value = "dependentRequired", form = JsonKeyword.Form.NAMED)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface DependentRequired {
  /** By the name of the property, a list of the others as JSON text. */
  Named[] value();
}
