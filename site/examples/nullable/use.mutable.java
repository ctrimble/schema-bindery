Person absent = mapper.readValue("{\"name\": \"Ada\"}", Person.class);
Person isNull = mapper.readValue("{\"name\": \"Ada\", \"nickname\": null}", Person.class);

System.out.println(absent.getNickname() + ", in the JSON: " + absent.hasNickname());
System.out.println(isNull.getNickname() + ", in the JSON: " + isNull.hasNickname());

isNull.unsetNickname();
System.out.println(mapper.writeValueAsString(isNull));
