package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code $recursiveAnchor} keyword. */
@JsonKeyword(value = "$recursiveAnchor", form = JsonKeyword.Form.BOOLEAN)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface RecursiveAnchor {
  boolean value() default true;
}
