package com.xiantrimble.schemabindery.tests;

import static com.xiantrimble.schemabindery.tests.FrameworkTests.call;
import static com.xiantrimble.schemabindery.tests.FrameworkTests.get;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.MisfitException;
import com.xiantrimble.schemabindery.runtime.Missing;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Reads what breaks the rules, finds out what is wrong with it, and writes it back. */
class LenientReadingTest {
  private static final Binder BINDER = Binder.create().checkOnWrite(false);

  private static Class<?> type(String schema, Options options) {
    return Compiled.compile(new Generator(options).add("thing.json", schema).generate())
        .type("p.ThingSchema$Thing");
  }

  private static Class<?> type(String schema, Style style) {
    return type(schema, Options.of("p").withStyle(style));
  }

  /** Reads a value, checks that it would be written as it was, and returns the object. */
  private static Object read(Class<?> type, String json) {
    Object read = BINDER.read(Json.parse(json), type);
    assertTrue(Json.equal(Json.parse(json), BINDER.write(read)), () -> Json.write(BINDER.write(read)));
    return read;
  }

  private static List<String> problems(Object value) {
    return BINDER.validate(value).stream().map(Violation::toString).toList();
  }

  private static BigDecimal number(String text) {
    return new BigDecimal(text);
  }

  @ParameterizedTest
  @EnumSource
  void everyProblemIsListed(Style style) throws Exception {
    Class<?> type =
        type(
            """
            {"type":"object","required":["id"],"properties":{
              "id":{"type":"string"},"code":{"type":"string","pattern":"^[A-Z]+$"},
              "size":{"type":"integer","maximum":10}}}""",
            style);
    Object thing = read(type, "{\"code\":\"abc\",\"size\":11}");
    assertEquals("abc", get(thing, "code"));
    assertEquals(11L, get(thing, "size"));
    assertEquals(Map.of(), get(thing, "unfitValues"));
    assertEquals(3, problems(thing).size(), () -> problems(thing).toString());
    assertThrows(
        RuntimeException.class,
        () -> Binder.create().checkOnRead(true).read(Json.parse("{\"size\":11}"), type));
  }

  @ParameterizedTest
  @EnumSource
  void aClosedClassKeepsWhatItForbids(Style style) throws Exception {
    Class<?> type =
        type(
            """
            {"type":"object","additionalProperties":false,"properties":{"a":{"type":"string"}}}""",
            style);
    Object thing = read(type, "{\"a\":\"b\",\"a/b\":{\"c\":[1,null]}}");
    assertEquals(
        Map.of("/a~1b", Json.parse("{\"c\":[1,null]}")), get(thing, "unfitValues"));
    assertEquals(1, problems(thing).size());
  }

  @ParameterizedTest
  @EnumSource
  void aNumberTooLargeForItsMemberIsKept(Style style) throws Exception {
    Class<?> type =
        type("{\"properties\":{\"a\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":9}}}", style);
    Object thing = read(type, "{\"a\":123456789012}");
    assertNull(get(thing, "a"));
    assertEquals(Map.of("/a", number("123456789012")), get(thing, "unfitValues"));
    assertEquals(1, problems(thing).size());
  }

  @ParameterizedTest
  @EnumSource
  void theClosestOptionIsTheOneWithTheTag(Style style) throws Exception {
    // By the count of broken rules alone, a broken circle would be a square.
    Class<?> type =
        type(
            """
            {"properties":{"shape":{"oneOf":[
              {"title":"Square","type":"object","required":["kind"],
               "properties":{"kind":{"const":"square"}}},
              {"title":"Circle","type":"object","required":["kind","x","y","r"],
               "properties":{"kind":{"const":"circle"},"r":{"type":"number"}}}]}}}""",
            style);
    Object circle = get(read(type, "{\"shape\":{\"kind\":\"circle\"}}"), "shape");
    assertEquals("Circle", circle.getClass().getSimpleName());
    Object neither = get(read(type, "{\"shape\":{\"kind\":\"cube\"}}"), "shape");
    assertEquals("Square", neither.getClass().getSimpleName());
    Object nothing = read(type, "{\"shape\":7}");
    assertNull(get(nothing, "shape"));
    assertEquals(1, problems(nothing).size());
  }

  @ParameterizedTest
  @EnumSource
  void anAbsentPropertyIsNotANull(Style style) throws Exception {
    Class<?> type =
        type(
            "{\"required\":[\"a\"],\"properties\":{\"a\":{\"type\":[\"string\",\"null\"]}}}",
            style);
    assertEquals(List.of(), problems(read(type, "{\"a\":null}")));
    Object thing = read(type, "{}");
    assertEquals(Map.of("/a", Missing.MISSING), get(thing, "unfitValues"));
    assertEquals(1, problems(thing).size());
  }

  @ParameterizedTest
  @EnumSource
  void tuplesAndListsKeepTheirPlaces(Style style) throws Exception {
    Class<?> type =
        type(
            """
            {"properties":{
              "pair":{"type":"array","prefixItems":[{"type":"string"},{"type":"integer"}],"items":false},
              "all":{"type":"array","items":{"type":"integer"}},
              "by":{"type":"object","additionalProperties":{"type":"integer"}}}}""",
            style);
    Object thing =
        read(type, "{\"pair\":[1,2,3],\"all\":[1,\"two\",3],\"by\":{\"x\":1,\"y\":\"z\"}}");
    assertEquals(2L, ((Number) get(get(thing, "pair"), "item2")).longValue());
    assertEquals(
        Map.of("/0", number("1"), "/2", number("3")), get(get(thing, "pair"), "unfitValues"));
    assertEquals(Arrays.asList(1L, null, 3L), get(thing, "all"));
    assertEquals(Map.of("/all/1", "two", "/by/y", "z"), get(thing, "unfitValues"));
    assertEquals(4, problems(thing).size(), () -> problems(thing).toString());
  }

  @ParameterizedTest
  @EnumSource
  void aListAsAnOptionKeepsItsPlaces(Style style) throws Exception {
    Class<?> type =
        type(
            "{\"oneOf\":[{\"type\":\"array\",\"items\":{\"type\":\"integer\"}},{\"type\":\"string\"}]}",
            style);
    Object list = read(type, "[1,\"two\"]");
    assertEquals(Arrays.asList(1L, null), get(list, "value"));
    assertEquals(1, problems(list).size());
  }

  @ParameterizedTest
  @EnumSource
  void draft4TellsWholeNumbersFromFractions(Style style) throws Exception {
    Class<?> type =
        type(
            "{\"properties\":{\"a\":{\"type\":\"integer\"}}}",
            Options.of("p").withStyle(style).withDefaultDraft(Draft.DRAFT_4));
    Object thing = read(type, "{\"a\":1.0}");
    assertEquals(1L, get(thing, "a"));
    assertEquals(1, problems(thing).size());
  }

  @ParameterizedTest
  @EnumSource
  void onlyTheWrongKindOfDocumentStopsTheReading(Style style) {
    Class<?> type = type("{\"type\":\"object\",\"properties\":{\"a\":true}}", style);
    assertThrows(MisfitException.class, () -> BINDER.read(Json.parse("[]"), type));
  }

  @ParameterizedTest
  @EnumSource
  void anOptionIsCheckedAsItsUnion(Style style) throws Exception {
    Class<?> type =
        type(
            """
            {"oneOf":[
              {"title":"A","type":"object","required":["a"],"properties":{"a":{"type":"string"}}},
              {"title":"B","type":"object","required":["b"],"properties":{"b":{"type":"string"}}}]}""",
            style);
    Object both = read(type, "{\"a\":\"1\",\"b\":\"2\"}");
    assertEquals(1, problems(both).size());
  }

  /** What takes the place of a value that didn't fit counts from then on. */
  @Test
  void aNewValueReplacesOneThatDidNotFit() throws Exception {
    Class<?> type = type("{\"properties\":{\"a\":{\"type\":\"string\"}}}", Style.MUTABLE);
    Object thing = read(type, "{\"a\":5}");
    call(thing, "setA", "five");
    assertEquals(Json.parse("{\"a\":\"five\"}"), BINDER.write(thing));
    assertEquals(List.of(), problems(thing));
  }
}
