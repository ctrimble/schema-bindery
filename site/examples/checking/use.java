String json = "{\"name\": \"\", \"age\": 7}";
try {
  mapper.readValue(json, Signup.class);
} catch (JacksonException e) {
  for (Violation violation : ((SchemaViolationException) e.getCause()).violations()) {
    System.out.println(violation.at());
    System.out.println("  " + violation.message());
    System.out.println("  " + violation.rule());
  }
}
