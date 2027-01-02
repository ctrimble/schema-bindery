package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code minItems} keyword: the fewest items an array can have. */
@JsonKeyword(value = "minItems", form = JsonKeyword.Form.INTEGER)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface MinItems {
  /** The number of items. */
  long value();
}
