package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Lists the documents that a set of generated classes was made from. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Catalog {
  /** The classes of the documents, each marked with {@link SchemaDocument}. */
  Class<?>[] value();

  /**
   * The catalogs of other sets, such as those of another module, whose classes these use. The
   * documents here refer to the ones there.
   */
  Class<?>[] uses() default {};

  /** Whether the types were chosen to fit every value that the schemas allow. */
  boolean strictTypes() default false;
}
