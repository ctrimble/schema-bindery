package com.example.orders;

import com.example.orders.CourierSchema.Courier;
import com.example.orders.OrderSchema.Order;
import com.example.people.PersonSchema.Person;
import com.example.people.PersonSchema.PersonLike;
import com.xiantrimble.schemabindery.jackson3.SchemaModule;
import com.xiantrimble.schemabindery.runtime.Binder;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

public class App {
  public static void main(String[] args) {
    JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule()).build();

    String json = "{\"id\": \"A-1\", \"customer\": {\"name\": \"Ada\", \"phone\": \"555-0100\"}}";
    Order order = mapper.readValue(json, Order.class);
    Person customer = order.getCustomer();

    Courier courier = new Courier();
    courier.setName("Grace");
    courier.setVehicle("bicycle");

    for (PersonLike person : List.of(customer, courier)) {
      System.out.println(person.getName());
    }

    customer.setName("");
    Binder.create().validate(order).forEach(System.out::println);
  }
}
