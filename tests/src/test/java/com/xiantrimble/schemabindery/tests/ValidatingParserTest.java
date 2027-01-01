package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.jackson3.SchemaModule;
import com.xiantrimble.schemabindery.jackson3.ValidatingParser;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.core.io.SerializedString;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MappingIterator;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.util.TokenBuffer;

/** The parser that checks, between Jackson's own and whatever reads from it. */
class ValidatingParserTest {
  private static final String ORDER = FrameworkTests.ORDER;
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final Class<?> ORDER_TYPE;
  private static final Class<?> SHELF;

  static {
    Generator generator = new Generator(Options.of("shop"));
    Samples.shop().forEach(generator::add);
    List<GeneratedFile> files = new ArrayList<>(generator.generate());
    files.add(
        new GeneratedFile(
            "app/Shelf.java",
            """
            package app;
            import java.util.*;
            import shop.OrderSchema.Order;
            public class Shelf {
              public String name;
              public Order first;
              public List<Order> orders;
              public Map<String, Order.Status> byName;
            }
            """));
    Compiled classes = Compiled.compile(files);
    ORDER_TYPE = classes.type("shop.OrderSchema$Order");
    SHELF = classes.type("app.Shelf");
  }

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

  private static final JsonMapper LOOSE =
      JsonMapper.builder()
          .disable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .build();

  private static ValidatingParser parser(String json, OnViolation onViolation) {
    return new ValidatingParser(MAPPER.createParser(json), ORDER_TYPE, onViolation);
  }

  private static List<String> places(List<Violation> violations) {
    return violations.stream().map(Violation::at).toList();
  }

  private static List<Violation> cause(Throwable e) {
    return assertInstanceOf(SchemaViolationException.class, e.getCause()).violations();
  }

  private static JsonMapper mapper(OnViolation onViolation) {
    return JsonMapper.builder().addModule(new SchemaModule(onViolation)).build();
  }

  @Test
  void aReaderGetsWhatItGetsWithoutTheCheck() throws Exception {
    try (ValidatingParser parser = parser(ORDER, OnViolation.FAIL_FAST)) {
      JsonNode read = MAPPER.readTree(parser);
      assertEquals(MAPPER.readTree(ORDER), read);
      // Not a BigDecimal, which a question for one would have left behind in the parser.
      assertTrue(read.get("position").get(0).isDouble());
      assertTrue(read.get("customer").get("since").isInt());
      assertEquals(List.of(), parser.violations());
    }
    try (ValidatingParser parser = parser(ORDER, OnViolation.FAIL_FAST)) {
      Plain plain = LOOSE.readValue(parser, Plain.class);
      assertEquals("ABC-1", plain.id);
      assertEquals(3, plain.lines.get(0).quantity);
      assertEquals(0.1, plain.lines.get(0).price);
    }
  }

  private static final String BROKEN =
      """
      {"id":"ABC-1",
       "lines":[{"sku":"apple","quantity":0},
                {"sku":"pear","quantity":2,"colour":"green"}],
       "payment":{"kind":"card","last4":"12"}}""";

  @Test
  void failingFastStopsAtTheFirstBrokenRule() {
    try (ValidatingParser parser = parser(BROKEN, OnViolation.FAIL_FAST)) {
      StreamReadException e =
          assertThrows(StreamReadException.class, () -> LOOSE.readValue(parser, Plain.class));
      assertEquals(List.of("/lines/0/quantity"), places(cause(e)));
      assertEquals(2, e.getLocation().getLineNr());
      assertTrue(
          e.getMessage().startsWith("/lines/0/quantity must be more than or equal to 1"),
          e.getMessage());
      // The broken value is out of reach, and nothing after it was read.
      assertNull(parser.currentToken());
      assertEquals(JsonToken.END_OBJECT, parser.nextToken());
    }
  }

  @Test
  void failingAtTheEndHasThemAll() {
    List<Object> seen = new ArrayList<>();
    try (ValidatingParser parser = parser(BROKEN, OnViolation.FAIL_AT_END)) {
      StreamReadException e =
          assertThrows(
              StreamReadException.class,
              () -> {
                while (parser.nextToken() != null) {
                  seen.add(parser.currentToken());
                }
              });
      assertEquals(
          List.of("/lines/0/quantity", "/lines/1/colour", "/payment"), places(cause(e)));
      assertEquals(4, e.getLocation().getLineNr());
    }
    // Everything went through but the last token.
    try (JsonParser plain = MAPPER.createParser(BROKEN)) {
      for (Object token : seen) {
        assertEquals(token, plain.nextToken());
      }
      assertEquals(JsonToken.END_OBJECT, plain.nextToken());
      assertNull(plain.nextToken());
    }
  }

  @Test
  void reportingNeverFails() {
    try (ValidatingParser parser = parser(BROKEN, OnViolation.REPORT)) {
      Plain plain = LOOSE.readValue(parser, Plain.class);
      assertEquals(2, plain.lines.size());
      assertEquals(
          List.of("/lines/0/quantity", "/lines/1/colour", "/payment"),
          places(parser.violations()));
    }
  }

  /** The class can refuse a value before the end. What was found until then is there to ask for. */
  @Test
  void theReaderMayFailFirst() {
    String json = "{\"id\":7,\"lines\":[{\"sku\":\"a\",\"quantity\":\"many\"}]}";
    try (ValidatingParser parser = parser(json, OnViolation.FAIL_AT_END)) {
      assertThrows(MismatchedInputException.class, () -> LOOSE.readValue(parser, Plain.class));
      assertEquals(List.of("/id", "/lines/0/quantity"), places(parser.violations()));
    }
    try (ValidatingParser parser = parser(json, OnViolation.FAIL_FAST)) {
      JacksonException e =
          assertThrows(JacksonException.class, () -> LOOSE.readValue(parser, Plain.class));
      assertEquals(List.of("/id"), places(cause(e)));
    }
  }

  @Test
  void generatedClassesAreCheckedWhereverTheyAre() throws Exception {
    String shelf =
        "{\"name\":\"top\",\"first\":" + ORDER + ",\"orders\":[" + ORDER + "," + BROKEN + "]}";
    for (OnViolation each : List.of(OnViolation.FAIL_FAST, OnViolation.FAIL_AT_END)) {
      assertEquals(
          mapper(OnViolation.REPORT).readValue(ORDER, ORDER_TYPE),
          mapper(each).readValue(ORDER, ORDER_TYPE));
      assertEquals(
          mapper(OnViolation.REPORT).readValue(ORDER, ORDER_TYPE),
          SHELF
              .getField("first")
              .get(mapper(each).readValue(shelf.replace(BROKEN, ORDER), SHELF)));
      JacksonException e =
          assertThrows(JacksonException.class, () -> mapper(each).readValue(shelf, SHELF));
      // The place is from the start of the order. The path to the order is Jackson's to give.
      List<String> all = List.of("/lines/0/quantity", "/lines/1/colour", "/payment");
      assertEquals(each == OnViolation.FAIL_FAST ? all.subList(0, 1) : all, places(cause(e)));
      String path = e.getPathReference();
      assertTrue(path.endsWith("[\"orders\"]->java.util.ArrayList[1]"), path);
      // An enum is a value by itself.
      JacksonException status =
          assertThrows(
              JacksonException.class,
              () -> mapper(each).readValue("{\"byName\":{\"a\":\"new\",\"b\":\"lost\"}}", SHELF));
      assertEquals(List.of(""), places(cause(status)));
    }
    // Left to report, the objects are read, and give the list themselves.
    Object read = mapper(OnViolation.REPORT).readValue(shelf, SHELF);
    assertEquals(2, ((List<?>) SHELF.getField("orders").get(read)).size());
  }

  @Test
  void aKeyThatIsThereTwiceIsRefused() {
    for (OnViolation each : OnViolation.values()) {
      try (ValidatingParser parser = parser("{\"x\":{\"y\":1,\"y\":2}}", each)) {
        StreamReadException e =
            assertThrows(StreamReadException.class, () -> MAPPER.readTree(parser));
        assertTrue(e.getMessage().startsWith("The key \"y\" is there twice"), e.getMessage());
      }
    }
  }

  /** As in a log with one value on each line, where one broken line doesn't spoil the others. */
  @Test
  void severalValuesAreCheckedOneByOne() {
    String lines =
        String.join(
            "\n", ORDER, BROKEN, "{\"id\":\"ABC-2\"}", ORDER, "7", "[[1],{\"a\":2}]", ORDER);
    for (OnViolation each : OnViolation.values()) {
      List<String> results = new ArrayList<>();
      ValidatingParser parser = parser(lines, each);
      try (MappingIterator<JsonNode> values =
          MAPPER.readerFor(JsonNode.class).readValues(parser)) {
        while (true) {
          try {
            if (!values.hasNextValue()) {
              break;
            }
            values.nextValue();
            results.add("read, " + parser.violations().size());
          } catch (StreamReadException e) {
            results.add("refused, " + cause(e).size());
          }
        }
      }
      assertEquals(
          switch (each) {
            case REPORT -> 
                List.of(
                    "read, 0", "read, 3", "read, 1", "read, 0", "read, 1", "read, 1", "read, 0");
            case FAIL_AT_END ->
                List.of(
                    "read, 0", "refused, 3", "refused, 1", "read, 0", "refused, 1", "refused, 1",
                    "read, 0");
            case FAIL_FAST ->
                List.of(
                    "read, 0", "refused, 1", "refused, 1", "read, 0", "refused, 1", "refused, 1",
                    "read, 0");
          },
          results);
    }
  }

  /** In the middle of something else, it checks the value it is at and leaves the rest alone. */
  @Test
  void itCanStartInTheMiddle() {
    try (JsonParser plain = MAPPER.createParser("{\"a\":[" + ORDER + "],\"b\":7}")) {
      for (int i = 0; i < 4; i++) {
        plain.nextToken();
      }
      assertEquals(JsonToken.START_OBJECT, plain.currentToken());
      ValidatingParser parser = new ValidatingParser(plain, ORDER_TYPE, OnViolation.FAIL_FAST);
      assertSame(parser, parser.skipChildren());
      assertEquals(JsonToken.END_OBJECT, parser.currentToken());
      assertEquals(JsonToken.END_ARRAY, parser.nextToken());
      assertEquals("b", parser.nextName());
      assertEquals(7, parser.nextIntValue(0));
      assertEquals(JsonToken.END_OBJECT, parser.nextToken());
      assertNull(parser.nextToken());
    }
    // At the end of one value, it is the next that gets checked.
    try (JsonParser plain = MAPPER.createParser("[{},{\"id\":7}]")) {
      while (plain.nextToken() != JsonToken.END_OBJECT) {
        // On to the end of the first.
      }
      ValidatingParser parser = new ValidatingParser(plain, ORDER_TYPE, OnViolation.FAIL_FAST);
      assertEquals(JsonToken.START_OBJECT, parser.nextToken());
      assertEquals("id", parser.nextName());
      assertThrows(StreamReadException.class, parser::nextToken);
    }
    JsonParser scalar = MAPPER.createParser("7");
    scalar.nextToken();
    assertThrows(
        StreamReadException.class,
        () -> new ValidatingParser(scalar, ORDER_TYPE, OnViolation.FAIL_FAST));
  }

  /** Each way to move on is a way past the check, unless it goes through it. */
  @Test
  void everyWayToMoveOnIsChecked() {
    SchemaStore store = new SchemaStore(Draft.DRAFT_2020_12);
    SchemaStore.Location schema =
        store
            .add(
                "s.json",
                Json.parse(
                    """
                    {"properties":{"i":{"maximum":1},"l":{"maximum":1},"b":{"const":true},
                      "s":{"maxLength":1},"v":{"maximum":1},"o":{"properties":{"p":{"maximum":1}}}},
                     "propertyNames":{"maxLength":1}}"""))
            .location();
    Validator validator = new Validator(store);
    String json =
        "{\"i\":2,\"l\":2,\"b\":false,\"s\":\"ab\",\"v\":2,\"o\":{\"p\":2},\"long\":1,\"name\":1}";
    try (ValidatingParser parser =
        new ValidatingParser(
            MAPPER.createParser(json), validator, schema, OnViolation.REPORT)) {
      assertEquals(JsonToken.START_OBJECT, parser.nextValue());
      assertEquals("i", parser.nextName());
      assertEquals(2, parser.nextIntValue(0));
      assertTrue(parser.nextName(new SerializedString("l")));
      assertEquals(2L, parser.nextLongValue(0));
      assertEquals("b", parser.nextName());
      assertFalse(parser.nextBooleanValue());
      assertEquals("s", parser.nextName());
      assertEquals("ab", parser.nextStringValue());
      assertEquals(JsonToken.VALUE_NUMBER_INT, parser.nextValue());
      assertEquals("v", parser.currentName());
      assertEquals(JsonToken.START_OBJECT, parser.nextValue());
      parser.skipChildren();
      assertFalse(parser.nextName(new SerializedString("other")));
      parser.nextToken();
      parser.nextValue();
      assertNull(parser.nextName());
      assertEquals(
          List.of("/i", "/l", "/b", "/s", "/v", "/o/p", "", ""), places(parser.violations()));
    }
  }

  /** Jackson buffers tokens now and then, such as to look for a type's name first. */
  @Test
  void tokensFromABufferAreCheckedToo() {
    TokenBuffer buffer = TokenBuffer.forGeneration();
    try (JsonParser plain = MAPPER.createParser(BROKEN)) {
      plain.nextToken();
      buffer.copyCurrentStructure(plain);
    }
    try (ValidatingParser parser =
        new ValidatingParser(
            buffer.asParser(ObjectReadContext.empty()), ORDER_TYPE, OnViolation.REPORT)) {
      assertEquals(MAPPER.readTree(BROKEN), MAPPER.readTree(parser));
      assertEquals(3, parser.violations().size());
    }
    try (ValidatingParser parser =
        new ValidatingParser(
            MAPPER.treeAsTokens(MAPPER.readTree(BROKEN)), ORDER_TYPE, OnViolation.REPORT)) {
      assertEquals(MAPPER.readTree(BROKEN), MAPPER.readTree(parser));
      assertEquals(3, parser.violations().size());
    }
  }

  @Test
  void whatIsNotJsonIsRefused() {
    JsonMapper lax =
        JsonMapper.builder()
            .enable(tools.jackson.core.json.JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS)
            .build();
    String json = "{\"lines\":[{\"price\":NaN}]}";
    try (ValidatingParser parser =
        new ValidatingParser(lax.createParser(json), ORDER_TYPE, OnViolation.REPORT)) {
      StreamReadException e = assertThrows(StreamReadException.class, () -> lax.readTree(parser));
      assertTrue(e.getMessage().startsWith("NaN isn't a number in JSON"), e.getMessage());
    }
    try (ValidatingParser parser =
        parser("{\"lines\":[{\"price\":1e99999999999}]}", OnViolation.REPORT)) {
      StreamReadException e =
          assertThrows(StreamReadException.class, () -> MAPPER.readTree(parser));
      assertTrue(e.getMessage().startsWith("The number 1e99999999999 is out of range"));
    }
    // And JSON that isn't whole is the parser's own error.
    try (ValidatingParser parser = parser("{\"id\":7", OnViolation.FAIL_AT_END)) {
      assertThrows(StreamReadException.class, () -> MAPPER.readTree(parser));
      assertEquals(List.of("/id"), places(parser.violations()));
    }
  }

  private static List<Violation> tokens(String schema, String json, OnViolation onViolation) {
    SchemaStore store = new SchemaStore(Draft.DRAFT_2020_12);
    SchemaStore.Location root = store.add("s.json", Json.parse(schema)).location();
    Validator validator = new Validator(store);
    try (ValidatingParser parser =
        new ValidatingParser(MAPPER.createParser(json), validator, root, onViolation)) {
      while (parser.nextToken() != null) {
        // Only the check matters.
      }
      return parser.violations();
    }
  }

  /** The second match settles a oneOf. What a third one looks at counts for nothing. */
  @Test
  void aThirdMatchingOptionMakesNoDifference() {
    String schema =
        """
        {"oneOf":[{"properties":{"a":true}},{"properties":{"b":true}},{"properties":{"c":true}}],
         "unevaluatedProperties":false}""";
    assertEquals(
        List.of("", "/c"), places(tokens(schema, "{\"a\":1,\"b\":1,\"c\":1}", OnViolation.REPORT)));
  }

  /** Two ways lead to the same schema at each level, in a branch that isn't certain to count. */
  @Test
  void problemsThatSeveralSchemasShareAreNotCopied() {
    String schema =
        """
        {"if":{"required":["%s"]},"then":{"$ref":"#/$defs/n"},"$defs":{
          "n":{"allOf":[{"$ref":"#/$defs/base"}],
               "properties":{"c":{"$ref":"#/$defs/n"},"v":{"type":"number"}}},
          "base":{"properties":{"c":{"$ref":"#/$defs/n"}}}}}""";
    String json = "{\"c\":".repeat(100) + "{\"v\":\"x\"}" + "}".repeat(100);
    assertEquals(List.of(), tokens(schema.formatted("q"), json, OnViolation.REPORT));
    assertEquals(
        List.of("/c".repeat(100) + "/v"),
        places(tokens(schema.formatted("c"), json, OnViolation.REPORT)));
  }

  /** What leads in circles only in a case that isn't there does no harm. */
  @Test
  void onlyAnAnswerThatIsNeededCanGoRoundInCircles() {
    for (OnViolation each : OnViolation.values()) {
      String ifThen = "{\"if\":{\"required\":[\"a\"]},\"then\":{\"$ref\":\"#\"}}";
      assertEquals(List.of(), tokens(ifThen, "{}", each));
      assertEquals(
          List.of(), tokens("{\"dependentSchemas\":{\"a\":{\"$ref\":\"#\"}}}", "{\"b\":1}", each));
      assertEquals(
          List.of(), tokens("{\"anyOf\":[{\"type\":\"object\"},{\"$ref\":\"#\"}]}", "{}", each));
      StreamReadException e =
          assertThrows(StreamReadException.class, () -> tokens(ifThen, "{\"a\":1}", each));
      assertTrue(e.getMessage().contains("goes round in circles"), e.getMessage());
    }
  }

  /** A schema whose options are told apart late, each with the same schema inside. */
  @Test
  void optionsInsideOptionsTakeNoLonger() {
    StringBuilder options = new StringBuilder("{\"type\":\"number\"}");
    for (int i = 0; i < 5; i++) {
      options.append(
          """
          ,{"type":"object","required":["op"],"properties":{"op":{"const":"%d"},
            "left":{"$ref":"#/$defs/sum"},"right":{"$ref":"#/$defs/sum"}}}"""
              .formatted(i));
    }
    SchemaStore store = new SchemaStore(Draft.DRAFT_2020_12);
    SchemaStore.Location schema =
        store
            .add(
                "sum.json",
                Json.parse(
                    "{\"$ref\":\"#/$defs/sum\",\"$defs\":{\"sum\":{\"oneOf\":[" + options + "]}}}"))
            .location();
    String json = "1";
    for (int i = 0; i < 200; i++) {
      json = "{\"left\":" + json + ",\"right\":2,\"op\":\"4\"}";
    }
    try (ValidatingParser parser =
        new ValidatingParser(
            MAPPER.createParser(json), new Validator(store), schema, OnViolation.FAIL_FAST)) {
      parser.nextToken();
      parser.skipChildren();
      assertEquals(List.of(), parser.violations());
    }
  }
}
