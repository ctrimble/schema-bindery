Event event = new Event();
event.setName("started");

System.out.println(mapper.writeValueAsString(event));
