package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Repeatable;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Any keyword as JSON text: an unknown keyword, or a known one with a value its own annotation can't
 * hold.
 */
@Repeatable(Keyword.List.class)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD})
public @interface Keyword {
  /** The keyword. */
  String name();

  /** Its value as JSON text. Long text may be split over several strings. */
  String[] json();

  /** Holds several {@link Keyword} annotations. */
  @Documented
  @Retention(RetentionPolicy.RUNTIME)
  @Target({ElementType.TYPE, ElementType.FIELD})
  @interface List {
    /** The keywords. */
    Keyword[] value();
  }
}
