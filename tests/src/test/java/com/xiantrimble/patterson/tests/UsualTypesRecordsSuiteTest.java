package com.xiantrimble.patterson.tests;

import com.xiantrimble.patterson.generator.Style;

/** Records. The usual types, where a few values that the schema allows don't fit. */
class UsualTypesRecordsSuiteTest extends RoundTripSuite {
  UsualTypesRecordsSuiteTest() {
    super(false, Style.RECORDS);
  }
}
