for (String json : List.of("{\"files\": \"*.md\"}", "{\"files\": [\"*.md\", \"*.txt\"]}")) {
  Rule rule = mapper.readValue(json, Rule.class);
  System.out.println(rule.getFiles().asList() + " from " + mapper.writeValueAsString(rule));
}
