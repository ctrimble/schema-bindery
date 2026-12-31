package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

  @Test
  void theUsualBuildersAreForRecords() {
    for (Builders builders : new Builders[] {null, Builders.NONE, Builders.PLAIN}) {
      for (Style style : Style.values()) {
        boolean expected =
            builders == null ? style == Style.RECORDS : builders == Builders.PLAIN;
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
