Event event = Event.builder().name("started").build();

System.out.println(mapper.writeValueAsString(event));
