package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code anyOf} keyword: a value has to match at least one of these schemas. */
@JsonKeyword(value = "anyOf", form = JsonKeyword.Form.SCHEMAS)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface AnyOf {
  /** The schemas, in the order of the document. */
  Sub[] value();
}
