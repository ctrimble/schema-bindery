package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code enum} keyword: the values there can be. */
@JsonKeyword(value = "enum", form = JsonKeyword.Form.JSONS)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface EnumValues {
  /** One JSON text per entry. */
  String[] value();
}
