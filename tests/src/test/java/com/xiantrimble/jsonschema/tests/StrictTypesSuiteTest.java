package com.xiantrimble.jsonschema.tests;

/** Strict types, where every value that the schema allows must fit. */
class StrictTypesSuiteTest extends RoundTripSuite {
  StrictTypesSuiteTest() {
    super(true);
  }
}
