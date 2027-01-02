package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code maxContains} keyword: the most items that can match {@link Contains}. */
@JsonKeyword(value = "maxContains", form = JsonKeyword.Form.INTEGER)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface MaxContains {
  /** The number of items. */
  long value();
}
