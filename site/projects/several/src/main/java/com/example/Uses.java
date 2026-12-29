package com.example;

import com.example.events.PaidSchema.Paid;
import com.example.shop.OrderSchema.Order;

/** Doesn't compile unless each execution made its classes the way the site says. */
class Uses {
  Paid paid(Order order) {
    return Paid.builder().order(order.getId()).build();
  }
}
