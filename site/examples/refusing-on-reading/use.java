JsonMapper strict =
    JsonMapper.builder()
        .addModule(new SchemaModule(Binder.create().checkOnRead(true)))
        .build();
try {
  strict.readValue("{\"name\": \"\", \"age\": 7}", Signup.class);
} catch (JacksonException e) {
  for (Violation violation : ((SchemaViolationException) e.getCause()).violations()) {
    System.out.println(violation.at() + " " + violation.message());
  }
}
