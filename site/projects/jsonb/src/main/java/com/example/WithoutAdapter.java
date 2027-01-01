package com.example;

import com.example.GuestSchema.Guest;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;

public class WithoutAdapter {
  public static void main(String[] args) {
    Jsonb jsonb = JsonbBuilder.create();

    Guest guest = jsonb.fromJson("{\"first-name\": \"Ada\", \"seats\": 2}", Guest.class);
    System.out.println(guest.getFirstName() + " has " + guest.getSeats() + " seats");
    System.out.println(jsonb.toJson(guest));
  }
}
