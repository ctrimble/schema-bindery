package com.xiantrimble.schemabindery.generator;

/** Which builders the classes come with. */
public enum Builders {
  /** None. A record then has only its constructor. */
  NONE,
  /** A builder that takes the properties in any order: {@code Order.builder().id("A1").build()}. */
  PLAIN,
  /**
   * A builder that takes the required properties one after the other, in the order of the schema.
   * Only then can it take the others and build, so code that forgets one doesn't compile.
   */
  STAGED
}
