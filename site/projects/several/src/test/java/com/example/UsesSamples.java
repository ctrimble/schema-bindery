package com.example;

import com.example.samples.SampleSchema.Sample;

/** Doesn't compile unless the tests have classes of their own. */
class UsesSamples {
  Sample sample = new Sample();
}
