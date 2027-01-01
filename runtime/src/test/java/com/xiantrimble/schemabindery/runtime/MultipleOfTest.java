package com.xiantrimble.schemabindery.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Random;
import org.junit.jupiter.api.Test;

class MultipleOfTest {
  private static boolean isMultiple(String number, String divisor) {
    return Validator.isMultiple(new BigDecimal(number), new BigDecimal(divisor));
  }

  /** These took from seconds to forever. */
  @Test
  void hugeExponentsTakeNoTime() {
    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () -> {
          assertTrue(isMultiple("1e1000000000", "0.01"));
          assertTrue(isMultiple("-1e1000000000", "4"));
          assertFalse(isMultiple("1e1000000000", "3"));
          assertFalse(isMultiple("1e-1000000000", "3"));
          assertTrue(isMultiple("0e-1000000000", "3"));
        });
  }

  @Test
  void bothWaysAgree() {
    Random random = new Random(1);
    int multiples = 0;
    for (int i = 0; i < 20_000; i++) {
      BigDecimal divisor = BigDecimal.valueOf(1 + random.nextInt(60), random.nextInt(4) - 2);
      BigDecimal number = BigDecimal.valueOf(random.nextInt(2000) - 1000);
      int exponent = random.nextInt(300) - 150;
      number =
          random.nextBoolean()
              ? number.scaleByPowerOfTen(exponent)
              : number.setScale(Math.abs(exponent)).multiply(divisor);
      boolean expected = number.remainder(divisor).signum() == 0;
      multiples += expected ? 1 : 0;
      assertEquals(expected, Validator.isMultiple(number, divisor), number + " of " + divisor);
    }
    assertTrue(multiples > 5_000 && multiples < 19_000);
  }
}
