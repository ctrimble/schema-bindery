package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code pattern} keyword: a regular expression that has to match somewhere in a string. */
@JsonKeyword(value = "pattern", form = JsonKeyword.Form.STRING)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface Pattern {
  /** The expression as written in the schema, which is ECMAScript and not Java. */
  String value();
}
