Translation greeting = mapper.readValue(
    "{\"key\": \"greeting\", \"x-reviewer\": \"Ada\", \"reviewed\": true}", Translation.class);

System.out.println(greeting.getXProperties());
System.out.println(greeting.getOtherProperties());
