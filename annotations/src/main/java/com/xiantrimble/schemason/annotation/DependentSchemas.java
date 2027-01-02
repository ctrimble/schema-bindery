package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The {@code dependentSchemas} keyword: the schema an object has to match if it has a certain
 * property.
 */
@JsonKeyword(value = "dependentSchemas", form = JsonKeyword.Form.NAMED)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface DependentSchemas {
  /** The schemas by the names of the properties. */
  Named[] value();
}
