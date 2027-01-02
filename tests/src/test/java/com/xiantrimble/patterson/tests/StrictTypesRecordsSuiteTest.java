package com.xiantrimble.patterson.tests;

import com.xiantrimble.patterson.generator.Style;

/** Records. Strict types, where every value that the schema allows must fit. */
class StrictTypesRecordsSuiteTest extends RoundTripSuite {
  StrictTypesRecordsSuiteTest() {
    super(true, Style.RECORDS);
  }
}
