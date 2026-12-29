package com.xiantrimble.jsonschema.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiantrimble.jsonschema.generator.Generator;
import com.xiantrimble.jsonschema.generator.Options;
import com.xiantrimble.jsonschema.runtime.Json;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The same generated classes with Jackson 2, with Jackson 3, and with plain Jackson. */
class JacksonTest {
  private static final String ORDER =
      """
      {"id":"ABC-1","status":"inProgress",
       "customer":{"name":"Ada","friends":[{"name":"Grace"}],"since":1815},
       "lines":[{"sku":"apple","quantity":3,"price":0.10}],
       "payment":{"kind":"card","last4":"1234","amount":1e2},
       "note":null,"position":[52.5,13.40,"home"],"x-gift":"yes","extra":{"a":[1,null]}}""";

  private static Compiled classes;

  /** One way to read and write. */
  private interface Mapper {
    Object read(String json, Class<?> type) throws Exception;

    String write(Object value) throws Exception;
  }

  private static final ObjectMapper TWO =
      new ObjectMapper().registerModule(new com.xiantrimble.jsonschema.jackson2.SchemaModule());
  private static final JsonMapper THREE =
      JsonMapper.builder()
          .addModule(new com.xiantrimble.jsonschema.jackson3.SchemaModule())
          .build();

  private static final Map<String, Mapper> MAPPERS =
      Map.of(
          "Jackson 2", mapper(TWO::readValue, TWO::writeValueAsString),
          "Jackson 3", mapper(THREE::readValue, THREE::writeValueAsString));

  private interface Read {
    Object read(String json, Class<?> type) throws Exception;
  }

  private interface Write {
    String write(Object value) throws Exception;
  }

  private static Mapper mapper(Read read, Write write) {
    return new Mapper() {
      @Override
      public Object read(String json, Class<?> type) throws Exception {
        return read.read(json, type);
      }

      @Override
      public String write(Object value) throws Exception {
        return write.write(value);
      }
    };
  }

  @BeforeAll
  static void compile() {
    Generator generator = new Generator(Options.of("shop"));
    Samples.shop().forEach(generator::add);
    classes = Compiled.compile(generator.generate());
  }

  private static Object call(Object target, String method, Object... arguments) throws Exception {
    for (var candidate : target.getClass().getMethods()) {
      if (candidate.getName().equals(method)
          && candidate.getParameterCount() == arguments.length) {
        return candidate.invoke(target, arguments);
      }
    }
    throw new AssertionError("No method " + method);
  }

  @Test
  void anOrderSurvives() throws Exception {
    for (Mapper mapper : MAPPERS.values()) {
      Object order = mapper.read(ORDER, classes.type("shop.Order"));
      assertEquals("ABC-1", call(order, "getId"));
      assertEquals("IN_PROGRESS", call(order, "getStatus").toString());
      assertEquals("shop.common.Customer", call(order, "getCustomer").getClass().getName());
      assertEquals("shop.Order$Card", call(order, "getPayment").getClass().getName());
      assertEquals("home", call(call(order, "getPosition"), "getItem3"));
      assertEquals(Map.of("x-gift", "yes"), call(order, "getXProperties"));
      assertTrue(Json.equal(Json.parse(ORDER), Json.parse(mapper.write(order))));
      assertEquals(order, mapper.read(mapper.write(order), classes.type("shop.Order")));
    }
  }

  @Test
  void aNullIsNotTheSameAsNothing() throws Exception {
    for (Mapper mapper : MAPPERS.values()) {
      Object order = mapper.read(ORDER, classes.type("shop.Order"));
      assertNull(call(order, "getNote"));
      assertTrue((Boolean) call(order, "hasNote"));
      call(order, "unsetNote");
      assertFalse((Boolean) call(order, "hasNote"));
      assertFalse(mapper.write(order).contains("note"));
    }
  }

  @Test
  void brokenRulesAreNamed() {
    for (Mapper mapper : MAPPERS.values()) {
      Exception missing =
          assertThrows(
              Exception.class,
              () -> mapper.read("{\"id\":\"ABC-1\",\"lines\":[]}", classes.type("shop.Order")));
      assertTrue(missing.getMessage().contains("/lines has 0 items and needs at least 1"));
      Exception condition =
          assertThrows(
              Exception.class,
              () ->
                  mapper.read(
                      ORDER.replace("inProgress", "shipped"), classes.type("shop.Order")));
      assertTrue(condition.getMessage().contains("has no \"trackingCode\""));
      Exception writing =
          assertThrows(
              Exception.class,
              () ->
                  mapper.write(
                      classes.type("shop.Order").getDeclaredConstructor().newInstance()));
      assertTrue(writing.getMessage().contains("has no \"id\""));
    }
  }

  /** A class in the application's own code that holds generated ones. */
  public static class Envelope {
    public Map<String, Object> labels;
    public List<Object> orders;
  }

  @Test
  void generatedClassesWorkInsideOthers() throws Exception {
    Envelope envelope = new Envelope();
    envelope.orders = List.of(TWO.readValue(ORDER, classes.type("shop.Order")));
    for (Mapper mapper : MAPPERS.values()) {
      Map<?, ?> written = (Map<?, ?>) Json.parse(mapper.write(envelope));
      assertTrue(Json.equal(List.of(Json.parse(ORDER)), written.get("orders")));
    }
  }

  @Test
  void aNewObjectStartsWithItsFixedValues() throws Exception {
    Object card = classes.type("shop.Order$Card").getDeclaredConstructor().newInstance();
    assertEquals("card", call(card, "getKind"));
  }

  @Test
  void simpleClassesNeedNoModule() throws Exception {
    Class<?> type = classes.type("shop.common.Customer");
    String json = "{\"name\":\"Ada\",\"age\":36,\"friends\":[{\"name\":\"Grace\"}],\"since\":1815}";
    ObjectMapper two = new ObjectMapper();
    JsonMapper three = JsonMapper.builder().build();
    assertTrue(Json.equal(Json.parse(json), Json.parse(two.writeValueAsString(two.readValue(json, type)))));
    assertTrue(Json.equal(Json.parse(json), Json.parse(three.writeValueAsString(three.readValue(json, type)))));
  }

  @Test
  void withoutTheModuleHardClassesFailLoudly() throws Exception {
    Object order = TWO.readValue(ORDER, classes.type("shop.Order"));
    assertThrows(Exception.class, () -> new ObjectMapper().writeValueAsString(order));
    assertThrows(
        Exception.class, () -> JsonMapper.builder().build().writeValueAsString(order));
    assertThrows(
        Exception.class, () -> new ObjectMapper().readValue(ORDER, classes.type("shop.Order")));
    assertThrows(
        Exception.class,
        () -> JsonMapper.builder().build().readValue(ORDER, classes.type("shop.Order")));
  }
}
