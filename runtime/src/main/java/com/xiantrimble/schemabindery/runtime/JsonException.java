package com.xiantrimble.schemabindery.runtime;

/** Text that isn't JSON, or JSON that can't become the Java type asked for. */
public class JsonException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Creates an exception with a message for the person reading the log. */
  public JsonException(String message) {
    super(message);
  }

  /** Creates an exception with a cause. */
  public JsonException(String message, Throwable cause) {
    super(message, cause);
  }
}
