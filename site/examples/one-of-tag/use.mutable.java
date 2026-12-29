Edit edit = mapper.readValue("{\"change\": {\"kind\": \"delete\", \"length\": 5}}", Edit.class);

if (edit.getChange() instanceof Edit.Change.Delete delete) {
  System.out.println("Delete " + delete.getLength());
} else if (edit.getChange() instanceof Edit.Change.Insert insert) {
  System.out.println("Insert " + insert.getText());
}
