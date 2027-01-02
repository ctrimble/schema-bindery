package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code prefixItems} keyword: the schemas for the first items of an array, one for each
 * position. In draft 2020-12.
 */
@JsonKeyword(value = "prefixItems", form = JsonKeyword.Form.SCHEMAS)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface PrefixItems {
  /** The schemas in the order of the positions. */
  Sub[] value();
}
