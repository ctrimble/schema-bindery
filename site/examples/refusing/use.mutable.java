Signup signup = mapper.readValue("{\"name\": \"\", \"age\": 7}", Signup.class);
try {
  mapper.writeValueAsString(signup);
} catch (JacksonException e) {
  System.out.println(e.getOriginalMessage());
}

signup.setName("Ada");
signup.setAge(36);
System.out.println(mapper.writeValueAsString(signup));
