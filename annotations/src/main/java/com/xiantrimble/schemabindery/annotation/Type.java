package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code type} keyword. */
@JsonKeyword(value = "type", form = JsonKeyword.Form.STRING_OR_STRINGS)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface Type {
  String[] value();

  /** True when the schema wrote a single name as a list of one. */
  boolean list() default false;
}
