package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code contains} keyword: an array has to hold an item that matches this schema. */
@JsonKeyword(value = "contains", form = JsonKeyword.Form.SCHEMA)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface Contains {
  /** The schema. */
  Sub value();
}
