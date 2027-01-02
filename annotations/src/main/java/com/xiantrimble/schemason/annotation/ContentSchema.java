package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code contentSchema} keyword: the schema for the document that a string holds. */
@JsonKeyword(value = "contentSchema", form = JsonKeyword.Form.SCHEMA)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface ContentSchema {
  /** The schema. */
  Sub value();
}
