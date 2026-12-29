package com.xiantrimble.schemabindery.tests;

import com.xiantrimble.schemabindery.generator.Style;

/** Records. Strict types, where every value that the schema allows must fit. */
class StrictTypesRecordsSuiteTest extends RoundTripSuite {
  StrictTypesRecordsSuiteTest() {
    super(true, Style.RECORDS);
  }
}
