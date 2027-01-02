package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code multipleOf} keyword: a number has to be a multiple of this. */
@JsonKeyword(value = "multipleOf", form = JsonKeyword.Form.JSON)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface MultipleOf {
  /** JSON text. Long text may be split over several strings. */
  String[] value();
}
