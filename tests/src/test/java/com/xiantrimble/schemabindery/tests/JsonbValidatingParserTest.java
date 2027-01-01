package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.jsonb.ValidatingParser;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
import jakarta.json.JsonValue;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbException;
import jakarta.json.spi.JsonProvider;
import jakarta.json.stream.JsonParser;
import jakarta.json.stream.JsonParser.Event;
import jakarta.json.stream.JsonParsingException;
import java.io.StringReader;
import java.util.List;
import java.util.Map;
import org.apache.johnzon.jsonb.JohnzonJsonb;
import org.eclipse.yasson.YassonJsonb;
import org.junit.jupiter.api.Test;

/** The parser that checks, between the one of a JSON-P implementation and JSON-B or a loop. */
class JsonbValidatingParserTest {
  private static final String ORDER = FrameworkTests.ORDER;
  private static final Class<?> ORDER_TYPE;
  private static final List<JsonProvider> PROVIDERS =
      List.of(
          new org.eclipse.parsson.JsonProviderImpl(),
          new org.apache.johnzon.core.JsonProviderImpl());

  static {
    Generator generator = new Generator(Options.of("shop").withJsonb(true));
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
  public static class Plain {
    public String id;
    public List<Line> lines;

    public static class Line {
      public String sku;
      public int quantity;
      public double price;
    }
  }

  /** How each implementation of JSON-B reads from a parser. The standard has no way for it. */
  private interface FromParser {
    Plain read(JsonParser parser);
  }

  private static final Jsonb YASSON = Framework.yasson(Binder.create());
  private static final Jsonb JOHNZON = Framework.johnzon(Binder.create());
  private static final Map<JsonProvider, FromParser> READERS =
      Map.of(
          PROVIDERS.get(0), parser -> ((YassonJsonb) YASSON).fromJson(parser, Plain.class),
          PROVIDERS.get(1), parser -> ((JohnzonJsonb) JOHNZON).fromJson(parser, Plain.class));

  private static ValidatingParser parser(
      JsonProvider provider, String json, OnViolation onViolation) {
    return new ValidatingParser(
        provider.createParser(new StringReader(json)), ORDER_TYPE, onViolation);
  }

  private static ValidatingParser parser(JsonProvider provider, String schema, String json) {
    SchemaStore store = new SchemaStore(Draft.DRAFT_2020_12);
    SchemaStore.Location root = store.add("s.json", Json.parse(schema)).location();
    return new ValidatingParser(
        provider.createParser(new StringReader(json)),
        new Validator(store),
        root,
        OnViolation.REPORT);
  }

  private static List<String> places(List<Violation> violations) {
    return violations.stream().map(Violation::at).toList();
  }

  @Test
  void anOwnClassIsReadAndChecked() {
    READERS.forEach(
        (provider, reader) -> {
          try (ValidatingParser parser = parser(provider, ORDER, OnViolation.FAIL_FAST)) {
            Plain plain = reader.read(parser);
            assertEquals("ABC-1", plain.id);
            assertEquals(3, plain.lines.get(0).quantity);
            assertEquals(0.1, plain.lines.get(0).price);
            assertEquals(List.of(), parser.violations());
          }
          List<String> all = List.of("/lines/0/quantity", "/lines/1/colour", "/payment");
          try (ValidatingParser parser = parser(provider, BROKEN, OnViolation.REPORT)) {
            assertEquals(2, reader.read(parser).lines.size());
            assertEquals(all, places(parser.violations()));
          }
          try (ValidatingParser parser = parser(provider, BROKEN, OnViolation.FAIL_FAST)) {
            Exception e = assertThrows(RuntimeException.class, () -> reader.read(parser));
            assertEquals(all.subList(0, 1), places(Framework.violations(e)));
            // Johnzon too, though it builds its objects from a tree.
            assertEquals(2, parser.getLocation().getLineNumber());
          }
          try (ValidatingParser parser = parser(provider, BROKEN, OnViolation.FAIL_AT_END)) {
            Exception e = assertThrows(RuntimeException.class, () -> reader.read(parser));
            assertEquals(all, places(Framework.violations(e)));
          }
        });
  }

  @Test
  void aLoopOverTheEventsFailsWhereTheRuleIsBroken() {
    for (JsonProvider provider : PROVIDERS) {
      try (ValidatingParser parser = parser(provider, BROKEN, OnViolation.FAIL_FAST)) {
        JsonParsingException e =
            assertThrows(
                JsonParsingException.class,
                () -> {
                  while (parser.hasNext()) {
                    parser.next();
                  }
                });
        assertEquals(2, e.getLocation().getLineNumber());
        assertTrue(
            e.getMessage().startsWith("/lines/0/quantity must be more than or equal to 1"),
            e.getMessage());
        // The rest of it goes through.
        Event last = null;
        while (parser.hasNext()) {
          last = parser.next();
        }
        assertEquals(Event.END_OBJECT, last);
      }
    }
  }

  /** Each way to move on is a way past the check, unless it goes through it. */
  @Test
  void everyWayToMoveOnIsChecked() {
    String schema =
        """
        {"additionalProperties":{"maximum":1,"maxLength":1,"not":{"enum":[false,null]},
                                 "maxItems":0,"properties":{"p":false}}}""";
    String json =
        """
        {"a":2,"b":"xy","c":false,"d":null,"e":{"p":[{}]},"f":[1,[2]],"g":{"p":1},"h":[3,{"p":4}],
         "i":{"q":{"p":5},"p":6},"j":[7],"k":1}""";
    for (JsonProvider provider : PROVIDERS) {
      try (ValidatingParser parser = parser(provider, schema, json)) {
        parser.skipObject();
        assertNull(parser.currentEvent());
        assertEquals(Event.START_OBJECT, parser.next());
        assertEquals(Event.START_OBJECT, parser.currentEvent());
        parser.skipArray();
        assertEquals(Event.KEY_NAME, parser.next());
        assertEquals("a", parser.getString());
        parser.next();
        assertTrue(parser.isIntegralNumber());
        assertEquals(2, parser.getInt());
        assertEquals(2L, parser.getLong());
        parser.next();
        parser.next();
        assertEquals("xy", parser.getString());
        for (int i = 0; i < 2; i++) {
          parser.next();
          parser.next();
        }
        assertEquals(JsonValue.NULL, parser.getValue());
        parser.next();
        parser.next();
        assertThrows(IllegalStateException.class, parser::getArray);
        assertEquals("{\"p\":[{}]}", parser.getObject().toString());
        parser.next();
        parser.next();
        assertEquals("[1,[2]]", parser.getValue().toString());
        parser.next();
        parser.next();
        assertEquals(List.of("p"), parser.getObjectStream().map(Map.Entry::getKey).toList());
        parser.next();
        parser.next();
        assertEquals(2, parser.getArrayStream().count());
        parser.next();
        parser.next();
        parser.next();
        parser.skipObject();
        assertEquals(Event.END_OBJECT, parser.currentEvent());
        parser.next();
        parser.next();
        parser.skipArray();
        assertEquals(Event.END_ARRAY, parser.currentEvent());
        parser.next();
        parser.next();
        assertEquals(Event.END_OBJECT, parser.next());
        assertFalse(parser.hasNext());
        assertEquals(
            List.of("/a", "/b", "/c", "/d", "/e/p", "/f", "/g/p", "/h", "/i/p", "/j"),
            places(parser.violations()));
      }
      try (ValidatingParser parser = parser(provider, schema, json)) {
        assertEquals(1, parser.getValueStream().count());
        assertEquals(10, parser.violations().size());
      }
    }
  }

  @Test
  void aKeyThatIsThereTwiceIsRefused() {
    for (JsonProvider provider : PROVIDERS) {
      for (OnViolation each : OnViolation.values()) {
        try (ValidatingParser parser = parser(provider, "{\"x\":{\"y\":1,\"y\":2}}", each)) {
          parser.next();
          JsonParsingException e =
              assertThrows(JsonParsingException.class, parser::getObject);
          assertTrue(e.getMessage().startsWith("The key \"y\" is there twice"), e.getMessage());
        }
      }
    }
  }

  /** In the middle of something else, it checks the values there and leaves the rest alone. */
  @Test
  void itCanStartInTheMiddle() {
    String json = "{\"a\":[" + ORDER + ",{\"id\":7}],\"b\":{\"id\":8}}";
    for (JsonProvider provider : PROVIDERS) {
      JsonParser plain = provider.createParser(new StringReader(json));
      for (int i = 0; i < 4; i++) {
        plain.next();
      }
      ValidatingParser parser = new ValidatingParser(plain, ORDER_TYPE, OnViolation.REPORT);
      assertEquals(Event.START_OBJECT, parser.currentEvent());
      parser.getObject();
      assertEquals(List.of(), parser.violations());
      parser.next();
      parser.skipObject();
      assertEquals(List.of("/id", ""), places(parser.violations()));
      while (parser.hasNext()) {
        parser.next();
      }
      assertEquals(2, parser.violations().size());
    }
  }

  @Test
  void numbersOutOfRangeAreRefused() {
    for (JsonProvider provider : PROVIDERS) {
      ValidatingParser parser =
          parser(provider, "{\"maximum\":1}", "1e99999999");
      JsonParsingException e = assertThrows(JsonParsingException.class, parser::next);
      assertTrue(e.getMessage().endsWith("isn't a number that can be read"), e.getMessage());
    }
  }

  /** Whoever gets the exception finds the list, and JSON-B's own kind of exception. */
  @Test
  void generatedClassesAreCheckedWhileTheyAreRead() {
    for (OnViolation each : List.of(OnViolation.FAIL_FAST, OnViolation.FAIL_AT_END)) {
      for (Jsonb jsonb :
          List.of(
              Framework.yasson(Binder.create(), each), Framework.johnzon(Binder.create(), each))) {
        assertEquals(YASSON.fromJson(ORDER, ORDER_TYPE), jsonb.fromJson(ORDER, ORDER_TYPE));
        JsonbException e =
            assertThrows(JsonbException.class, () -> jsonb.fromJson(BROKEN, ORDER_TYPE));
        assertEquals(each == OnViolation.FAIL_FAST ? 1 : 3, Framework.violations(e).size());
        assertNull(jsonb.fromJson("null", ORDER_TYPE));
      }
    }
  }
}
