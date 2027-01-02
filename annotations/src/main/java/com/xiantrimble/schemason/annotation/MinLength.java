package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code minLength} keyword: the fewest characters a string can have. */
@JsonKeyword(value = "minLength", form = JsonKeyword.Form.INTEGER)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface MinLength {
  /** The number of characters, by Unicode code points. */
  long value();
}
