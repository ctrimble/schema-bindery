Route route = mapper.readValue(
    "{\"start\": [33.45, -112.07], \"stop\": [\"Central\", 4, \"lift\", \"taxi\"]}", Route.class);

System.out.println(route.getStart());
System.out.println(route.getStop().getName() + " " + route.getStop().getRemainingItems());
System.out.println(mapper.writeValueAsString(route));
