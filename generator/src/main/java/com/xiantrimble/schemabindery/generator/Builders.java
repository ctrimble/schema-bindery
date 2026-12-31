package com.xiantrimble.schemabindery.generator;

/** Which builders the classes come with. */
public enum Builders {
  /** None. A record then has only its constructor. */
  NONE,
  /** A builder that takes the properties in any order: {@code Order.builder().id("A1").build()}. */
  PLAIN
}
