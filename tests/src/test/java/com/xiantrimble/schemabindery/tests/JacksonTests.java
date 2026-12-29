package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import tools.jackson.databind.json.JsonMapper;

/** The same generated classes with Jackson 2, with Jackson 3, and with plain Jackson. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class JacksonTests {
  static final String ORDER =
      """
      {"id":"ABC-1","status":"inProgress",
       "customer":{"name":"Ada","friends":[{"name":"Grace"}],"since":1815},
       "lines":[{"sku":"apple","quantity":3,"price":0.10}],
       "payment":{"kind":"card","last4":"1234","amount":1e2},
       "note":null,"position":[52.5,13.40,"home"],"x-gift":"yes","extra":{"a":[1,null]}}""";

  private final Compiled classes;

  JacksonTests(Style style) {
    Generator generator = new Generator(Options.of("shop").withStyle(style));
    Samples.shop().forEach(generator::add);
    classes = Compiled.compile(generator.generate());
  }

  /** One way to read and write. */
  interface Mapper {
    Object read(String json, Class<?> type) throws Exception;

    String write(Object value) throws Exception;
  }

  private static final ObjectMapper TWO =
      new ObjectMapper().registerModule(new com.xiantrimble.schemabindery.jackson2.SchemaModule());
  private static final JsonMapper THREE =
      JsonMapper.builder()
          .addModule(new com.xiantrimble.schemabindery.jackson3.SchemaModule())
          .build();

  private static final ObjectMapper LENIENT_TWO =
      new ObjectMapper()
          .registerModule(
              new com.xiantrimble.schemabindery.jackson2.SchemaModule(
                  Binder.create().checkOnWrite(false)));
  private static final JsonMapper LENIENT_THREE =
      JsonMapper.builder()
          .addModule(
              new com.xiantrimble.schemabindery.jackson3.SchemaModule(
                  Binder.create().checkOnWrite(false)))
          .build();
  private static final ObjectMapper CHECKING_TWO =
      new ObjectMapper()
          .registerModule(
              new com.xiantrimble.schemabindery.jackson2.SchemaModule(
                  Binder.create().checkOnRead(true)));
  private static final JsonMapper CHECKING_THREE =
      JsonMapper.builder()
          .addModule(
              new com.xiantrimble.schemabindery.jackson3.SchemaModule(
                  Binder.create().checkOnRead(true)))
          .build();

  private static final Map<String, Mapper> CHECKING =
      Map.of(
          "Jackson 2", mapper(CHECKING_TWO::readValue, CHECKING_TWO::writeValueAsString),
          "Jackson 3", mapper(CHECKING_THREE::readValue, CHECKING_THREE::writeValueAsString));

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

  static Object call(Object target, String method, Object... arguments) throws Exception {
    for (var candidate : target.getClass().getMethods()) {
      if (candidate.getName().equals(method)
          && candidate.getParameterCount() == arguments.length) {
        return candidate.invoke(target, arguments);
      }
    }
    throw new AssertionError("No method " + method);
  }

  /** Reads a property from either style of class. */
  static Object get(Object target, String name) throws Exception {
    return call(
        target,
        target instanceof Record
            ? name
            : "get" + name.substring(0, 1).toUpperCase() + name.substring(1));
  }

  abstract Object emptyOrder() throws Exception;

  Class<?> type(String name) {
    return classes.type(name);
  }

  static Map<String, Mapper> mappers() {
    return MAPPERS;
  }

  @Test
  void anOrderSurvives() throws Exception {
    for (Mapper mapper : MAPPERS.values()) {
      Object order = mapper.read(ORDER, classes.type("shop.OrderSchema$Order"));
      assertEquals("ABC-1", get(order, "id"));
      assertEquals("IN_PROGRESS", get(order, "status").toString());
      assertEquals("shop.common.CustomerSchema$Customer", get(order, "customer").getClass().getName());
      assertEquals("shop.OrderSchema$Card", get(order, "payment").getClass().getName());
      assertEquals("home", get(get(order, "position"), "item3"));
      assertEquals(Map.of("x-gift", "yes"), get(order, "xProperties"));
      assertTrue(Json.equal(Json.parse(ORDER), Json.parse(mapper.write(order))));
      assertEquals(order, mapper.read(mapper.write(order), classes.type("shop.OrderSchema$Order")));
    }
  }

  /** Whatever is wrong with an order, there is an order to look at, and nothing gets lost. */
  @Test
  void aBrokenOrderIsStillRead() throws Exception {
    String broken =
        """
        {"id":17,"status":"lost",
         "customer":{"name":"Ada"},
         "lines":[{"sku":"apple","quantity":"three","price":0.10}, "pear"],
         "payment":{"kind":"card","last4":1234},
         "position":[52.5]}""";
    for (Mapper mapper :
        List.of(
            mapper(LENIENT_TWO::readValue, LENIENT_TWO::writeValueAsString),
            mapper(LENIENT_THREE::readValue, LENIENT_THREE::writeValueAsString))) {
      Object order = mapper.read(broken, type("shop.OrderSchema$Order"));
      assertNull(get(order, "id"));
      assertNull(get(order, "status"));
      assertEquals("Ada", get(get(order, "customer"), "name"));
      assertEquals("shop.OrderSchema$Card", get(order, "payment").getClass().getName());
      assertEquals(
          Map.of("/id", new BigDecimal(17), "/status", "lost", "/lines/1", "pear"),
          get(order, "unfitValues"));
      assertTrue(Json.equal(Json.parse(broken), Json.parse(mapper.write(order))));
      List<String> places =
          Binder.create().validate(order).stream().map(Violation::at).distinct().sorted().toList();
      assertEquals(
          List.of("/id", "/lines/0/quantity", "/lines/1", "/payment", "/status"),
          places);
    }
    for (Mapper mapper : MAPPERS.values()) {
      Object order = mapper.read(broken, type("shop.OrderSchema$Order"));
      assertThrows(Exception.class, () -> mapper.write(order));
      assertThrows(Exception.class, () -> mapper.read("[]", type("shop.OrderSchema$Order")));
    }
  }

  @Test
  void brokenRulesAreNamed() {
    for (Mapper mapper : CHECKING.values()) {
      Exception missing =
          assertThrows(
              Exception.class,
              () -> mapper.read("{\"id\":\"ABC-1\",\"lines\":[]}", classes.type("shop.OrderSchema$Order")));
      assertTrue(missing.getMessage().contains("/lines has 0 items and needs at least 1"));
      Exception condition =
          assertThrows(
              Exception.class,
              () ->
                  mapper.read(
                      ORDER.replace("inProgress", "shipped"), classes.type("shop.OrderSchema$Order")));
      assertTrue(condition.getMessage().contains("has no \"trackingCode\""));
      Exception writing =
          assertThrows(Exception.class, () -> mapper.write(emptyOrder()));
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
    envelope.orders = List.of(TWO.readValue(ORDER, classes.type("shop.OrderSchema$Order")));
    for (Mapper mapper : MAPPERS.values()) {
      Map<?, ?> written = (Map<?, ?>) Json.parse(mapper.write(envelope));
      assertTrue(Json.equal(List.of(Json.parse(ORDER)), written.get("orders")));
    }
  }

  @Test
  void simpleClassesNeedNoModule() throws Exception {
    Class<?> type = classes.type("shop.common.CustomerSchema$Customer");
    String json = "{\"name\":\"Ada\",\"age\":36,\"friends\":[{\"name\":\"Grace\"}],\"since\":1815}";
    ObjectMapper two = new ObjectMapper();
    JsonMapper three = JsonMapper.builder().build();
    assertTrue(Json.equal(Json.parse(json), Json.parse(two.writeValueAsString(two.readValue(json, type)))));
    assertTrue(Json.equal(Json.parse(json), Json.parse(three.writeValueAsString(three.readValue(json, type)))));
  }

  @Test
  void withoutTheModuleHardClassesFailLoudly() throws Exception {
    Object order = TWO.readValue(ORDER, classes.type("shop.OrderSchema$Order"));
    assertThrows(Exception.class, () -> new ObjectMapper().writeValueAsString(order));
    assertThrows(
        Exception.class, () -> JsonMapper.builder().build().writeValueAsString(order));
    assertThrows(
        Exception.class, () -> new ObjectMapper().readValue(ORDER, classes.type("shop.OrderSchema$Order")));
    assertThrows(
        Exception.class,
        () -> JsonMapper.builder().build().readValue(ORDER, classes.type("shop.OrderSchema$Order")));
  }
}
