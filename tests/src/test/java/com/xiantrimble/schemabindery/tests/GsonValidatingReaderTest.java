package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSyntaxException;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.MalformedJsonException;
import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.gson.SchemaAdapterFactory;
import com.xiantrimble.schemabindery.gson.ValidatingReader;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Gson's reader with the check in it, and the adapter that checks what it reads. */
class GsonValidatingReaderTest {
  private static final String ORDER = FrameworkTests.ORDER;
  private static final Gson GSON = new Gson();
  private static final Class<?> ORDER_TYPE;

  static {
    Generator generator = new Generator(Options.of("shop"));
    Samples.shop().forEach(generator::add);
    ORDER_TYPE = Compiled.compile(generator.generate()).type("shop.OrderSchema$Order");
  }

  private static final String BROKEN =
      """
      {"id":"ABC-1",
       "lines":[{"sku":"apple","quantity":0},
                {"sku":"pear","quantity":2,"colour":"green"}],
       "payment":{"kind":"card","last4":"12"}}""";

  /** An application's own class for the same JSON. */
  static class Plain {
    String id;
    List<Line> lines;
    Map<String, Object> payment;

    static class Line {
      String sku;
      int quantity;
      double price;
    }
  }

  private static ValidatingReader reader(String json, OnViolation onViolation) {
    return new ValidatingReader(new StringReader(json), ORDER_TYPE, onViolation);
  }

  private static ValidatingReader reader(String schema, String json) {
    SchemaStore store = new SchemaStore(Draft.DRAFT_2020_12);
    SchemaStore.Location root = store.add("s.json", Json.parse(schema)).location();
    return new ValidatingReader(
        new StringReader(json), new Validator(store), root, OnViolation.REPORT);
  }

  private static List<String> places(List<Violation> violations) {
    return violations.stream().map(Violation::at).toList();
  }

  @Test
  void aReaderGetsWhatItGetsWithoutTheCheck() {
    ValidatingReader reader = reader(ORDER, OnViolation.FAIL_FAST);
    assertEquals(
        GSON.fromJson(ORDER, JsonElement.class), GSON.<JsonElement>fromJson(reader, JsonElement.class));
    assertEquals(List.of(), reader.violations());

    Plain plain = GSON.fromJson(reader(ORDER, OnViolation.FAIL_FAST), Plain.class);
    assertEquals("ABC-1", plain.id);
    assertEquals(3, plain.lines.get(0).quantity);
    assertEquals(0.1, plain.lines.get(0).price);
    assertEquals(Map.of("kind", "card", "last4", "1234", "amount", 100.0), plain.payment);
  }

  @Test
  void failingFastStopsAtTheFirstBrokenRule() throws Exception {
    ValidatingReader reader = reader(BROKEN, OnViolation.FAIL_FAST);
    JsonParseException e =
        assertThrows(JsonParseException.class, () -> GSON.fromJson(reader, Plain.class));
    assertEquals(List.of("/lines/0/quantity"), places(Framework.violations(e)));
    assertTrue(
        e.getMessage().startsWith("/lines/0/quantity must be more than or equal to 1"),
        e.getMessage());
    assertTrue(e.getMessage().endsWith("; at path $.lines[0].quantity"), e.getMessage());
    assertEquals(JsonToken.END_OBJECT, reader.peek());
  }

  @Test
  void failingAtTheEndHasThemAll() throws Exception {
    ValidatingReader reader = reader(BROKEN, OnViolation.FAIL_AT_END);
    JsonParseException e =
        assertThrows(JsonParseException.class, () -> GSON.fromJson(reader, Plain.class));
    assertEquals(
        List.of("/lines/0/quantity", "/lines/1/colour", "/payment"),
        places(Framework.violations(e)));
    assertEquals(JsonToken.END_DOCUMENT, reader.peek());
  }

  @Test
  void reportingNeverFails() {
    ValidatingReader reader = reader(BROKEN, OnViolation.REPORT);
    Plain plain = GSON.fromJson(reader, Plain.class);
    assertEquals(2, plain.lines.size());
    assertEquals(
        List.of("/lines/0/quantity", "/lines/1/colour", "/payment"), places(reader.violations()));
  }

  /** The class can refuse a value before the end. What was found until then is there to ask for. */
  @Test
  void theReaderMayFailFirst() {
    ValidatingReader reader =
        reader(
            "{\"id\":7,\"lines\":[{\"sku\":\"a\",\"quantity\":\"many\"}]}", OnViolation.FAIL_AT_END);
    assertThrows(JsonSyntaxException.class, () -> GSON.fromJson(reader, Plain.class));
    assertEquals(List.of("/id", "/lines/0/quantity"), places(reader.violations()));
  }

  /** As in a log with one value on each line, where one broken line doesn't spoil the others. */
  @Test
  void severalValuesAreCheckedOneByOne() throws Exception {
    Gson checking =
        new GsonBuilder()
            .registerTypeAdapterFactory(new SchemaAdapterFactory(OnViolation.FAIL_AT_END))
            .create();
    String lines = String.join("\n", ORDER, BROKEN, "{\"id\":\"ABC-2\"}", "7", "[[1]]", ORDER);
    JsonReader plain = new JsonReader(new StringReader(lines));
    ValidatingReader reader = reader(lines, OnViolation.FAIL_AT_END);
    for (JsonReader each : List.of(plain, reader)) {
      each.setStrictness(Strictness.LENIENT);
      List<Integer> broken = new ArrayList<>();
      while (each.peek() != JsonToken.END_DOCUMENT) {
        try {
          if (each == plain) {
            checking.fromJson(each, ORDER_TYPE);
          } else {
            GSON.fromJson(each, JsonElement.class);
          }
          broken.add(0);
        } catch (JsonParseException e) {
          broken.add(Framework.violations(e).size());
        }
      }
      assertEquals(List.of(0, 3, 1, 1, 1, 0), broken);
    }
  }

  @Test
  void aKeyThatIsThereTwiceIsRefused() {
    for (OnViolation each : OnViolation.values()) {
      JsonParseException e =
          assertThrows(
              JsonParseException.class,
              () -> GSON.fromJson(reader("{\"x\":{\"y\":1,\"y\":2}}", each), Plain.class));
      assertTrue(e.getMessage().startsWith("The key \"y\" is there twice"), e.getMessage());
    }
  }

  /** Each way to move on is a way past the check, unless it goes through it. */
  @Test
  void everyWayToMoveOnIsChecked() throws Exception {
    ValidatingReader reader =
        reader(
            """
            {"additionalProperties":{"maximum":1,"maxLength":1,"not":{"enum":[false,null]},
                                     "maxItems":0,"properties":{"p":false}},
             "propertyNames":{"pattern":"^.$"}}""",
            """
            {"a":2,"b":2,"c":2.5,"d":"xy","e":false,"f":null,"g":{"p":[{}]},"h":[1,[2]],"i":3,"long":1}""");
    reader.beginObject();
    assertEquals("a", reader.nextName());
    assertEquals(2, reader.nextInt());
    assertEquals("b", reader.nextName());
    assertEquals(2L, reader.nextLong());
    assertEquals("c", reader.nextName());
    assertEquals(2.5, reader.nextDouble());
    assertEquals("d", reader.nextName());
    assertEquals("xy", reader.nextString());
    assertEquals("e", reader.nextName());
    assertFalse(reader.nextBoolean());
    assertEquals("f", reader.nextName());
    reader.nextNull();
    for (int i = 0; i < 3; i++) {
      reader.nextName();
      reader.skipValue();
    }
    assertTrue(reader.hasNext());
    reader.skipValue();
    reader.skipValue();
    assertFalse(reader.hasNext());
    reader.endObject();
    assertEquals(
        List.of("/a", "/b", "/c", "/d", "/e", "/f", "/g/p", "/h", "/i", ""),
        places(reader.violations()));
  }

  /** Gson reads the keys of a map as values. To the check they are still names. */
  @Test
  void theKeysOfAMapAreNames() {
    String schema =
        """
        {"propertyNames":{"maxLength":1},
         "additionalProperties":{"additionalProperties":{"type":"number"}}}""";
    ValidatingReader reader = reader(schema, "{\"1\":{\"5\":true},\"12\":{\"6\":1}}");
    var type =
        new com.google.gson.reflect.TypeToken<Map<Integer, Map<Long, Object>>>() {}.getType();
    assertEquals(
        Map.of(1, Map.of(5L, true), 12, Map.of(6L, 1.0)), GSON.fromJson(reader, type));
    assertEquals(List.of("/1/5", ""), places(reader.violations()));
  }

  /** A number that one method refuses can still be read by another, and counts once. */
  @Test
  void aNumberThatDoesNotFitStaysThere() throws Exception {
    ValidatingReader reader = reader("{\"items\":{\"maximum\":1}}", "[2.5,\"x\",1e400,3]");
    reader.beginArray();
    assertThrows(NumberFormatException.class, reader::nextInt);
    assertEquals(JsonToken.NUMBER, reader.peek());
    assertTrue(reader.hasNext());
    assertThrows(NumberFormatException.class, reader::nextLong);
    assertThrows(IllegalStateException.class, reader::endArray);
    assertThrows(IllegalStateException.class, reader::nextBoolean);
    assertEquals(2.5, reader.nextDouble());
    assertThrows(NumberFormatException.class, reader::nextDouble);
    assertEquals("x", reader.nextString());
    assertThrows(MalformedJsonException.class, reader::nextDouble);
    assertEquals("1e400", reader.nextString());
    assertEquals(3, reader.nextInt());
    assertThrows(IllegalStateException.class, reader::nextInt);
    reader.endArray();
    assertEquals(List.of("/0", "/2", "/3"), places(reader.violations()));
  }

  @Test
  void whatIsNotJsonIsRefused() {
    JsonParseException nan =
        assertThrows(
            JsonParseException.class,
            () ->
                GSON.fromJson(
                    reader("{\"lines\":[{\"price\":1e99999999999}]}", OnViolation.REPORT),
                    JsonElement.class));
    assertTrue(
        nan.getMessage().startsWith("1e99999999999 isn't a number that JSON has"),
        nan.getMessage());
    ValidatingReader half = reader("{\"id\":7", OnViolation.FAIL_AT_END);
    assertThrows(JsonSyntaxException.class, () -> GSON.fromJson(half, JsonElement.class));
    assertEquals(List.of("/id"), places(half.violations()));
  }

  /** The adapter reads from any reader, such as one for JSON that is in memory. */
  @Test
  void generatedClassesAreCheckedInATreeToo() {
    for (OnViolation each : List.of(OnViolation.FAIL_FAST, OnViolation.FAIL_AT_END)) {
      Gson checking =
          new GsonBuilder().registerTypeAdapterFactory(new SchemaAdapterFactory(each)).create();
      JsonElement order = GSON.fromJson(ORDER, JsonElement.class);
      assertEquals(checking.fromJson(ORDER, ORDER_TYPE), checking.fromJson(order, ORDER_TYPE));
      JsonElement broken = GSON.fromJson(BROKEN, JsonElement.class);
      JsonParseException e =
          assertThrows(JsonParseException.class, () -> checking.fromJson(broken, ORDER_TYPE));
      assertEquals(each == OnViolation.FAIL_FAST ? 1 : 3, Framework.violations(e).size());
      assertNull(checking.fromJson("null", ORDER_TYPE));
    }
  }
}
