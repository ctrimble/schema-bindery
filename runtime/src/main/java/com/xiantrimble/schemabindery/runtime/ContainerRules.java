package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.runtime.Validator.Node;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * What one schema asks of an object or array, as data. {@link TokenValidator} goes by it. What
 * isn't in the schema is null or empty.
 */
final class ContainerRules {
  /** A number of its own among the rules of a validator. */
  final int number;

  /** False for the schema {@code false}. */
  final boolean allows;

  // The value as a whole

  List<String> types = List.of();
  List<?> allowed;
  boolean hasConstant;
  Object constant;

  // Schemas for the same value

  /** Whether there are any. */
  boolean inPlace;

  /** From {@code $ref} and {@code allOf}. */
  List<Node> must = List.of();

  /** From {@code $dynamicRef} or {@code $recursiveRef}. Where it leads depends on the way here. */
  Function<Scope, Node> dynamic;

  List<Node> any;
  List<Node> one;
  Node not;
  Node condition;
  Node then;
  Node otherwise;

  /** Those that only apply if a property is there. */
  final List<Map.Entry<String, Node>> dependent = new ArrayList<>();

  // Objects

  Integer minProperties;
  Integer maxProperties;
  List<?> required = List.of();
  Map<String, List<?>> dependentRequired = Map.of();
  Map<String, List<?>> dependencies = Map.of();
  Map<String, Node> properties = Map.of();
  final Map<Pattern, Node> patterns = new LinkedHashMap<>();
  Node otherProperties;
  Node propertyNames;
  Node unevaluatedProperties;

  // Arrays

  Integer minItems;
  Integer maxItems;
  boolean uniqueItems;
  List<Node> prefix = List.of();
  Node items;
  Node contains;
  int minContains;
  Integer maxContains;
  boolean containsMarks;
  Node unevaluatedItems;

  ContainerRules(int number, boolean allows) {
    this.number = number;
    this.allows = allows;
  }

  /** Whether an object or array could equal one of the listed values. */
  boolean listsSuch(boolean object) {
    for (Object option : allowed) {
      if (object ? option instanceof Map : option instanceof List) {
        return true;
      }
    }
    return false;
  }

  boolean isConstantSuch(boolean object) {
    return object ? constant instanceof Map : constant instanceof List;
  }
}
