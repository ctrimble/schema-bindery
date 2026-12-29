package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code minimum} keyword. */
@JsonKeyword(value = "minimum", form = JsonKeyword.Form.JSON)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface Minimum {
  /** JSON text. Long text may be split over several strings. */
  String[] value();
}
