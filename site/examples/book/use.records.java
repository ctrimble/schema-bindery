Book book = Book.builder()
    .isbn("9780131103627")
    .title("The C Programming Language")
    .binding(Book.Binding.PAPERBACK)
    .authors(List.of("Kernighan", "Ritchie"))
    .build();

System.out.println(mapper.writeValueAsString(book));
