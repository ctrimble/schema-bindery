Book book = new Book();
book.setIsbn("9780131103627");
book.setTitle("The C Programming Language");
book.setBinding(Book.Binding.PAPERBACK);
book.setAuthors(List.of("Kernighan", "Ritchie"));

System.out.println(mapper.writeValueAsString(book));
