package com.xiantrimble.schemabindery.generator;

/** What the generated classes look like. Both styles carry the same annotations. */
public enum Style {
  /** Classes with getters and setters. */
  MUTABLE,
  /** Records, each with a builder. */
  RECORDS
}
