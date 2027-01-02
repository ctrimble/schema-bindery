package com.xiantrimble.schemason.tests;

import com.xiantrimble.schemason.generator.Style;

/** Records. Strict types, where every value that the schema allows must fit. */
class StrictTypesRecordsSuiteTest extends RoundTripSuite {
  StrictTypesRecordsSuiteTest() {
    super(true, Style.RECORDS);
  }
}
