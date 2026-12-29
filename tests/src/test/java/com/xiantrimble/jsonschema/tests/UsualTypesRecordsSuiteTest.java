package com.xiantrimble.jsonschema.tests;

import com.xiantrimble.jsonschema.generator.Style;

/** Records. The usual types, where a few values that the schema allows don't fit. */
class UsualTypesRecordsSuiteTest extends RoundTripSuite {
  UsualTypesRecordsSuiteTest() {
    super(false, Style.RECORDS);
  }
}
