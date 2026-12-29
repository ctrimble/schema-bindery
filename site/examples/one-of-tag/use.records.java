Edit edit = mapper.readValue("{\"change\": {\"kind\": \"delete\", \"length\": 5}}", Edit.class);

if (edit.change() instanceof Edit.Change.Delete delete) {
  System.out.println("Delete " + delete.length());
} else if (edit.change() instanceof Edit.Change.Insert insert) {
  System.out.println("Insert " + insert.text());
}
