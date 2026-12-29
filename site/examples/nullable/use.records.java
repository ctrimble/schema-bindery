Person absent = mapper.readValue("{\"name\": \"Ada\"}", Person.class);
Person isNull = mapper.readValue("{\"name\": \"Ada\", \"nickname\": null}", Person.class);

System.out.println(absent.nickname() + ", in the JSON: " + absent.explicitNulls().contains("nickname"));
System.out.println(isNull.nickname() + ", in the JSON: " + isNull.explicitNulls().contains("nickname"));

Person written = Person.builder().name("Ada").nickname(null).build();
System.out.println(mapper.writeValueAsString(written));
