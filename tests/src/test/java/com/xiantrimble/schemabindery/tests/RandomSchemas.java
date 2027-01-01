package com.xiantrimble.schemabindery.tests;

import com.xiantrimble.schemabindery.annotation.Draft;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Makes up schemas that put many rules in one place, and values that are about as they ask. */
final class RandomSchemas {
  private static final List<String> NAMES = List.of("a", "b", "c", "x-1", "a/b~c");
  private static final List<String> DEFINED = List.of("one", "two", "three");

  private final Random random;
  private final Draft draft;
  private final boolean old;

  RandomSchemas(long seed, Draft draft) {
    this.random = new Random(seed);
    this.draft = draft;
    this.old = draft == Draft.DRAFT_4 || draft == Draft.DRAFT_6 || draft == Draft.DRAFT_7;
  }

  /** A document with definitions that refer to each other, or to the document. */
  Map<String, Object> document() {
    Map<String, Object> out = schema(3);
    if (old) {
      // Beside a reference nothing counts there, and a document that only refers is a poor test.
      out.remove("$ref");
    }
    Map<String, Object> definitions = new LinkedHashMap<>();
    DEFINED.forEach(name -> definitions.put(name, schema(2)));
    out.put("$defs", definitions);
    if (draft == Draft.DRAFT_2019_09 && chance(3)) {
      out.put("$recursiveAnchor", true);
    }
    if (draft == Draft.DRAFT_2020_12) {
      out.put("$dynamicAnchor", "node");
      // A part with an address of its own, where the dynamic reference starts.
      Map<String, Object> part = schema(1);
      part.put("$id", "https://example.com/part");
      part.put("$dynamicAnchor", "node");
      definitions.put("part", part);
    }
    return out;
  }

  /** Whether a schema leads back to itself for the same value. Then it means nothing. */
  static boolean goesRound(Map<String, Object> document) {
    Map<?, ?> definitions = (Map<?, ?>) document.get("$defs");
    return leadsTo(document, document, definitions, new ArrayList<>())
        || definitions.values().stream()
            .anyMatch(each -> leadsTo(each, document, definitions, new ArrayList<>()));
  }

  private static boolean leadsTo(
      Object schema, Object document, Map<?, ?> definitions, List<Object> before) {
    if (!(schema instanceof Map<?, ?> map)) {
      return false;
    }
    if (before.stream().anyMatch(each -> each == schema)) {
      return true;
    }
    List<Object> next = new ArrayList<>();
    for (String keyword : List.of("not", "if", "then", "else")) {
      next.add(map.get(keyword));
    }
    for (String keyword : List.of("allOf", "anyOf", "oneOf")) {
      if (map.get(keyword) instanceof List<?> list) {
        next.addAll(list);
      }
    }
    for (String keyword : List.of("dependentSchemas", "dependencies")) {
      if (map.get(keyword) instanceof Map<?, ?> named) {
        next.addAll(named.values());
      }
    }
    if (map.get("$ref") instanceof String reference) {
      next.add(
          reference.equals("#") ? document : definitions.get(reference.replace("#/$defs/", "")));
    }
    if (map.containsKey("$recursiveRef") || map.containsKey("$dynamicRef")) {
      next.add(document);
      next.add(definitions.get("part"));
    }
    before.add(schema);
    boolean round = next.stream().anyMatch(each -> leadsTo(each, document, definitions, before));
    before.remove(before.size() - 1);
    return round;
  }

  private boolean chance(int in) {
    return random.nextInt(in) == 0;
  }

  private <T> T pick(List<T> from) {
    return from.get(random.nextInt(from.size()));
  }

  private Object any(int depth) {
    return depth <= 0 || chance(8) ? simple() : schema(depth);
  }

  private Object simple() {
    if (draft != Draft.DRAFT_4 && chance(3)) {
      return !chance(3);
    }
    return new LinkedHashMap<>(
        switch (random.nextInt(5)) {
          case 0 -> Map.of("type", pick(List.of("string", "integer", "object", "array")));
          case 1 -> Map.of("minimum", number(1));
          case 2 -> Map.of("maxLength", number(1));
          case 3 -> Map.of("enum", List.of(number(1), "a", List.of(), Map.of("a", number(1))));
          default -> Map.of();
        });
  }

  private static BigDecimal number(int value) {
    return BigDecimal.valueOf(value);
  }

  private List<Object> several(int depth) {
    List<Object> out = new ArrayList<>();
    for (int i = random.nextInt(3); i >= 0; i--) {
      out.add(any(depth));
    }
    return out;
  }

  private Map<String, Object> byName(int depth) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (int i = random.nextInt(3); i >= 0; i--) {
      out.put(pick(NAMES), any(depth));
    }
    return out;
  }

  private Map<String, Object> schema(int depth) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (int i = 1 + random.nextInt(4); i > 0; i--) {
      int inner = depth - 1;
      switch (random.nextInt(30)) {
        case 0 -> out.put("type", pick(List.of("object", "array", List.of("object", "array"))));
        case 1, 2, 3, 4 -> out.put("properties", byName(inner));
        case 5 -> out.put("patternProperties", Map.of(pick(List.of("^x", "a", ".")), any(inner)));
        case 6 -> out.put("additionalProperties", any(inner));
        case 7 -> out.put("required", List.of(pick(NAMES)));
        case 8 -> out.put("minProperties", number(random.nextInt(3)));
        case 9 -> out.put("maxProperties", number(random.nextInt(4)));
        case 10 -> out.put("propertyNames", Map.of("maxLength", number(random.nextInt(4))));
        case 11, 12 -> out.put("items", old && chance(2) ? several(inner) : any(inner));
        case 13 ->
            out.put(
                old ? "additionalItems" : "prefixItems", old ? any(inner) : several(inner));
        case 14 -> out.put("contains", any(inner));
        case 15 -> out.put(pick(List.of("minContains", "maxContains")), number(random.nextInt(3)));
        case 16 -> out.put(pick(List.of("minItems", "maxItems")), number(random.nextInt(4)));
        case 17 -> out.put("uniqueItems", true);
        case 18 -> out.put("allOf", several(inner));
        case 19 -> out.put("anyOf", several(inner));
        case 20 -> out.put("oneOf", several(inner));
        case 21 -> out.put("not", any(inner));
        case 22 -> {
          out.put("if", any(inner));
          out.put("then", any(inner));
          out.put("else", any(inner));
        }
        case 23 -> out.put(old ? "dependencies" : "dependentSchemas", byName(inner));
        case 24 ->
            out.put(
                old ? "dependencies" : "dependentRequired",
                Map.of(pick(NAMES), List.of(pick(NAMES))));
        case 25 -> out.put("unevaluatedProperties", any(inner));
        case 26 -> out.put("unevaluatedItems", any(inner));
        case 27 -> out.put("const", value(2));
        default -> refer(out);
      }
    }
    return out;
  }

  private void refer(Map<String, Object> out) {
    if (draft == Draft.DRAFT_2020_12 && chance(3)) {
      out.put("$dynamicRef", chance(2) ? "#node" : "https://example.com/part#node");
    } else if (draft == Draft.DRAFT_2019_09 && chance(3)) {
      out.put("$recursiveRef", "#");
    } else if (old || !chance(3)) {
      out.put("$ref", chance(6) ? "#" : "#/$defs/" + pick(DEFINED));
    }
  }

  /** A value with the names and numbers that the schemas use. */
  Object value(int depth) {
    int kind = random.nextInt(depth > 0 ? 12 : 4);
    if (kind > 7) {
      List<Object> out = new ArrayList<>();
      for (int i = random.nextInt(4); i > 0; i--) {
        out.add(value(depth - 1));
      }
      return out;
    }
    if (kind > 3) {
      Map<String, Object> out = new LinkedHashMap<>();
      for (int i = random.nextInt(4); i > 0; i--) {
        out.put(pick(NAMES), value(depth - 1));
      }
      return out;
    }
    return switch (kind) {
      case 0 -> number(random.nextInt(3));
      case 1 -> new BigDecimal("1.0");
      case 2 -> pick(List.of("a", "abc", ""));
      default -> chance(2) ? null : chance(2);
    };
  }
}
