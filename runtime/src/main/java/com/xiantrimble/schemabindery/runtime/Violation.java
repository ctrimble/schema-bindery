package com.xiantrimble.schemabindery.runtime;

/**
 * One rule that a value breaks.
 *
 * @param at where in the value, as a JSON Pointer
 * @param rule where the rule is, as the document's address and a JSON Pointer
 * @param message what is wrong
 */
public record Violation(String at, String rule, String message) {
  @Override
  public String toString() {
    return (at.isEmpty() ? "The value" : at) + " " + message + " (" + rule + ")";
  }
}
