package com.xiantrimble.schemabindery.runtime;

/**
 * A value that the schema may well allow, but that the Java type can't hold.
 *
 * <p>With the default options this has two causes: a schema that lists properties without saying
 * {@code "type": "object"} also allows strings, and an {@code integer} without bounds can be larger
 * than a {@code Long}. The generator's strict types avoid both.
 */
public class MisfitException extends JsonException {
  private static final long serialVersionUID = 1L;

  /** Creates an exception with a message for the person reading the log. */
  public MisfitException(String message) {
    super(message);
  }
}
