package com.example;

import com.example.ShipmentSchema.Shipment;
import com.xiantrimble.schemabindery.jackson3.ValidatingParser;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import java.io.InputStream;
import tools.jackson.databind.json.JsonMapper;

public class OwnWithJackson3 {
  public static void main(String[] args) {
    JsonMapper mapper = JsonMapper.builder().build();

    InputStream json = OwnWithJackson3.class.getResourceAsStream("/broken.json");
    try (var parser =
        new ValidatingParser(mapper.createParser(json), Shipment.class, OnViolation.REPORT)) {
      Delivery delivery = mapper.readValue(parser, Delivery.class);
      System.out.println(delivery.id + " has " + delivery.parcels.size() + " parcels");
      parser.violations().forEach(v -> System.out.println("  " + v.at() + " " + v.message()));
    }
  }
}
