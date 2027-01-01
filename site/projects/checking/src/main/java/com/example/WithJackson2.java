package com.example;

import com.example.ShipmentSchema.Shipment;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiantrimble.schemabindery.jackson2.SchemaModule;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

public class WithJackson2 {
  public static void main(String[] args) throws IOException {
    for (OnViolation each : List.of(OnViolation.FAIL_FAST, OnViolation.FAIL_AT_END)) {
      ObjectMapper mapper = new ObjectMapper().registerModule(new SchemaModule(each));

      InputStream json = WithJackson2.class.getResourceAsStream("/broken.json");
      try {
        mapper.readValue(json, Shipment.class);
      } catch (JsonProcessingException e) {
        System.out.println(each);
        var broken = (SchemaViolationException) e.getCause();
        broken.violations().forEach(v -> System.out.println("  " + v.at() + " " + v.message()));
      }
    }
  }
}
