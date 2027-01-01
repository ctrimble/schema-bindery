package com.example;

import com.example.GuestSchema.Guest;
import com.xiantrimble.schemabindery.jsonb.SchemaDeserializer;
import com.xiantrimble.schemabindery.jsonb.SchemaSerializer;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;
import jakarta.json.bind.JsonbConfig;

public class App {
  public static void main(String[] args) {
    Jsonb jsonb = JsonbBuilder.create(
        new JsonbConfig()
            .withDeserializers(new SchemaDeserializer())
            .withSerializers(new SchemaSerializer()));

    Guest guest = jsonb.fromJson("{\"first-name\": \"Ada\", \"seats\": 2}", Guest.class);
    System.out.println(guest.getFirstName() + " has " + guest.getSeats() + " seats");
    System.out.println(jsonb.toJson(guest));
  }
}
