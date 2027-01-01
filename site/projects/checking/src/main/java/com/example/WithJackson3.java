package com.example;

import com.example.ShipmentSchema.Shipment;
import com.xiantrimble.schemabindery.jackson3.SchemaModule;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import java.io.InputStream;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

public class WithJackson3 {
  public static void main(String[] args) {
    for (OnViolation each : List.of(OnViolation.FAIL_FAST, OnViolation.FAIL_AT_END)) {
      JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule(each)).build();

      InputStream json = WithJackson3.class.getResourceAsStream("/broken.json");
      try {
        mapper.readValue(json, Shipment.class);
      } catch (JacksonException e) {
        System.out.println(each);
        var broken = (SchemaViolationException) e.getCause();
        broken.violations().forEach(v -> System.out.println("  " + v.at() + " " + v.message()));
      }
    }
  }
}
