package com.example;

import com.example.ShipmentSchema.Shipment;
import com.google.gson.Gson;
import com.xiantrimble.schemabindery.gson.ValidatingReader;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;

public class OwnWithGson {
  public static void main(String[] args) throws IOException {
    Gson gson = new Gson();

    Reader json = new InputStreamReader(OwnWithGson.class.getResourceAsStream("/broken.json"));
    try (var reader = new ValidatingReader(json, Shipment.class, OnViolation.REPORT)) {
      Delivery delivery = gson.fromJson(reader, Delivery.class);
      System.out.println(delivery.id + " has " + delivery.parcels.size() + " parcels");
      reader.violations().forEach(v -> System.out.println("  " + v.at() + " " + v.message()));
    }
  }
}
