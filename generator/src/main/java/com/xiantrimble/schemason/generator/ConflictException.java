package com.xiantrimble.schemason.generator;

import com.xiantrimble.schemason.runtime.JsonException;
import java.util.List;

/** Thrown when there are conflicts and the settings make them an error. */
public final class ConflictException extends JsonException {
  private static final long serialVersionUID = 1L;
  private final transient List<Conflict> conflicts;

  ConflictException(List<Conflict> conflicts) {
    super(String.join("\n", conflicts.stream().map(Conflict::toString).toList()));
    this.conflicts = conflicts;
  }

  /** What was found. */
  public List<Conflict> conflicts() {
    return conflicts;
  }
}
