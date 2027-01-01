package com.xiantrimble.schemabindery.jsonb;

import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import java.math.BigDecimal;

/** Holds numbers to the limits that they have in text. */
final class Numbers {
  /** Well inside of what {@link Json} takes. */
  private static final int USUAL = 1_000;

  private Numbers() {}

  /**
   * Gives a number back if it can be read.
   *
   * @throws JsonException if its exponent is so large that arithmetic on it could take forever
   */
  static BigDecimal check(BigDecimal number) {
    if (Math.abs((long) number.scale()) <= USUAL) {
      return number;
    }
    try {
      return (BigDecimal) Json.parse(number.toString());
    } catch (JsonException e) {
      throw new JsonException(number + " isn't a number that can be read", e);
    }
  }
}
