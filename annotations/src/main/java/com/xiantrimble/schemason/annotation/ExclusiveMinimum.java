package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code exclusiveMinimum} keyword: a number has to be greater than this. In draft 4 it is
 * {@code true} or {@code false}, and says so about {@link Minimum}.
 */
@JsonKeyword(value = "exclusiveMinimum", form = JsonKeyword.Form.JSON)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface ExclusiveMinimum {
  /** JSON text. Long text may be split over several strings. */
  String[] value();
}
