package com.xiantrimble.schemabindery.runtime;

/**
 * A step on the way from an object of a generated class to something in it.
 *
 * @param kind what the step leads to
 * @param member the field or the record's component it leads to, or {@code null}
 * @param at the index or the key, if the step starts in a list or a map
 */
public record Step(Kind kind, String member, Object at) {
  /** What a step leads to. */
  public enum Kind {
    /** A field, or a record's component. */
    MEMBER,
    /** An object of a generated class in a list or a map, as the end of the way. */
    OBJECT,
    /** Anything else in a list or a map. */
    ELEMENT
  }
}
