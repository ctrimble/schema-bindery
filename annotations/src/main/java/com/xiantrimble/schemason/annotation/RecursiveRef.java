package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code $recursiveRef} keyword: a reference whose target depends on the schemas that led here.
 * In draft 2019-09.
 */
@JsonKeyword(value = "$recursiveRef", form = JsonKeyword.Form.STRING)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface RecursiveRef {
  /** The reference as written in the schema, which is always {@code #}. */
  String value();
}
