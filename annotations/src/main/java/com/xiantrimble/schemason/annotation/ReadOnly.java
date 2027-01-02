package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code readOnly} keyword: only the owner of the value changes it. */
@JsonKeyword(value = "readOnly", form = JsonKeyword.Form.BOOLEAN)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface ReadOnly {
  /** What the schema says, usually {@code true}. */
  boolean value() default true;
}
