package com.xiantrimble.jsonschema.tests;

import com.xiantrimble.jsonschema.generator.Style;

/** Strict types, where every value that the schema allows must fit. */
class StrictTypesSuiteTest extends RoundTripSuite {
  StrictTypesSuiteTest() {
    super(true, Style.MUTABLE);
  }
}
