package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.generator.Style;
import org.junit.jupiter.api.Test;

class MutableFrameworkTest extends FrameworkTests {
  MutableFrameworkTest() {
    super(Style.MUTABLE);
  }

  @Override
  Object emptyOrder() throws Exception {
    return type("shop.OrderSchema$Order").getDeclaredConstructor().newInstance();
  }

  @Test
  void aNullIsNotTheSameAsNothing() throws Exception {
    for (Framework mapper : mappers().values()) {
      Object order = mapper.read(ORDER, type("shop.OrderSchema$Order"));
      assertNull(get(order, "note"));
      assertTrue((Boolean) call(order, "hasNote"));
      call(order, "unsetNote");
      assertFalse((Boolean) call(order, "hasNote"));
      assertFalse(mapper.write(order).contains("note"));
    }
  }

  @Test
  void aNewObjectStartsWithItsFixedValues() throws Exception {
    Object card = type("shop.OrderSchema$Card").getDeclaredConstructor().newInstance();
    assertEquals("card", get(card, "kind"));
  }
}
