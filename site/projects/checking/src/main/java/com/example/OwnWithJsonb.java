package com.example;

import com.example.ShipmentSchema.Shipment;
import com.xiantrimble.schemabindery.jsonb.ValidatingParser;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import jakarta.json.Json;
import jakarta.json.bind.JsonbBuilder;
import java.io.InputStream;
import org.eclipse.yasson.YassonJsonb;

public class OwnWithJsonb {
  public static void main(String[] args) {
    // The standard Jsonb takes no parser. Johnzon's class for it is JohnzonJsonb.
    YassonJsonb jsonb = (YassonJsonb) JsonbBuilder.create();

    InputStream json = OwnWithJsonb.class.getResourceAsStream("/broken.json");
    try (var parser =
        new ValidatingParser(Json.createParser(json), Shipment.class, OnViolation.REPORT)) {
      Delivery delivery = jsonb.fromJson(parser, Delivery.class);
      System.out.println(delivery.id + " has " + delivery.parcels.size() + " parcels");
      parser.violations().forEach(v -> System.out.println("  " + v.at() + " " + v.message()));
    }
  }
}
