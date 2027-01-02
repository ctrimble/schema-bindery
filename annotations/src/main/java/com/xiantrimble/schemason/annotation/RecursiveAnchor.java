package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code $recursiveAnchor} keyword: lets {@link RecursiveRef} lead here. In draft 2019-09. */
@JsonKeyword(value = "$recursiveAnchor", form = JsonKeyword.Form.BOOLEAN)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface RecursiveAnchor {
  /** What the schema says, usually {@code true}. */
  boolean value() default true;
}
