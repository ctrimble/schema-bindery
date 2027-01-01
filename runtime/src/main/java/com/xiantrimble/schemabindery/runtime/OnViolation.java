package com.xiantrimble.schemabindery.runtime;

/** What to do about a broken rule while the JSON is still being read. */
public enum OnViolation {
  /**
   * Stop as soon as a rule is certainly broken. The rest isn't read, and what broke the rule
   * doesn't reach the code that reads.
   */
  FAIL_FAST,

  /** Read on, and fail at the last token of the value, with the list of all broken rules. */
  FAIL_AT_END,

  /**
   * Never fail over a broken rule. The list is there to ask for. What isn't clear JSON, such as the
   * same key twice in an object, still fails.
   */
  REPORT
}
