package com.example;

import java.util.List;

/** A class of the application's own. It has no use for the rest of a shipment. */
public class Delivery {
  public String id;
  public List<Parcel> parcels;

  public static class Parcel {
    public String code;
    public double kilos;
  }
}
