for (String json : List.of("{\"timeout\": 30}", "{\"timeout\": \"30s\"}")) {
  Setting setting = mapper.readValue(json, Setting.class);
  Setting.Timeout timeout = setting.getTimeout();
  if (timeout instanceof Setting.Timeout.OfInteger seconds) {
    System.out.println("seconds: " + seconds.value());
  } else if (timeout instanceof Setting.Timeout.OfString text) {
    System.out.println("text: " + text.value());
  }
}
