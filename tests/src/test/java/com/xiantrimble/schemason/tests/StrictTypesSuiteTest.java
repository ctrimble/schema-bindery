package com.xiantrimble.schemason.tests;

import com.xiantrimble.schemason.generator.Style;

/** Strict types, where every value that the schema allows must fit. */
class StrictTypesSuiteTest extends RoundTripSuite {
  StrictTypesSuiteTest() {
    super(true, Style.MUTABLE);
  }
}
