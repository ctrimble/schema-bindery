package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code definitions} keyword: schemas for references to lead to. {@link Defs} takes its place
 * since draft 2019-09.
 */
@JsonKeyword(value = "definitions", form = JsonKeyword.Form.NAMED)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface Definitions {
  /** The schemas by their names. */
  Named[] value();
}
