package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.reflect.TypeToken;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.gson.SchemaAdapterFactory;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import tools.jackson.databind.json.JsonMapper;

/** The same generated classes with Jackson 2, Jackson 3 and Gson, and with plain Jackson. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class FrameworkTests {
  static final String ORDER =
      """
      {"id":"ABC-1","status":"inProgress",
       "customer":{"name":"Ada","friends":[{"name":"Grace"}],"since":1815},
       "lines":[{"sku":"apple","quantity":3,"price":0.10}],
       "payment":{"kind":"card","last4":"1234","amount":1e2},
       "note":null,"position":[52.5,13.40,"home"],"x-gift":"yes","extra":{"a":[1,null]}}""";

  private final Compiled classes;

  FrameworkTests(Style style) {
    Generator generator = new Generator(Options.of("shop").withStyle(style));
    Samples.shop().forEach(generator::add);
    classes = Compiled.compile(generator.generate());
  }

  private static final Map<String, Framework> USUAL = Framework.all(Binder.create());
  private static final Map<String, Framework> LENIENT =
      Framework.all(Binder.create().checkOnWrite(false));
  private static final Map<String, Framework> CHECKING =
      Framework.all(Binder.create().checkOnRead(true));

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

  static Map<String, Framework> mappers() {
    return USUAL;
  }

  @Test
  void anOrderSurvives() throws Exception {
    for (Framework mapper : USUAL.values()) {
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
    for (Framework mapper : LENIENT.values()) {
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
    for (Framework mapper : USUAL.values()) {
      Object order = mapper.read(broken, type("shop.OrderSchema$Order"));
      assertThrows(Exception.class, () -> mapper.write(order));
      assertThrows(Exception.class, () -> mapper.read("[]", type("shop.OrderSchema$Order")));
    }
  }

  @Test
  void brokenRulesAreNamed() {
    for (Framework mapper : CHECKING.values()) {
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
    envelope.orders = List.of(USUAL.get("Gson").read(ORDER, type("shop.OrderSchema$Order")));
    for (Framework mapper : USUAL.values()) {
      Map<?, ?> written = (Map<?, ?>) Json.parse(mapper.write(envelope));
      assertTrue(Json.equal(List.of(Json.parse(ORDER)), written.get("orders")));
    }
  }

  @Test
  void aKeyThatIsThereTwiceIsRefused() {
    for (Map.Entry<String, Framework> mapper : USUAL.entrySet()) {
      Exception twice =
          assertThrows(
              Exception.class,
              () -> mapper.getValue().read("{\"id\":\"A\",\"id\":\"B\"}", type("shop.OrderSchema$Order")),
              mapper.getKey());
      assertTrue(twice.getMessage().contains("\"id\" is there twice"), twice.getMessage());
    }
  }

  @Test
  void numbersKeepTheirDigits() throws Exception {
    String json =
        "{\"id\":\"ABC-1\",\"lines\":[{\"sku\":\"a\",\"quantity\":1}],"
            + "\"big\":[12345678901234567890123, 0.1234567890123456789, 1.50, 1e2, -0.0]}";
    for (Framework mapper : USUAL.values()) {
      Object order = mapper.read(json, type("shop.OrderSchema$Order"));
      assertEquals(
          List.of(
              new BigDecimal("12345678901234567890123"),
              new BigDecimal("0.1234567890123456789"),
              new BigDecimal("1.50"),
              new BigDecimal("1e2"),
              new BigDecimal("0.0")),
          ((Map<?, ?>) get(order, "otherProperties")).get("big"));
      assertTrue(Json.equal(Json.parse(json), Json.parse(mapper.write(order))));
    }
  }

  /** An application's own class, for Gson. */
  static class Basket {
    Object first;
    List<Object> orders;
    String missing;
  }

  @Test
  void gsonKeepsItsOwnWaysAroundGeneratedClasses() throws Exception {
    Class<?> type = type("shop.OrderSchema$Order");
    Gson gson =
        new GsonBuilder().registerTypeAdapterFactory(new SchemaAdapterFactory()).create();
    Basket basket = new Basket();
    basket.first = gson.fromJson(ORDER, type);
    basket.orders = List.of(basket.first);
    Object order = Json.parse(ORDER);
    // The order's own null is written, and the basket's is left out as usual.
    assertTrue(
        Json.equal(
            Map.of("first", order, "orders", List.of(order)), Json.parse(gson.toJson(basket))));
    JsonElement tree = gson.toJsonTree(basket.first);
    assertTrue(tree.getAsJsonObject().get("note").isJsonNull());
    assertEquals(basket.first, gson.fromJson(tree, type));
    assertNull(gson.fromJson("null", type));
    assertEquals(
        List.of(basket.first),
        gson.fromJson("[" + ORDER + "]", TypeToken.getParameterized(List.class, type).getType()));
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
    Object order = USUAL.get("Gson").read(ORDER, type("shop.OrderSchema$Order"));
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
