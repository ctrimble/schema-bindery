package com.xiantrimble.patterson.tests;

import com.xiantrimble.patterson.generator.Style;

/** Strict types, where every value that the schema allows must fit. */
class StrictTypesSuiteTest extends RoundTripSuite {
  StrictTypesSuiteTest() {
    super(true, Style.MUTABLE);
  }
}
