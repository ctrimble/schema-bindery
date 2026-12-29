Signup signup = mapper.readValue("{\"name\": \"\", \"age\": 7}", Signup.class);
try {
  mapper.writeValueAsString(signup);
} catch (JacksonException e) {
  System.out.println(e.getOriginalMessage());
}

Signup fixed = signup.toBuilder().name("Ada").age(36).build();
System.out.println(mapper.writeValueAsString(fixed));
