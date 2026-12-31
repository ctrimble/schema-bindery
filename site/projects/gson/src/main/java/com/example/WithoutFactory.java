package com.example;

import com.example.GuestSchema.Guest;
import com.google.gson.Gson;

public class WithoutFactory {
  public static void main(String[] args) {
    Gson gson = new Gson();

    Guest guest = gson.fromJson("{\"first-name\": \"Ada\", \"seats\": 2}", Guest.class);
    System.out.println(guest.getFirstName() + " has " + guest.getSeats() + " seats");
    System.out.println(gson.toJson(guest));
  }
}
