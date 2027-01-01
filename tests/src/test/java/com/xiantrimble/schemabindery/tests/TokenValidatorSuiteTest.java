package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.jackson3.ValidatingParser;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import com.xiantrimble.schemabindery.runtime.TokenValidator;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks the suite's values token by token. {@link Validator}, which has the whole value, must find
 * the same problems.
 */
class TokenValidatorSuiteTest {
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final int SCHEMAS = Integer.getInteger("random.schemas", 20_000);

  /** A schema of the suite, ready to check with. */
  private record Ready(Suite.Case of, Validator validator, SchemaStore.Location schema) {}

  private static List<Ready> schemas() {
    List<Ready> out = new ArrayList<>();
    for (Suite.Case c : Suite.cases()) {
      SchemaStore store = new SchemaStore(c.draft());
      c.others().forEach(store::add);
      SchemaStore.Document document = store.add("schema.json", c.schema());
      out.add(new Ready(c, new Validator(store), document.location()));
    }
    return out;
  }

  @Test
  void parsedValuesGetTheSuitesAnswers() {
    List<String> wrong = new ArrayList<>();
    int count = 0;
    for (Ready schema : schemas()) {
      for (Suite.Instance i : schema.of.instances()) {
        count++;
        String label = schema.of + " / " + i.description();
        String json = Json.write(i.data());
        List<Violation> expected = schema.validator.validate(schema.schema, i.data());
        // Report: the reader gets what it gets without the check, and the list is there.
        try (ValidatingParser parser = parser(schema, json, OnViolation.REPORT)) {
          JsonNode read = MAPPER.readTree(parser);
          if (!read.equals(MAPPER.readTree(json))) {
            wrong.add(label + " was read as " + read);
          }
          if (parser.violations().isEmpty() != i.valid()) {
            wrong.add(label + " got the wrong answer: " + parser.violations());
          }
          if (!Set.copyOf(parser.violations()).equals(Set.copyOf(expected))) {
            wrong.add(label + " got " + parser.violations() + " and not " + expected);
          }
        } catch (RuntimeException e) {
          wrong.add(label + " threw " + e);
        }
        Set<Violation> atEnd = new HashSet<>(failure(schema, json, OnViolation.FAIL_AT_END));
        if (!atEnd.equals(Set.copyOf(expected))) {
          wrong.add(label + " failed at the end with " + atEnd + " and not " + expected);
        }
        List<Violation> first = failure(schema, json, OnViolation.FAIL_FAST);
        if (first.size() != (i.valid() ? 0 : 1) || !places(expected).containsAll(places(first))) {
          wrong.add(label + " failed fast with " + first + " and not one of " + expected);
        }
      }
    }
    System.out.println("Checked " + count + " values while parsing, " + wrong.size() + " wrong");
    assertEquals("", String.join("\n", wrong));
  }

  private static ValidatingParser parser(Ready schema, String json, OnViolation onViolation) {
    return new ValidatingParser(
        MAPPER.createParser(json), schema.validator, schema.schema, onViolation);
  }

  private static List<Violation> failure(Ready schema, String json, OnViolation onViolation) {
    try (ValidatingParser parser = parser(schema, json, onViolation)) {
      MAPPER.readTree(parser);
      return List.of();
    } catch (StreamReadException e) {
      return ((SchemaViolationException) e.getCause()).violations();
    }
  }

  /**
   * The broken rules without their words. A list that is too long is reported before its length is
   * known, so the words can differ. If it is too short as well, which takes a schema that
   * contradicts itself, one check names the one rule and the other the other.
   */
  private static Set<String> places(List<Violation> violations) {
    Set<String> out = new HashSet<>();
    for (Violation v : violations) {
      String rule = v.rule().replaceFirst("/max(Items|Properties)$", "/min$1");
      out.add(v.at() + " " + rule.replaceFirst("/maxContains$", "/contains") + " " + v.missing());
    }
    return out;
  }

  /** Tries every value in the suite against every schema. */
  @Test
  void anyValueGetsTheSameProblems() {
    List<Ready> schemas = schemas();
    Map<String, Object> values = new TreeMap<>();
    for (Ready schema : schemas) {
      schema.of.instances().forEach(i -> values.put(Json.normalize(i.data()), i.data()));
    }
    List<String> wrong = Collections.synchronizedList(new ArrayList<>());
    AtomicInteger count = new AtomicInteger();
    schemas.parallelStream()
        .forEach(
            schema -> {
              for (Object value : values.values()) {
                String problem = difference(schema.validator, schema.schema, value);
                if (problem != null) {
                  wrong.add(schema.of + " / " + problem);
                }
                count.incrementAndGet();
              }
            });
    System.out.println(
        "Any value with any schema, by tokens: " + count + " values, " + wrong.size() + " wrong");
    assertEquals("", String.join("\n", wrong.stream().sorted().limit(20).toList()));
  }

  /** The suite has one rule at a time, mostly. These have many, and refer to each other. */
  @Test
  void schemasWithManyRulesGetTheSameProblems() {
    List<String> wrong = Collections.synchronizedList(new ArrayList<>());
    Map<String, Integer> count = new ConcurrentSkipListMap<>();
    IntStream.range(0, SCHEMAS)
        .parallel()
        .forEach(
            seed -> {
              Draft draft = Draft.values()[seed % Draft.values().length];
              RandomSchemas random = new RandomSchemas(seed, draft);
              Map<String, Object> document = random.document();
              while (RandomSchemas.goesRound(document)) {
                document = random.document();
              }
              SchemaStore store = new SchemaStore(draft);
              SchemaStore.Location schema = store.add("schema.json", document).location();
              Validator validator = new Validator(store);
              for (int i = 0; i < 40; i++) {
                Object value = random.value(4);
                boolean valid = validator.isValid(schema, value);
                count.merge(valid ? "valid" : "invalid", 1, Integer::sum);
                String problem = difference(validator, schema, value);
                if (problem != null) {
                  wrong.add(draft + " " + Json.write(document) + " / " + problem);
                }
              }
            });
    System.out.println("Made-up schemas, by tokens: " + count + ", " + wrong.size() + " wrong");
    wrong.sort(Comparator.comparing(String::length));
    assertEquals("", String.join("\n", wrong.stream().limit(5).toList()));
  }

  /** What is different between checking a value and checking its tokens, or null. */
  private static String difference(Validator validator, SchemaStore.Location schema, Object value) {
    List<Violation> expected = validator.validate(schema, value);
    TokenValidator all = validator.tokens(schema, OnViolation.REPORT);
    try {
      send(value, all);
    } catch (JsonException e) {
      return Json.write(value) + " threw " + e;
    }
    if (!Set.copyOf(all.violations()).equals(Set.copyOf(expected))) {
      return Json.write(value) + " got " + all.violations() + " and not " + expected;
    }
    TokenValidator one = validator.tokens(schema, OnViolation.FAIL_FAST);
    try {
      send(value, one);
    } catch (SchemaViolationException e) {
      // What it found is looked at below.
    }
    return one.violations().size() != (expected.isEmpty() ? 0 : 1)
            || !places(expected).containsAll(places(one.violations()))
        ? Json.write(value) + " failed with " + one.violations() + " and not " + expected
        : null;
  }

  /** Sends a value as the tokens that a parser would give. */
  static void send(Object json, TokenValidator to) {
    if (json instanceof Map<?, ?> map) {
      to.startObject();
      map.forEach(
          (name, value) -> {
            to.name((String) name);
            send(value, to);
          });
      to.endObject();
    } else if (json instanceof List<?> list) {
      to.startArray();
      list.forEach(item -> send(item, to));
      to.endArray();
    } else {
      to.value(() -> json);
    }
  }
}
