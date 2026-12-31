package com.xiantrimble.schemabindery.tests;

import static com.xiantrimble.schemabindery.tests.FrameworkTests.call;
import static com.xiantrimble.schemabindery.tests.FrameworkTests.get;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.Violation;
import com.xiantrimble.schemabindery.validation.MatchesSchema;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.hibernate.validator.engine.HibernateConstraintViolation;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Broken rules as an application sees them that uses Jakarta Validation. */
class ValidationTest {
  private static final Binder BINDER = Binder.create();

  private static Compiled shop(Style style, boolean validation) {
    Generator generator =
        new Generator(Options.of("shop").withStyle(style).withValidation(validation));
    Samples.shop().forEach(generator::add);
    return Compiled.compile(generator.generate());
  }

  private static Class<?> type(String schema, Style style) {
    List<GeneratedFile> files =
        new Generator(Options.of("p").withStyle(style).withValidation(true))
            .add("thing.json", schema)
            .generate();
    return Compiled.compile(files).type("p.ThingSchema$Thing");
  }

  /** The messages by the paths, which must be the same with every implementation. */
  private static Map<String, String> problems(Object value) {
    Map<String, String> all = null;
    for (var validator : Validators.ALL.entrySet()) {
      Map<String, String> out = new TreeMap<>();
      for (ConstraintViolation<Object> violation : validator.getValue().validate(value)) {
        out.merge(
            violation.getPropertyPath().toString(), violation.getMessage(), (a, b) -> a + "; " + b);
      }
      if (all != null) {
        assertEquals(all, out, validator.getKey());
      }
      all = out;
    }
    return all;
  }

  private static final String BROKEN =
      """
      {"id":"abc","status":"lost","customer":{"age":-1},
       "lines":[{"sku":"apple","quantity":1},{"quantity":0,"color":"red"},"pear"],
       "payment":{"kind":"card","last4":1234},"x-gift":5}""";

  @ParameterizedTest
  @EnumSource
  void everyProblemHasItsPath(Style style) {
    Object order = BINDER.read(Json.parse(BROKEN), shop(style, true).type("shop.OrderSchema$Order"));
    Map<String, String> problems = problems(order);
    assertEquals("doesn't match ^[A-Z]{3}-[0-9]+$", problems.get("id"));
    assertEquals(
        List.of(
            "customer.age",
            "customer.name",
            "id",
            "lines[1].quantity",
            "lines[1].sku",
            "lines[1].unfitValues[/color].<map value>",
            "lines[2].<list element>",
            "payment",
            "status",
            "unfitValues[/x-gift].<map value>"),
        List.copyOf(problems.keySet()),
        problems::toString);
  }

  @ParameterizedTest
  @EnumSource
  void hibernateValidatorAlsoTellsTheRule(Style style) {
    Object order = BINDER.read(Json.parse(BROKEN), shop(style, true).type("shop.OrderSchema$Order"));
    List<Violation> attached = new ArrayList<>();
    for (var violation : Validators.ALL.get("Hibernate Validator").validate(order)) {
      attached.add(
          violation
              .unwrap(HibernateConstraintViolation.class)
              .getDynamicPayload(Violation.class) instanceof Violation v ? v : null);
    }
    assertEquals(
        BINDER.validate(order).stream().map(Violation::toString).sorted().toList(),
        attached.stream().map(Violation::toString).sorted().toList());
  }

  /** An application's own class. */
  record Cart(@Valid List<Object> orders, @Valid Object gift) {}

  /** One that names the constraint itself, for classes generated without it. */
  record Envelope(@MatchesSchema Object order, @MatchesSchema(message = "is broken") Object other) {}

  @ParameterizedTest
  @EnumSource
  void ordersInsideOtherObjectsAreCheckedOnce(Style style) {
    Class<?> type = shop(style, true).type("shop.OrderSchema$Order");
    Object order = BINDER.read(Json.parse("{\"id\":\"ABC-1\"}"), type);
    int each = BINDER.validate(order).size();
    for (var validator : Validators.ALL.values()) {
      assertEquals(2 * each, validator.validate(new Cart(List.of(order), order)).size());
    }
    assertTrue(problems(new Cart(List.of(order), null)).containsKey("orders[0].lines"));
  }

  @ParameterizedTest
  @EnumSource
  void theConstraintCanGoOnAProperty(Style style) {
    Class<?> type = shop(style, false).type("shop.OrderSchema$Order");
    Object order = BINDER.read(Json.parse("{\"id\":7,\"lines\":[7]}"), type);
    assertEquals(Map.of(), problems(order));
    Map<String, String> problems = problems(new Envelope(order, order));
    assertEquals("is broken", problems.get("other"));
    assertTrue(problems.containsKey("order.id"), problems::toString);
    assertTrue(problems.containsKey("order.lines[0].<list element>"), problems::toString);
  }

  @ParameterizedTest
  @EnumSource
  void placesInListsMapsAndTuplesHavePaths(Style style) {
    Class<?> type =
        type(
            """
            {"properties":{
              "pair":{"type":"array","prefixItems":[{"type":"string"},{"type":"integer"}],
                "items":{"type":"integer"}},
              "grid":{"type":"array","items":{"type":"array","items":{"maximum":3}}},
              "by":{"type":"object","additionalProperties":
                {"type":"object","required":["n"],"properties":{"n":{"type":"integer"}}}},
              "any":{"additionalProperties":{"items":{"minLength":2}}},
              "either":{"oneOf":[{"type":"integer"},{"type":"array","items":{"type":"string"}}]}}}""",
            style);
    Object thing =
        BINDER.read(
            Json.parse(
                """
                {"pair":[1,"2",3,"4"],"grid":[[1,2],[3,4]],"by":{"a":{},"b":{"n":"x"}},
                 "any":{"k":["a"]},"either":[1]}"""),
            type);
    Map<String, String> problems = problems(thing);
    assertEquals(
        List.of(
            "any[k].<map value>[0].<list element>",
            "by[a].n",
            "by[b].n",
            "either",
            "grid[1].<list element>[1].<list element>",
            "pair.item1",
            "pair.item2",
            "pair.remainingItems[1].<list element>"),
        List.copyOf(problems.keySet()),
        problems::toString);
  }

  @ParameterizedTest
  @EnumSource
  void messagesAreTakenLiterally(Style style) {
    Class<?> type = type("{\"properties\":{\"a\":{\"pattern\":\"^${1+1}{2}\\\\\\\\$\"}}}", style);
    Object thing = BINDER.read(Json.parse("{\"a\":\"b\"}"), type);
    assertEquals(Map.of("a", BINDER.validate(thing).get(0).message()), problems(thing));
  }

  @ParameterizedTest
  @EnumSource
  void objectsMadeInJavaAreChecked(Style style) throws Exception {
    Compiled shop = shop(style, true);
    Class<?> type = shop.type("shop.OrderSchema$Order");
    Object order =
        style == Style.RECORDS
            ? call(call(type.getMethod("builder").invoke(null), "id", "nope"), "build")
            : type.getConstructor().newInstance();
    if (style == Style.MUTABLE) {
      call(order, "setId", "nope");
    }
    assertEquals("nope", get(order, "id"));
    assertTrue(problems(order).containsKey("id"));
  }
}
