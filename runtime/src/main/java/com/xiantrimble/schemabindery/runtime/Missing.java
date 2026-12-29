package com.xiantrimble.schemabindery.runtime;

/**
 * Stands among the values that didn't fit for a required property or item that wasn't in the JSON,
 * when a plain {@code null} in Java would mean a null in the JSON.
 */
public enum Missing {
  /** The only one. */
  MISSING;

  @Override
  public String toString() {
    return "missing";
  }
}
