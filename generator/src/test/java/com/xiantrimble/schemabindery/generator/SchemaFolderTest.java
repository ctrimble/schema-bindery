package com.xiantrimble.schemabindery.generator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.runtime.JsonException;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SchemaFolderTest {
  private static final String THING = "{\"type\":\"object\",\"properties\":{\"id\":{}}}";

  @TempDir Path folder;
  Path schemas;
  Path out;
  Path record;

  @BeforeEach
  void create() throws IOException {
    schemas = Files.createDirectories(folder.resolve("schemas"));
    out = folder.resolve("out");
    record = folder.resolve("records/a.json");
    Files.writeString(schemas.resolve("one.json"), THING);
    Files.writeString(schemas.resolve("two.json"), THING);
  }

  private SchemaFolder run(String name, Path to) {
    return run(name, to, StandardCharsets.UTF_8);
  }

  private SchemaFolder run(String name, Path to, Charset encoding) {
    return new SchemaFolder(schemas, to, new Settings(Options.of(name), false), encoding);
  }

  private List<String> files(Path in) throws IOException {
    try (Stream<Path> files = Files.walk(in)) {
      return files
          .filter(Files::isRegularFile)
          .map(file -> in.relativize(file).toString().replace('\\', '/'))
          .sorted()
          .toList();
    }
  }

  @Test
  void aNewPackageOrFolderTakesTheFilesAlong() throws IOException {
    assertEquals(3, run("a", out).update(record, List.of()).files());
    assertTrue(run("a", out).update(record, List.of()).upToDate());

    assertEquals(3, run("b", out).update(record, List.of()).removed());
    assertEquals(List.of("b/OneSchema.java", "b/Schemas.java", "b/TwoSchema.java"), files(out));

    Path other = folder.resolve("other");
    assertEquals(3, run("b", other).update(record, List.of()).removed());
    assertEquals(List.of(), files(out));
    assertEquals(3, files(other).size());
  }

  @Test
  void noSchemasLeaveNoFiles() throws IOException {
    run("a", out).update(record, List.of());
    Files.delete(schemas.resolve("one.json"));
    Files.delete(schemas.resolve("two.json"));
    assertEquals(3, run("a", out).update(record, List.of()).removed());
    assertEquals(List.of(), files(out));
    Files.delete(schemas);
    assertEquals(0, run("a", out).update(record, List.of()).files());
  }

  @Test
  void leavesFilesItDidNotWrite() throws IOException {
    run("a", out).update(record, List.of());
    Path one = out.resolve("a/OneSchema.java");
    Files.writeString(one, "package a; class OneSchema {}");
    JsonException e =
        assertThrows(JsonException.class, () -> run("a", out).update(record, List.of()));
    assertEquals(
        one + " is in the way. It wasn't generated, so it is left as it is", e.getMessage());

    Files.delete(schemas.resolve("one.json"));
    assertEquals(0, run("a", out).update(record, List.of()).removed());
    assertEquals("package a; class OneSchema {}", Files.readString(one));
  }

  @Test
  void aRunLeavesTheFilesOfOthers() throws IOException {
    Path second = record.resolveSibling("b.json");
    run("a", out).update(record, List.of());
    JsonException e =
        assertThrows(JsonException.class, () -> run("a", out).update(second, List.of(record)));
    assertEquals(
        "a/OneSchema.java also comes from a. Each needs a package of its own", e.getMessage());

    // Not used together, so they may write the same. The first to go leaves the files.
    run("a", out).update(second, List.of());
    assertEquals(0, SchemaFolder.forget(record));
    assertEquals(3, files(out).size());
    assertEquals(3, SchemaFolder.forget(second));
    assertEquals(List.of(), files(out));
    assertFalse(Files.exists(out.resolve("a")));
  }

  @Test
  void aRecordThatMakesNoSenseIsNone() throws IOException {
    run("a", out).update(record, List.of());
    for (String text : new String[] {"", "[]", "{}", "{\"files\":{\"../../x\":1}}"}) {
      Files.writeString(record, text);
      assertFalse(run("a", out).update(record, List.of()).upToDate());
      assertTrue(run("a", out).update(record, List.of()).upToDate());
    }
  }

  @Test
  void neverRemovesOutsideTheOutputFolder() throws IOException {
    run("a", out).update(record, List.of());
    Path outside = folder.resolve("Kept.java");
    Files.copy(out.resolve("a/OneSchema.java"), outside);
    Files.writeString(
        record, Files.readString(record).replace("a/OneSchema.java", "../Kept.java"));
    SchemaFolder.forget(record);
    assertTrue(Files.exists(outside));
  }

  @Test
  void aConflictThatIsAnErrorWritesNothing() throws IOException {
    Files.writeString(
        schemas.resolve("two.json"), "{\"allOf\":[{\"type\":\"object\"},{\"type\":\"string\"}]}");
    SchemaFolder strict =
        new SchemaFolder(
            schemas, out, new Settings(Options.of("a"), true), StandardCharsets.UTF_8);
    ConflictException e =
        assertThrows(ConflictException.class, () -> strict.update(record, List.of()));
    assertEquals(1, e.conflicts().size());
    assertFalse(Files.exists(out));
    assertFalse(Files.exists(record));
    assertEquals(1, run("a", out).update(record, List.of()).conflicts().size());
    assertEquals(1, run("a", out).update(record, List.of()).conflicts().size());
  }

  @Test
  void writesWhatAnEncodingLacksAsEscapes() throws IOException {
    Files.writeString(
        schemas.resolve("one.json"),
        "{\"type\":\"object\",\"properties\":{\"\u00fc\ud83d\ude00\":{}}}");
    run("a", out, StandardCharsets.US_ASCII).update(record, List.of());
    String one = Files.readString(out.resolve("a/OneSchema.java"));
    assertTrue(one.contains("@Presence(\"\\u00fc\\ud83d\\ude00\")"), one);

    run("a", out, StandardCharsets.ISO_8859_1).update(record, List.of());
    one = Files.readString(out.resolve("a/OneSchema.java"), StandardCharsets.ISO_8859_1);
    assertTrue(one.contains("@Presence(\"\u00fc\\ud83d\\ude00\")"), one);

    run("a", out, StandardCharsets.UTF_16).update(record, List.of());
    Files.delete(schemas.resolve("one.json"));
    assertEquals(1, run("a", out, StandardCharsets.UTF_16).update(record, List.of()).removed());
  }

  @Test
  void namesASchemaThatIsNotUtf8() throws IOException {
    Files.write(schemas.resolve("two.json"), new byte[] {'"', (byte) 0xfc, '"'});
    JsonException e =
        assertThrows(JsonException.class, () -> run("a", out).update(record, List.of()));
    assertEquals("two.json: this isn't UTF-8 text", e.getMessage());
  }
}
