package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.jackson3.SchemaModule;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Converter;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.MisfitException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import com.xiantrimble.schemabindery.runtime.TokenReader;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.MappingIterator;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

/** Objects of generated classes, made from a parser's tokens. */
class TokenBindingTest {
  private static final String SCHEMA =
      """
      {"type":"object","properties":{
        "id":{"type":"integer"},
        "lines":{"type":"array","items":{"type":"object","properties":{"sku":{"type":"string"}},
                 "additionalProperties":false}},
        "pair":{"type":"array","prefixItems":[{"type":"integer"},{"type":"string"}]},
        "names":{"type":"object","additionalProperties":{"type":"integer"}},
        "one":{"anyOf":[{"type":"string"},{"type":"array","items":{"type":"integer"}}]},
        "choice":{"oneOf":[
          {"type":"object","properties":{"kind":{"const":"a"},"n":{"type":"integer"}},
           "required":["kind"]},
          {"type":"object","properties":{"kind":{"const":"b"}},"required":["kind"]}]}},
       "patternProperties":{"^x-":{"type":"integer"}}}""";

  /** A parser that knows nothing of Jackson to the binder, and notes what is read as a whole. */
  private static final class Recording implements TokenReader {
    private final JsonParser parser;
    final List<Object> whole = new ArrayList<>();

    Recording(String json) {
      parser = JsonMapper.shared().createParser(json);
      parser.nextToken();
    }

    @Override
    public Token token() {
      return switch (parser.currentToken()) {
        case PROPERTY_NAME -> Token.NAME;
        case VALUE_STRING -> Token.STRING;
        case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> Token.NUMBER;
        case VALUE_TRUE -> Token.TRUE;
        case VALUE_FALSE -> Token.FALSE;
        case VALUE_NULL -> Token.NULL;
        default -> Token.valueOf(parser.currentToken().name());
      };
    }

    @Override
    public Token next() {
      parser.nextToken();
      return token();
    }

    @Override
    public String name() {
      return parser.currentName();
    }

    @Override
    public String text() {
      return parser.getString();
    }

    @Override
    public BigDecimal number() {
      return parser.getDecimalValue();
    }

    @Override
    public Object value() {
      boolean isContainer = parser.currentToken().isStructStart();
      Object value = TokenReader.super.value();
      if (isContainer) {
        whole.add(value);
      }
      return value;
    }

    @Override
    public void skipRest() {
      while (!parser.streamReadContext().inRoot()) {
        next();
      }
    }

    @Override
    public RuntimeException error(String message, Throwable cause) {
      return new IllegalArgumentException(message, cause);
    }
  }

  private static Class<?> type(Style style) {
    Generator generator = new Generator(Options.of("bound").withStyle(style));
    generator.add("doc.json", SCHEMA);
    return Compiled.compile(generator.generate()).type("bound.DocSchema$Doc");
  }

  @ParameterizedTest
  @EnumSource
  void onlyWhatHasToBeSeenWholeIs(Style style) {
    Class<?> type = type(style);
    String json =
        """
        {"id":1,"lines":[{"sku":"a"},{"sku":"b"}],"pair":[1,"b"],"names":{"c":3},"one":[1,2],
         "choice":{"n":4,"kind":"a"},"x-d":5,"other":{"e":[6]}}""";
    Recording tokens = new Recording(json);
    Object read = Binder.create().readTokens(tokens, type);
    assertEquals(Binder.create().read(Json.parse(json), type), read);
    assertEquals(JsonToken.END_OBJECT, tokens.parser.currentToken());
    // The values with options, and the one that has no type but JSON, with what is in it.
    assertEquals(
        Json.parse("[[1,2],{\"n\":4,\"kind\":\"a\"},[6],{\"e\":[6]}]"), tokens.whole);
  }

  /** The check needs nothing from a library but its tokens, and fails with the library's error. */
  @ParameterizedTest
  @EnumSource
  void anyTokensCanBeChecked(Style style) {
    Class<?> type = type(style);
    Binder binder = Binder.create();
    String json = "{\"id\":1,\"lines\":[{\"sku\":\"a\"}],\"choice\":{\"n\":4,\"kind\":\"a\"}}";
    String broken = "{\"id\":\"a\",\"lines\":[{\"sku\":\"a\"},{\"sku\":5}]}";
    for (OnViolation each : OnViolation.values()) {
      assertEquals(
          binder.read(Json.parse(json), type),
          binder.readTokens(new Recording(json), type, each));
      if (each == OnViolation.REPORT) {
        assertEquals(
            2, binder.validate(binder.readTokens(new Recording(broken), type, each)).size());
        continue;
      }
      Recording tokens = new Recording(broken);
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class, () -> binder.readTokens(tokens, type, each));
      int found = ((SchemaViolationException) e.getCause()).violations().size();
      assertEquals(each == OnViolation.FAIL_FAST ? 1 : 2, found);
      assertEquals(
          each == OnViolation.FAIL_FAST ? JsonToken.VALUE_STRING : JsonToken.END_OBJECT,
          tokens.parser.currentToken());
    }
  }

  @ParameterizedTest
  @EnumSource
  void whatDoesNotFitIsKept(Style style) {
    Class<?> type = type(style);
    Binder binder = Binder.create().checkOnWrite(false);
    String json =
        """
        {"id":{"a":[1]},"lines":[{"sku":["b"]},7,{"sku":"c","no":{"d":1}}],"pair":["e",[2]],
         "names":{"f":"g","h":1},"one":{"i":1},"choice":{"kind":"z"},"x-j":[3]}""";
    Object read = binder.readTokens(new Recording(json), type);
    assertEquals(binder.read(Json.parse(json), type), read);
    assertTrue(Json.equal(Json.parse(json), binder.write(read)));
  }

  @ParameterizedTest
  @EnumSource
  void aKeyThatIsThereTwiceIsRefusedEverywhere(Style style) {
    Class<?> type = type(style);
    JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule()).build();
    for (String json :
        List.of(
            "{\"id\":1,\"id\":1}",
            "{\"id\":\"no\",\"id\":1}",
            "{\"lines\":[{\"no\":1,\"no\":1}]}",
            "{\"names\":{\"a\":1,\"a\":1}}",
            "{\"names\":{\"a\":\"no\",\"a\":1}}",
            "{\"names\":{\"a\":null,\"a\":1}}",
            "{\"x-a\":1,\"x-a\":1}",
            "{\"x-a\":\"no\",\"x-a\":1}",
            "{\"other\":1,\"other\":1}",
            "{\"other\":{\"a\":1,\"a\":1}}",
            "{\"choice\":{\"kind\":\"a\",\"kind\":\"a\"}}")) {
      assertTrue(
          assertThrows(StreamReadException.class, () -> mapper.readValue(json, type))
              .getMessage()
              .contains("is there twice"),
          json);
      assertThrows(
          IllegalArgumentException.class,
          () -> Binder.create().readTokens(new Recording(json), type),
          json);
    }
  }

  /** A class that was changed by hand, with a type that only a converter knows. */
  @Test
  void aConverterCanRefuseAValue() throws Exception {
    Generator generator = new Generator(Options.of("bound"));
    generator.add(
        "day.json",
        "{\"type\":\"object\",\"properties\":{\"on\":{\"type\":\"string\"},\"n\":{\"maximum\":1}}}");
    List<GeneratedFile> files =
        generator.generate().stream()
            .map(
                file ->
                    new GeneratedFile(
                        file.path(),
                        file.content().replaceAll("\\bString (on|getOn)\\b", "java.time.LocalDate $1")))
            .toList();
    Class<?> type = Compiled.compile(files).type("bound.DaySchema$Day");
    Binder binder =
        Binder.create()
            .converter(
                new Converter() {
                  @Override
                  public Object read(Object json, Type type) {
                    return json instanceof LocalDate ? json : LocalDate.parse((String) json);
                  }

                  @Override
                  public Object write(Object value) {
                    return value.toString();
                  }
                });
    Object expected = binder.read(Map.of("on", "2027-01-01"), type);
    assertEquals(expected, binder.read(Map.of("on", LocalDate.of(2027, 1, 1)), type));
    Object kept = Map.of("when", LocalDate.of(2027, 1, 1));
    assertEquals(kept, FrameworkTests.get(binder.read(kept, type), "otherProperties"));

    String json = "{\"on\":\"never\",\"n\":2} {\"on\":\"2027-01-01\"}";
    for (OnViolation each : OnViolation.values()) {
      JsonMapper mapper =
          JsonMapper.builder().addModule(new SchemaModule(binder, each)).build();
      // What the schema says about the value comes first, if that is asked for.
      Class<? extends RuntimeException> refused =
          each == OnViolation.REPORT ? DateTimeException.class : StreamReadException.class;
      try (MappingIterator<Object> values = mapper.readerFor(type).readValues(json)) {
        assertThrows(refused, values::nextValue);
        assertEquals(expected, values.nextValue());
      }
    }
  }

  /** A document of the wrong kind stops the reading, but not that of the next one. */
  @ParameterizedTest
  @EnumSource
  void theNextValueIsReadAfterOneOfTheWrongKind(Style style) {
    Class<?> type = type(style);
    String json = "[{\"id\":7},[{\"id\":\"a\"}]] {\"id\":1}";
    for (OnViolation each : OnViolation.values()) {
      JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule(each)).build();
      try (MappingIterator<Object> values =
          mapper.readerFor(type).readValues(mapper.createParser("7 [[1],{}] {\"id\":1}"))) {
        for (int i = 0; i < 2; i++) {
          JacksonException e = assertThrows(JacksonException.class, values::nextValue);
          Class<?> cause =
              each == OnViolation.REPORT ? MisfitException.class : SchemaViolationException.class;
          assertEquals(cause, e.getCause().getClass());
        }
        assertEquals(mapper.readValue("{\"id\":1}", type), values.nextValue());
      }
    }
    // All of the value is looked at, also if its kind is wrong already.
    JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule()).build();
    assertThrows(MismatchedInputException.class, () -> mapper.readValue(json, type));
    assertThrows(StreamReadException.class, () -> mapper.readValue("[1,", type));
  }
}
