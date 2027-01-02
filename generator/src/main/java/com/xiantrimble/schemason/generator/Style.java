package com.xiantrimble.schemason.generator;

/** What the generated classes look like. Both styles carry the same annotations. */
public enum Style {
  /** Classes with getters and setters. */
  MUTABLE,
  /**
   * Records, which can't change. They have builders unless {@link Options#builders()} says
   * otherwise.
   */
  RECORDS
}
