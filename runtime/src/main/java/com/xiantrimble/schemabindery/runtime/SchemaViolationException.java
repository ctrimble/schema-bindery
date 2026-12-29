package com.xiantrimble.schemabindery.runtime;

import java.util.List;
import java.util.stream.Collectors;

/** A value breaks the rules of its schema. */
public class SchemaViolationException extends JsonException {
  private static final long serialVersionUID = 1L;
  private static final int SHOWN = 5;

  private final transient List<Violation> violations;

  /** Creates an exception for what is wrong with one value. */
  public SchemaViolationException(List<Violation> violations) {
    super(message(violations));
    this.violations = List.copyOf(violations);
  }

  /** What is wrong. */
  public List<Violation> violations() {
    return violations == null ? List.of() : violations;
  }

  private static String message(List<Violation> violations) {
    String shown =
        violations.stream().limit(SHOWN).map(Violation::toString).collect(Collectors.joining("; "));
    return violations.size() > SHOWN
        ? shown + "; and " + (violations.size() - SHOWN) + " more"
        : shown;
  }
}
