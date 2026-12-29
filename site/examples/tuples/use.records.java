Route route = mapper.readValue(
    "{\"start\": [33.45, -112.07], \"stop\": [\"Central\", 4, \"lift\", \"taxi\"]}", Route.class);

System.out.println(route.start());
System.out.println(route.stop().name() + " " + route.stop().remainingItems());
System.out.println(mapper.writeValueAsString(route));
