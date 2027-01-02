package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code $dynamicAnchor} keyword: a name for this place that {@link DynamicRef} can lead to. In
 * draft 2020-12.
 */
@JsonKeyword(value = "$dynamicAnchor", form = JsonKeyword.Form.STRING)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface DynamicAnchor {
  /** The name, without a {@code #}. */
  String value();
}
