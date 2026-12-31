package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.generator.Style;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RecordsFrameworkTest extends FrameworkTests {
  RecordsFrameworkTest() {
    super(Style.RECORDS);
  }

  private Object builder(String name) throws Exception {
    return type(name).getMethod("builder").invoke(null);
  }

  @Override
  Object emptyOrder() throws Exception {
    return call(builder("shop.OrderSchema$Order"), "build");
  }

  @Test
  void aNullIsNotTheSameAsNothing() throws Exception {
    for (Framework mapper : mappers().values()) {
      Object order = mapper.read(ORDER, type("shop.OrderSchema$Order"));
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
    assertEquals("card", get(call(builder("shop.OrderSchema$Card"), "build"), "kind"));
  }

  @Test
  void typesThatShareAnAllOfShareAnInterface() {
    Class<?> like = type("shop.OrderSchema$PaymentLike");
    assertTrue(like.isAssignableFrom(type("shop.OrderSchema$Payment")));
    assertTrue(like.isAssignableFrom(type("shop.OrderSchema$Card")));
    assertTrue(like.isAssignableFrom(type("shop.OrderSchema$Invoice")));
    assertFalse(like.isAssignableFrom(type("shop.OrderSchema$Order$LinesItem")));
  }
}
