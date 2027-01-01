package com.example;

import com.example.ShipmentSchema.Shipment;
import com.xiantrimble.schemabindery.jsonb.SchemaDeserializer;
import com.xiantrimble.schemabindery.jsonb.SchemaSerializer;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;
import jakarta.json.bind.JsonbConfig;
import jakarta.json.bind.JsonbException;
import java.io.InputStream;
import java.util.List;

public class WithJsonb {
  public static void main(String[] args) {
    for (OnViolation each : List.of(OnViolation.FAIL_FAST, OnViolation.FAIL_AT_END)) {
      Jsonb jsonb = JsonbBuilder.create(
          new JsonbConfig()
              .withDeserializers(new SchemaDeserializer(each))
              .withSerializers(new SchemaSerializer()));

      InputStream json = WithJsonb.class.getResourceAsStream("/broken.json");
      try {
        jsonb.fromJson(json, Shipment.class);
      } catch (JsonbException e) {
        System.out.println(each);
        var broken = (SchemaViolationException) e.getCause();
        broken.violations().forEach(v -> System.out.println("  " + v.at() + " " + v.message()));
      }
    }
  }
}
