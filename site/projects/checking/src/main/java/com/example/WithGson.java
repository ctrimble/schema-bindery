package com.example;

import com.example.ShipmentSchema.Shipment;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.xiantrimble.schemabindery.gson.SchemaAdapterFactory;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.List;

public class WithGson {
  public static void main(String[] args) {
    for (OnViolation each : List.of(OnViolation.FAIL_FAST, OnViolation.FAIL_AT_END)) {
      Gson gson =
          new GsonBuilder().registerTypeAdapterFactory(new SchemaAdapterFactory(each)).create();

      Reader json = new InputStreamReader(WithGson.class.getResourceAsStream("/broken.json"));
      try {
        gson.fromJson(json, Shipment.class);
      } catch (JsonParseException e) {
        System.out.println(each);
        var broken = (SchemaViolationException) e.getCause();
        broken.violations().forEach(v -> System.out.println("  " + v.at() + " " + v.message()));
      }
    }
  }
}
