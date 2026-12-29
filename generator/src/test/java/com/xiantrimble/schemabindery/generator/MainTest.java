package com.xiantrimble.schemabindery.generator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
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
        Files.readString(out.resolve("com/example/ThingSchema.java")).contains("private PartSchema.Part part;"));
    assertTrue(Files.exists(out.resolve("com/example/parts/PartSchema.java")));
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

  @Test
  void aConflictIsAWarningUnlessAskedOtherwise() throws IOException {
    Files.writeString(
        folder.resolve("a.json"), "{\"type\":\"integer\",\"minimum\":10,\"maximum\":5}");
    Path out = folder.resolve("o");
    String[] args = {"--package", "p", "--output", out.toString(), folder.toString()};
    PrintStream before = System.err;
    ByteArrayOutputStream text = new ByteArrayOutputStream();
    System.setErr(new PrintStream(text, true, StandardCharsets.UTF_8));
    try {
      assertEquals(1, Main.run(new String[] {"--fail-on-conflict", args[0], args[1], args[2], args[3], args[4]}));
      assertFalse(Files.exists(out));
      assertEquals(0, Main.run(args));
      assertTrue(Files.exists(out.resolve("p/ASchema.java")));
    } finally {
      System.setErr(before);
    }
    String message = "a.json#: nothing can match this schema.";
    assertTrue(text.toString(StandardCharsets.UTF_8).contains("Error: " + message));
    assertTrue(text.toString(StandardCharsets.UTF_8).contains("Warning: " + message));
  }

  @Test
  void onlyValidationMentionsJakartaValidation() throws IOException {
    Files.writeString(folder.resolve("a.json"), "{\"properties\":{\"b\":{}}}");
    Path without = folder.resolve("without");
    Path with = folder.resolve("with");
    assertEquals(
        0,
        Main.run(new String[] {"--package", "p", "--output", without.toString(), folder.toString()}));
    assertEquals(
        0,
        Main.run(
            new String[] {
              "--package", "p", "--validation", "--output", with.toString(), folder.toString()
            }));
    assertFalse(Files.readString(without.resolve("p/ASchema.java")).contains("validation"));
    assertTrue(Files.readString(with.resolve("p/ASchema.java")).contains("@MatchesSchema"));
  }
}
