package com.xiantrimble.schemabindery.gson;

import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import java.math.BigDecimal;

/** Numbers by their text, since Gson's own numbers round. */
final class Numbers {
  private Numbers() {}

  /**
   * Reads a number with all its digits.
   *
   * @throws JsonException if JSON has no such number, which a lenient reader lets through
   */
  static BigDecimal parse(String text) {
    try {
      return (BigDecimal) Json.parse(text);
    } catch (JsonException | ClassCastException e) {
      throw new JsonException(text + " isn't a number that JSON has", e);
    }
  }
}
