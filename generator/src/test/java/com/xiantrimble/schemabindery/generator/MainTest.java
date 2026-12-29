package com.xiantrimble.schemabindery.generator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainTest {
  @TempDir Path folder;

  @Test
  void writesOneFilePerDocumentAndTheCatalog() throws IOException {
    Path in = Files.createDirectories(folder.resolve("in/parts"));
    Files.writeString(
        folder.resolve("in/thing.schema.json"),
        "{\"type\":\"object\",\"properties\":{\"part\":{\"$ref\":\"parts/part.json\"}}}");
    Files.writeString(
        in.resolve("part.json"), "{\"type\":\"object\",\"properties\":{\"id\":{}}}");
    Path out = folder.resolve("out");
    assertEquals(
        0,
        Main.run(
            new String[] {
              "--package", "com.example", "--output", out.toString(), folder.resolve("in").toString()
            }));
    assertTrue(
        Files.readString(out.resolve("com/example/Thing.java")).contains("private Part part;"));
    assertTrue(Files.exists(out.resolve("com/example/parts/Part.java")));
    assertTrue(Files.exists(out.resolve("com/example/Schemas.java")));
  }

  @Test
  void saysWhatIsWrong() throws IOException {
    assertEquals(2, Main.run(new String[] {}));
    assertEquals(2, Main.run(new String[] {"--draft", "3", "x"}));
    Files.writeString(folder.resolve("a.json"), "{\"$ref\":\"missing.json\"}");
    assertEquals(
        1,
        Main.run(
            new String[] {
              "--package", "p", "--output", folder.resolve("o").toString(), folder.toString()
            }));
  }
}
