package com.example;

import com.example.ShipmentSchema.Shipment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiantrimble.schemabindery.jackson2.ValidatingParser;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import java.io.IOException;
import java.io.InputStream;

public class OwnWithJackson2 {
  public static void main(String[] args) throws IOException {
    ObjectMapper mapper = new ObjectMapper();

    InputStream json = OwnWithJackson2.class.getResourceAsStream("/broken.json");
    try (var parser =
        new ValidatingParser(mapper.createParser(json), Shipment.class, OnViolation.REPORT)) {
      Delivery delivery = mapper.readValue(parser, Delivery.class);
      System.out.println(delivery.id + " has " + delivery.parcels.size() + " parcels");
      parser.violations().forEach(v -> System.out.println("  " + v.at() + " " + v.message()));
    }
  }
}
