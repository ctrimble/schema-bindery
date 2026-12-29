package com.xiantrimble.jsonschema.tests;

import com.xiantrimble.jsonschema.generator.Style;

/** The usual types, where a few values that the schema allows don't fit. */
class UsualTypesSuiteTest extends RoundTripSuite {
  UsualTypesSuiteTest() {
    super(false, Style.MUTABLE);
  }
}
