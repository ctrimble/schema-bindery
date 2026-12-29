package com.example;

import com.example.BookSchema.Book;
import com.xiantrimble.schemabindery.jackson3.SchemaModule;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

public class App {
  public static void main(String[] args) {
    JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule()).build();

    Book book = new Book();
    book.setIsbn("9780131103627");
    book.setTitle("The C Programming Language");
    book.setBinding(Book.Binding.PAPERBACK);
    book.setAuthors(List.of("Kernighan", "Ritchie"));

    String json = mapper.writeValueAsString(book);
    System.out.println(json);

    Book same = mapper.readValue(json, Book.class);
    System.out.println(same.getTitle() + ", " + same.getBinding());
  }
}
