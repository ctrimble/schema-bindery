package com.xiantrimble.schemason.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The {@code allOf} keyword: a value has to match all of these schemas. */
@JsonKeyword(value = "allOf", form = JsonKeyword.Form.SCHEMAS)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface AllOf {
  /** The schemas, in the order of the document. */
  Sub[] value();
}
