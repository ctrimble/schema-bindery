package com.xiantrimble.schemabindery.generator;

import java.util.List;

/**
 * Rules of a schema that can't all hold, so that nothing matches.
 *
 * @param kind what the conflict makes impossible
 * @param schema the address of the schema that has it
 * @param property the property that can never be there, or {@code null} if it is the schema itself
 *     that nothing can match
 * @param reason which rules are in each other's way, in words
 * @param places the addresses of those rules
 */
public record Conflict(
    Kind kind, String schema, String property, String reason, List<String> places) {
  /** What a conflict makes impossible. */
  public enum Kind {
    /** Nothing can match the schema, so a class made from it never holds a valid value. */
    SCHEMA,
    /** An optional property can never be there. The object around it can still be valid. */
    PROPERTY
  }

  @Override
  public String toString() {
    String what =
        kind == Kind.SCHEMA
            ? "nothing can match this schema"
            : property == null
                ? "this property can never be there"
                : "the property \"" + property + "\" can never be there";
    return schema + ": " + what + ". " + reason;
  }
}
