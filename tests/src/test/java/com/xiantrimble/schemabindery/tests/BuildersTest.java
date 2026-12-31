package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.generator.Builders;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The builders, called the way an application calls them. */
class BuildersTest {
  private static final String THING =
      """
      {
        "type": "object",
        "required": ["id", "kind", "note"],
        "properties": {
          "id": {"type": "string"},
          "kind": {"const": "thing"},
          "note": {"type": ["string", "null"]},
          "size": {"type": ["integer", "null"], "default": 3},
          "tags": {"type": "array", "items": {"type": "string"}},
          "equals": true,
          "build": {"type": "string"}
        }
      }
      """;

  private static Options options(Style style, Builders builders) {
    return Options.of("p").withStyle(style).withBuilders(builders);
  }

  /** Compiles classes for a schema, with a class {@code Use} whose method {@code run} has the code. */
  private static Object run(Options options, String schema, String code) {
    List<GeneratedFile> files =
        new ArrayList<>(new Generator(options).add("thing.json", schema).generate());
    files.add(
        new GeneratedFile(
            "p/Use.java",
            """
            package p;
            import java.util.*;
            import p.ThingSchema.*;
            public class Use {
              public static Object run() {
                %s
              }
            }
            """
                .formatted(code)));
    try {
      return Compiled.compile(files).type("p.Use").getMethod("run").invoke(null);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  private static void same(String json, Object value) {
    Object written = Binder.create().checkOnWrite(false).write(value);
    assertTrue(Json.equal(Json.parse(json), written), () -> Json.write(written));
  }

  @ParameterizedTest
  @EnumSource
  void plainBuildersTakePropertiesInAnyOrder(Style style) {
    Object thing =
        run(
            options(style, Builders.PLAIN),
            THING,
            """
            return Thing.builder().tags(List.of("b")).note(null).equals_(1).build("x").id("a")
                .otherProperties(Map.of("more", true)).build();
            """);
    same(
        "{\"id\":\"a\",\"kind\":\"thing\",\"note\":null,\"tags\":[\"b\"],\"equals\":1,\"build\":\"x\","
            + "\"more\":true}",
        thing);
    assertEquals(List.of(), Binder.create().validate(thing));
  }

  /**
   * The annotations say what the default is. The builder doesn't make it up. A required property that
   * may be null is one until it gets a value.
   */
  @ParameterizedTest
  @EnumSource
  void whatIsLeftOutStaysOut(Style style) {
    Options options = options(style, Builders.PLAIN);
    same("{\"kind\":\"thing\",\"note\":null}", run(options, THING, "return Thing.builder().build();"));
    same(
        "{\"kind\":\"thing\",\"note\":null,\"size\":null}",
        run(options, THING, "return Thing.builder().size(null).build();"));
    same(
        "{\"kind\":\"thing\",\"note\":null,\"size\":4}",
        run(
            options,
            THING,
            "return Thing.builder().size(null).build().toBuilder().size(4L).build();"));
  }

  @Test
  void objectsFromOneBuilderShareNoList() {
    Object same =
        run(
            options(Style.MUTABLE, Builders.PLAIN),
            THING,
            """
            Thing.Builder builder = Thing.builder().tags(List.of("a"));
            Thing one = builder.build();
            Thing two = builder.build();
            one.getTags().add("b");
            one.getOtherProperties().put("x", 1);
            Thing three = one.toBuilder().build();
            three.getTags().add("c");
            return List.of(two.getTags(), two.getOtherProperties(), one.getTags());
            """);
    assertEquals(List.of(List.of("a"), Map.of(), List.of("a", "b")), same);
  }

  /** {@code kind} is fixed, so nobody has to say it. */
  @ParameterizedTest
  @EnumSource
  void stagedBuildersAskForTheRequiredProperties(Style style) {
    Options options = options(style, Builders.STAGED);
    same(
        "{\"id\":\"a\",\"kind\":\"thing\",\"note\":null,\"size\":2}",
        run(options, THING, "return Thing.builder().id(\"a\").note(null).size(2L).build();"));
    same(
        "{\"id\":\"b\",\"kind\":\"thing\",\"note\":null}",
        run(
            options,
            THING,
            "return Thing.builder().id(\"a\").note(null).build().toBuilder().id(\"b\").build();"));
  }

  @ParameterizedTest
  @EnumSource
  void codeThatForgetsARequiredPropertyDoesNotCompile(Style style) {
    Options options = options(style, Builders.STAGED);
    for (Map.Entry<String, String> wrong :
        Map.of(
                "Thing.builder().build()", "NeedsId",
                "Thing.builder().id(\"a\").build()", "NeedsNote",
                "Thing.builder().note(\"n\")", "NeedsId",
                "Thing.builder().id(\"a\").size(1L)", "NeedsNote",
                "new Thing.Builder()", "private")
            .entrySet()) {
      AssertionError error =
          assertThrows(
              AssertionError.class,
              () -> run(options, THING, "return " + wrong.getKey() + ";"));
      assertTrue(error.getMessage().contains(wrong.getValue()), error.getMessage());
    }
  }

  @ParameterizedTest
  @EnumSource
  void stagesFollowAllOfAndTuples(Style style) {
    Object thing =
        run(
            options(style, Builders.STAGED),
            """
            {
              "allOf": [
                {"$ref": "#/$defs/named"},
                {"required": ["at"]}
              ],
              "required": ["size"],
              "properties": {
                "size": {"type": "integer"},
                "at": {
                  "type": "array",
                  "prefixItems": [{"type": "number"}, {"type": "number"}, {"type": "string"}],
                  "minItems": 2
                }
              },
              "$defs": {
                "named": {
                  "type": "object",
                  "required": ["name"],
                  "properties": {"name": {"type": "string"}, "alias": {"type": "string"}}
                }
              }
            }
            """,
            """
            Thing.At at = Thing.At.builder().item1(new java.math.BigDecimal("1.5"))
                .item2(java.math.BigDecimal.ONE).build();
            Named named = Named.builder().name("n").build();
            Map<String, Object> asked = new TreeMap<>();
            for (Class<?> stage : Thing.Stages.class.getDeclaredClasses()) {
              asked.put(stage.getSimpleName(), 1);
            }
            return List.of(asked.keySet().toString(), at);
            """);
    assertEquals("[NeedsAt, NeedsName, NeedsSize]", ((List<?>) thing).get(0));
    same("[1.5,1]", ((List<?>) thing).get(1));
  }

  @ParameterizedTest
  @EnumSource
  void saysWhatItCannotAskFor(Style style) {
    String schema =
        "{\"type\":\"object\",\"required\":[\"id\",\"b<\",\"a\"],"
            + "\"properties\":{\"id\":{\"type\":\"string\"}}}";
    String file =
        new Generator(options(style, Builders.STAGED))
            .add("thing.json", schema).generate().stream()
                .map(GeneratedFile::content)
                .filter(text -> text.contains("NeedsId"))
                .findFirst()
                .orElseThrow();
    assertTrue(file.contains("the schema requires <code>a, b&lt;</code>"), file);
  }

  /** Types of the schema can have the names that the builders use. */
  @ParameterizedTest
  @EnumSource
  void namesDoNotGetInTheWay(Style style) {
    String type =
        "{\"type\":\"object\",\"required\":[\"id\"],\"properties\":{\"id\":{\"type\":\"string\"}}}";
    String schema =
        """
        {
          "type": "object",
          "required": ["id", "builder", "stages", "needsId", "own"],
          "properties": {
            "id": {"$ref": "#/$defs/needsId"},
            "builder": {"$ref": "#/$defs/builder"},
            "stages": {"$ref": "#/$defs/stages"},
            "needsId": {"$ref": "#/$defs/needsId"},
            "own": {
              "type": "object",
              "required": ["stages", "builder"],
              "properties": {"stages": %1$s, "builder": %1$s, "far": {"$ref": "#/$defs/stages"}}
            }
          },
          "$defs": {"needsId": %1$s, "builder": %1$s, "stages": %1$s}
        }
        """
            .formatted(type);
    for (Builders builders : List.of(Builders.PLAIN, Builders.STAGED)) {
      Compiled.compile(
          new Generator(options(style, builders)).add("thing.json", schema).generate());
    }
  }

  @Test
  void theUsualBuildersAreForRecords() {
    for (Builders builders : new Builders[] {null, Builders.NONE, Builders.PLAIN, Builders.STAGED}) {
      for (Style style : Style.values()) {
        boolean expected =
            builders == null ? style == Style.RECORDS : builders != Builders.NONE;
        for (GeneratedFile file :
            new Generator(options(style, builders)).add("thing.json", THING).generate()) {
          if (file.path().endsWith("ThingSchema.java")) {
            assertEquals(
                expected, file.content().contains("Builder toBuilder()"), style + " " + builders);
          }
        }
      }
    }
  }
}
