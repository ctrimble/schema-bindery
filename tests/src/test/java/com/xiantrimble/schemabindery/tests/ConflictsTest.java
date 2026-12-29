package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.generator.Conflict;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.Validator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Rules that can't all hold. */
class ConflictsTest {
  private static List<Conflict> conflicts(String schema) {
    return new Generator(Options.of("p")).add("s.json", schema).conflicts();
  }

  /** What is impossible, and the rules in the way, without the document's name. */
  private static List<String> found(String schema) {
    return conflicts(schema).stream()
        .map(
            c ->
                (c.kind() + " " + c.schema() + (c.property() == null ? "" : " " + c.property())
                        + " " + c.places())
                    .replace("s.json#", "#"))
        .toList();
  }

  private static void only(String schema, String... expected) {
    assertEquals(List.of(expected), found(schema));
  }

  @Test
  void types() {
    only(
        "{\"allOf\":[{\"type\":\"string\"},{\"type\":\"integer\"}]}",
        "SCHEMA # [#/allOf/0/type, #/allOf/1/type]");
    only(
        "{\"type\":\"object\",\"required\":[\"x\"],\"allOf\":[{\"required\":[\"x\"]},{\"type\":\"array\"}]}",
        "SCHEMA # [#/type, #/allOf/1/type]");
    only(
        "{\"type\":[\"string\",\"null\"],\"not\":{\"type\":[\"string\",\"null\",\"array\"]}}",
        "SCHEMA # [#/type, #/not]");
    only(
        """
        {"allOf":[{"type":["string","array"]},{"type":["array","object"]},{"type":["object","string"]}]}""",
        "SCHEMA # [#/allOf/0/type, #/allOf/1/type, #/allOf/2/type]");
  }

  @Test
  void rangesAndLengths() {
    only("{\"type\":\"integer\",\"minimum\":10,\"maximum\":5}", "SCHEMA # [#/minimum, #/maximum]");
    only(
        "{\"type\":\"number\",\"exclusiveMinimum\":5,\"maximum\":5}",
        "SCHEMA # [#/exclusiveMinimum, #/maximum]");
    only(
        "{\"type\":\"integer\",\"exclusiveMinimum\":1,\"exclusiveMaximum\":2}",
        "SCHEMA # [#/exclusiveMinimum, #/exclusiveMaximum]");
    only("{\"type\":\"number\",\"exclusiveMinimum\":1,\"exclusiveMaximum\":2}");
    only("{\"type\":\"string\",\"minLength\":5,\"maxLength\":2}", "SCHEMA # [#/minLength, #/maxLength]");
    only("{\"type\":\"array\",\"minItems\":2,\"maxItems\":1}", "SCHEMA # [#/minItems, #/maxItems]");
    only(
        "{\"type\":\"object\",\"required\":[\"a\",\"b\"],\"maxProperties\":1}",
        "SCHEMA # [#/required, #/maxProperties]");
    // A string would still do.
    only("{\"minimum\":10,\"maximum\":5}");
  }

  @Test
  void theOldSpellingOfExclusiveBounds() {
    String schema = "{\"type\":\"number\",\"minimum\":5,\"exclusiveMinimum\":true,\"maximum\":5}";
    assertEquals(
        1,
        new Generator(Options.of("p").withDefaultDraft(Draft.DRAFT_4)).add("s", schema).conflicts().size());
    assertEquals(
        0,
        new Generator(Options.of("p").withDefaultDraft(Draft.DRAFT_7)).add("s", schema).conflicts().size());
  }

  @Test
  void listedValues() {
    only("{\"allOf\":[{\"const\":\"a\"},{\"const\":\"b\"}]}", "SCHEMA # [#/allOf/0/const, #/allOf/1/const]");
    only("{\"enum\":[\"a\",\"b\"],\"allOf\":[{\"enum\":[\"c\"]}]}", "SCHEMA # [#/allOf/0/enum, #/enum]");
    only("{\"type\":\"integer\",\"enum\":[\"1\",\"2\"]}", "SCHEMA # [#/enum, #/type]");
    only("{\"enum\":[\"ab\",\"cd\"],\"pattern\":\"^x\"}", "SCHEMA # [#/enum, #/pattern]");
    only("{\"enum\":[\"ab\",\"xd\"],\"pattern\":\"^x\"}");
  }

  @Test
  void aRequiredPropertyThatAClosedBranchForbids() {
    only(
        """
        {"type":"object","allOf":[{"required":["x"]},
          {"properties":{"y":{}},"additionalProperties":false}]}""",
        "SCHEMA # [#/allOf/0/required, #/allOf/1/additionalProperties]");
  }

  @Test
  void anOptionalPropertyThatAClosedBranchForbids() {
    only(
        """
        {"type":"object","properties":{"x":{"type":"string"}},
         "allOf":[{"properties":{"y":{}},"additionalProperties":false}]}""",
        "PROPERTY # x [#/properties/x, #/allOf/0/additionalProperties]");
  }

  @Test
  void aConflictInAPropertyReachesTheSchemasThatNeedIt() {
    only(
        """
        {"type":"object","required":["a"],"properties":{
          "a":{"type":"object","required":["b"],"properties":{"b":{"type":"string","enum":[1]}}},
          "c":{"type":"boolean","allOf":[{"type":"null"}]}}}""",
        "SCHEMA # [#/required, #/properties/a/required, #/properties/a/properties/b/enum,"
            + " #/properties/a/properties/b/type]",
        "SCHEMA #/properties/a [#/properties/a/required, #/properties/a/properties/b/enum,"
            + " #/properties/a/properties/b/type]",
        "SCHEMA #/properties/a/properties/b [#/properties/a/properties/b/enum,"
            + " #/properties/a/properties/b/type]",
        "SCHEMA #/properties/c [#/properties/c/type, #/properties/c/allOf/0/type]");
    only(
        "{\"type\":\"object\",\"properties\":{\"c\":{\"type\":\"boolean\",\"enum\":[1]}}}",
        "PROPERTY #/properties/c [#/properties/c/enum, #/properties/c/type]");
  }

  @Test
  void aPropertyAndAPattern() {
    only(
        """
        {"type":"object","properties":{"x-a":{"type":"string"}},
         "patternProperties":{"^x-":{"type":"integer"}}}""",
        "PROPERTY # x-a [#/properties/x-a/type, #/patternProperties/^x-/type]");
  }

  @Test
  void aPropertyDescribedTwice() {
    only(
        """
        {"type":"object","allOf":[{"$ref":"#/$defs/a"},{"allOf":[{"$ref":"#/$defs/b"}]}],"$defs":{
          "a":{"properties":{"n":{"type":"string"},"m":{"type":"string"}}},
          "b":{"properties":{"n":{"type":"integer"},"m":{"minLength":1}}}}}""",
        "PROPERTY # n [#/$defs/a/properties/n/type, #/$defs/b/properties/n/type]");
  }

  @Test
  void alternativesThatAllFail() {
    only(
        """
        {"type":"string","oneOf":[{"type":"integer"},{"minLength":3,"maxLength":1}]}""",
        "SCHEMA # [#/oneOf, #/type, #/oneOf/0/type]");
    only("{\"type\":\"string\",\"anyOf\":[{\"type\":\"integer\"},{\"minLength\":3}]}");
  }

  @Test
  void listsThatNeedAnImpossibleItem() {
    only(
        """
        {"type":"array","minItems":1,"items":{"type":"string","enum":[1]}}""",
        "SCHEMA # [#/minItems, #/items/enum, #/items/type]",
        "SCHEMA #/items [#/items/enum, #/items/type]");
    only("{\"type\":\"array\",\"items\":false}");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "false",
        "{\"not\":{}}",
        "{\"type\":\"object\",\"properties\":{\"a\":false,\"b\":{\"not\":{}},\"c\":{\"not\":{\"title\":\"no\"}}}}",
        "{\"type\":\"object\",\"properties\":{\"a\":{}},\"allOf\":[{\"properties\":{\"a\":false}}]}",
        "{\"not\":{\"type\":\"string\",\"enum\":[1]},\"if\":{\"type\":\"string\",\"const\":2}}",
        "{\"type\":\"string\",\"allOf\":[{\"pattern\":\"^a\"},{\"pattern\":\"^b\"}]}",
        "{\"type\":\"object\",\"required\":[\"me\"],\"properties\":{\"me\":{\"$ref\":\"#\"}}}",
        "{\"type\":\"object\",\"required\":[\"x-a\"],\"patternProperties\":{\"^x-\":{}},\"additionalProperties\":false}"
      })
  void whatIsDeliberateOrNotCertainIsLeftAlone(String schema) {
    only(schema);
  }

  /** The suite knows a value that each of these schemas accepts, so none of them is impossible. */
  @Test
  void neverContradictsTheOfficialSuite() {
    int schemas = 0;
    for (Suite.Case c : Suite.cases()) {
      Map<String, Object> documents = new TreeMap<>(c.others());
      documents.put("schema.json", c.schema());
      Generator generator = new Generator(Options.of("p").withDefaultDraft(c.draft()));
      SchemaStore store = new SchemaStore(c.draft());
      documents.forEach(
          (uri, document) -> {
            generator.add(uri, document);
            store.add(uri, document);
          });
      List<Conflict> found = generator.conflicts();
      if (found.stream().noneMatch(f -> f.kind() == Conflict.Kind.SCHEMA)) {
        continue;
      }
      schemas++;
      Validator validator = new Validator(store);
      for (Conflict conflict : found) {
        if (conflict.kind() == Conflict.Kind.SCHEMA && !conflict.schema().contains("://")) {
          int cut = conflict.schema().indexOf('#');
          SchemaStore.Location at =
              store.at(conflict.schema().substring(0, cut), conflict.schema().substring(cut + 1));
          for (Object value : values()) {
            assertTrue(!validator.isValid(at, value), () -> c + ": " + conflict + " " + Json.write(value));
          }
        }
      }
    }
    System.out.println("Schemas of the suite with a conflict: " + schemas);
  }

  private static List<Object> values() {
    List<Object> out = new ArrayList<>();
    Suite.cases().forEach(c -> c.instances().forEach(test -> out.add(test.data())));
    return out.stream().distinct().toList();
  }

  @Test
  void theMessageNamesBothPlaces() {
    assertEquals(
        "s.json#: nothing can match this schema. s.json#/minimum asks for at least 10, and"
            + " s.json#/maximum for at most 5.",
        conflicts("{\"type\":\"integer\",\"minimum\":10,\"maximum\":5}").get(0).toString());
  }
}
