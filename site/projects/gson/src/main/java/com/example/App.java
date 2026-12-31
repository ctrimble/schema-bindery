package com.example;

import com.example.GuestSchema.Guest;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.xiantrimble.schemabindery.gson.SchemaAdapterFactory;

public class App {
  public static void main(String[] args) {
    Gson gson = new GsonBuilder().registerTypeAdapterFactory(new SchemaAdapterFactory()).create();

    Guest guest = gson.fromJson("{\"first-name\": \"Ada\", \"seats\": 2}", Guest.class);
    System.out.println(guest.getFirstName() + " has " + guest.getSeats() + " seats");
    System.out.println(gson.toJson(guest));
  }
}
