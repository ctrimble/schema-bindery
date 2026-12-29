package com.xiantrimble.jsonschema.tests;

import com.xiantrimble.jsonschema.generator.Style;

/** Records. Strict types, where every value that the schema allows must fit. */
class StrictTypesRecordsSuiteTest extends RoundTripSuite {
  StrictTypesRecordsSuiteTest() {
    super(true, Style.RECORDS);
  }
}
