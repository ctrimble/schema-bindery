package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Single cases, many of them found in public schemas. */
class GeneratorTest {
  private static List<GeneratedFile> generate(String schema, Style style) {
    return new Generator(Options.of("p").withStyle(style)).add("thing.json", schema).generate();
  }

  private static List<GeneratedFile> generate(String schema) {
    return generate(schema, Style.MUTABLE);
  }

  /** Generates, compiles, checks that the schema comes back, and returns the document's class. */
  private static Class<?> roundTrip(String schema, Style style) {
    Compiled classes = Compiled.compile(generate(schema, style));
    assertEquals(
        Json.normalize(Json.parse(schema)),
        Json.normalize(
            SchemaCatalog.of(classes.type("p.Schemas")).documents().get("thing.json")));
    return classes.type("p.ThingSchema$Thing");
  }

  private static void survives(String schema, String value) {
    Binder binder = Binder.create();
    for (Style style : Style.values()) {
      Object written = binder.write(binder.read(Json.parse(value), roundTrip(schema, style)));
      assertEquals(Json.normalize(Json.parse(value)), Json.normalize(written));
    }
  }

  private static String source(String schema) {
    return generate(schema).stream()
        .filter(file -> file.path().equals("p/ThingSchema.java"))
        .findFirst()
        .orElseThrow()
        .content();
  }

  @Test
  void aPropertyDescribedAgainKeepsBothDescriptions() {
    survives(
        """
        {"type":"object","properties":{"a":{"$ref":"#/$defs/child"}},"$defs":{
          "base":{"type":"object","properties":{"kind":{"type":"string","title":"One"}}},
          "child":{"allOf":[{"$ref":"#/$defs/base"}],
                   "properties":{"kind":{"type":"string","title":"Two"},"x":{"type":"integer"}}}}}""",
        "{\"a\":{\"kind\":\"k\",\"x\":1}}");
  }

  @Test
  void anEmptyPatternIsAPatternToo() {
    survives(
        """
        {"type":"object","properties":{"a":{}},"patternProperties":{"":{"type":"string"}}}""",
        "{\"a\":\"1\",\"b\":\"2\"}");
  }

  @Test
  void namesThatClashInJavaStayApart() {
    String schema =
        """
        {"type":"object","properties":{
          "foo-bar":{"type":"string"},"fooBar":{"type":"integer"},"class":{"type":"string"},
          "":{"type":"string"},"$":{"type":"string"},"1st":{"type":"string"},
          "otherProperties":{"type":"string"},"value":{"type":"object","properties":{"a":{}}},
          "Value":{"type":"object","properties":{"b":{}}},"string":{"enum":["a-b","a_b","A_B",""]},
          "thing":{"type":"object","properties":{"thing":{"type":"object","properties":{"c":{}}}}}}}""";
    survives(
        schema,
        """
        {"foo-bar":"x","fooBar":1,"class":"c","":"e","$":"d","1st":"f","otherProperties":"o",
         "value":{"a":1},"Value":{"b":2},"string":"a_b","thing":{"thing":{"c":3}},"extra":[]}""");
    assertTrue(source(schema).contains("private Long fooBar;"));
  }

  @Test
  void anythingInADescriptionIsHarmless() {
    survives(
        """
        {"title":"*/ class X {} /* <b> @see $T $$ \\\\u000a","type":"object",
         "description":"\\u0000\\ud800 \\\\u0022","properties":{"a":{"description":"*/ $L"}}}""",
        "{\"a\":1}");
  }

  @Test
  void veryLongTextIsKept() {
    String text = "é".repeat(50_000);
    survives(
        "{\"type\":\"object\",\"description\":\"" + text + "\",\"x-long\":[\"" + text
            + "\"],\"properties\":{\"a\":{\"default\":\"" + text + "\"}}}",
        "{\"a\":1}");
  }

  @Test
  void keywordsWithOddValuesAreKept() {
    String schema =
        """
        {"type":["string"],"minLength":2.0,"maxLength":99999999999999999999,"required":[],
         "title":7,"readOnly":"yes","items":[],"examples":"none","deprecated":false,
         "enum":["ab"],"x":{"properties":{"$ref":1}},"properties":{},"$comment":""}""";
    for (Style style : Style.values()) {
      roundTrip(schema, style);
    }
  }

  @Test
  void enumsHoldAnyJson() {
    survives(
        """
        {"type":"object","properties":{"a":{"enum":[1,"1",1.5,true,null,{"b":[]},[2]]}}}""",
        "{\"a\":{\"b\":[]}}");
  }

  @Test
  void aSchemaThatContainsItself() {
    survives(
        """
        {"anyOf":[{"type":"string"},{"type":"array","items":{"$ref":"#"}},
                  {"type":"object","additionalProperties":{"$ref":"#"}}]}""",
        "[\"a\",[\"b\",{\"c\":[]}]]");
    survives("{\"type\":\"array\",\"items\":{\"$ref\":\"#\"}}", "[[],[[]]]");
  }

  @Test
  void ruledOutTypesNarrowTheRest() {
    String schema =
        """
        {"type":"object","properties":{
          "a":{"type":["string","integer"],"not":{"type":"integer"}},
          "b":{"allOf":[{"type":["string","boolean"]},{"type":["boolean","number"]}]},
          "c":{"not":{"not":{"type":"string"}}},
          "d":{"type":"number","not":{"type":"integer"}},
          "e":{"if":{"type":"string"},"then":false,"else":{"type":["string","boolean"]}}}}""";
    String source = source(schema);
    assertTrue(source.contains("private String a;"));
    assertTrue(source.contains("private Boolean b;"));
    assertTrue(source.contains("private String c;"));
    assertTrue(source.contains("private BigDecimal d;"));
    assertTrue(source.contains("private Boolean e;"));
  }

  @Test
  void everyBrokenReferenceIsNamed() {
    JsonException e =
        assertThrows(
            JsonException.class,
            () ->
                generate(
                    """
                    {"not":{"$ref":"#/$defs/none"},"if":{"$ref":"gone.json"},"then":true}"""));
    assertTrue(e.getMessage().contains("#/$defs/none") || e.getMessage().contains("/$defs/none"));
    assertTrue(e.getMessage().contains("gone.json"));
  }

  @Test
  void definitionsNamedLikeOurAnnotations() {
    survives(
        """
        {"type":"object","properties":{"a":{"$ref":"#/$defs/property"},"b":{"$ref":"#/$defs/list"},
           "c":{"type":"array","items":{"$ref":"#/$defs/type"}},"hashCode":{"type":"string"},
           "builder":{"type":"object","properties":{"build":{"type":["string","null"]}}}},
         "$defs":{
           "property":{"type":"object","properties":{"x":{"type":"string"}}},
           "list":{"type":"object","properties":{"y":{"type":"array","items":{}}}},
           "type":{"enum":["map","set"]},"map":{"type":"object","properties":{"z":{}}},
           "override":{"type":"object","properties":{"z":{}}}}}""",
        "{\"a\":{\"x\":\"1\"},\"b\":{\"y\":[1]},\"c\":[\"map\"],\"hashCode\":\"h\",\"builder\":{\"build\":null}}");
  }

  @Test
  void aRecordWithTooManyMembersBecomesAClass() {
    StringBuilder schema = new StringBuilder("{\"type\":\"object\",\"properties\":{\"p0\":{}");
    for (int i = 1; i < 300; i++) {
      schema.append(",\"p").append(i).append("\":{\"type\":\"string\"}");
    }
    survives(schema.append("}}").toString(), "{\"p299\":\"x\",\"p0\":null}");
  }

  @Test
  void propertiesNamedLikeOurVariables() {
    String schema =
        """
        {"type":"object","properties":{"out":{"type":"string"},"other":{"type":"string"},
         "that":{"type":"string"},"json":{"type":"string"},"value":{"type":"string"}}}""";
    survives(schema, "{\"out\":\"1\",\"other\":\"2\",\"that\":\"3\",\"json\":\"4\",\"value\":\"5\"}");
    Class<?> type = roundTrip(schema, Style.MUTABLE);
    Binder binder = Binder.create();
    assertEquals(
        binder.read(Json.parse("{\"other\":\"2\"}"), type),
        binder.read(Json.parse("{\"other\":\"2\"}"), type));
    assertNotEquals(
        binder.read(Json.parse("{\"other\":\"2\"}"), type),
        binder.read(Json.parse("{\"other\":\"3\"}"), type));
  }
}
