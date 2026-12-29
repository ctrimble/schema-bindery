package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.generator.Style;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RecordsJacksonTest extends JacksonTests {
  RecordsJacksonTest() {
    super(Style.RECORDS);
  }

  private Object builder(String name) throws Exception {
    return type(name).getMethod("builder").invoke(null);
  }

  @Override
  Object emptyOrder() throws Exception {
    return call(builder("shop.Order"), "build");
  }

  @Test
  void aNullIsNotTheSameAsNothing() throws Exception {
    for (Mapper mapper : mappers().values()) {
      Object order = mapper.read(ORDER, type("shop.Order"));
      assertNull(get(order, "note"));
      assertEquals(Set.of("note"), get(order, "explicitNulls"));
      Object changed = call(call(call(order, "toBuilder"), "note", "hello"), "build");
      assertEquals(Set.of(), get(changed, "explicitNulls"));
      assertTrue(mapper.write(changed).contains("\"note\":\"hello\""));
      Object again = call(call(call(changed, "toBuilder"), "note", (Object) null), "build");
      assertEquals(order, again);
    }
  }

  @Test
  void aNewObjectStartsWithItsFixedValues() throws Exception {
    assertEquals("card", get(call(builder("shop.Order$Card"), "build"), "kind"));
  }

  @Test
  void typesThatShareAnAllOfShareAnInterface() {
    Class<?> like = type("shop.Order$PaymentLike");
    assertTrue(like.isAssignableFrom(type("shop.Order$Payment")));
    assertTrue(like.isAssignableFrom(type("shop.Order$Card")));
    assertTrue(like.isAssignableFrom(type("shop.Order$Invoice")));
    assertFalse(like.isAssignableFrom(type("shop.Order$LinesItem")));
  }
}
