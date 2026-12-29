package com.xiantrimble.schemabindery.tests;

import com.xiantrimble.schemabindery.generator.Style;

/** Strict types, where every value that the schema allows must fit. */
class StrictTypesSuiteTest extends RoundTripSuite {
  StrictTypesSuiteTest() {
    super(true, Style.MUTABLE);
  }
}
