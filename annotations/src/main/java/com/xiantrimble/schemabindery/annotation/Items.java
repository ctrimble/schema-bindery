package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code items} keyword. */
@JsonKeyword(value = "items", form = JsonKeyword.Form.SCHEMA_OR_SCHEMAS)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface Items {
  Sub[] value();

  /** True when the schema wrote a list of schemas, one per position. */
  boolean list() default false;
}
