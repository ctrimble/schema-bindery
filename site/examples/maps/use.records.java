Translation greeting = mapper.readValue(
    "{\"key\": \"greeting\", \"x-reviewer\": \"Ada\", \"reviewed\": true}", Translation.class);

System.out.println(greeting.xProperties());
System.out.println(greeting.otherProperties());
