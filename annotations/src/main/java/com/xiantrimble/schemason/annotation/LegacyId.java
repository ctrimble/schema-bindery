package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code id} keyword: the address of the schema in draft 4. Later versions have {@link Id}. */
@JsonKeyword(value = "id", form = JsonKeyword.Form.STRING)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface LegacyId {
  /** The address as written in the schema. */
  String value();
}
