Parcel parcel = Parcel.builder().id("P-1").address("12 Mill Lane").note("Ring twice").build();
Parcel next = parcel.toBuilder().id("P-2").build();

System.out.println(mapper.writeValueAsString(parcel));
System.out.println(mapper.writeValueAsString(next));
