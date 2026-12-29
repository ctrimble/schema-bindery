package com.xiantrimble.schemabindery.tests;

import com.xiantrimble.schemabindery.runtime.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/** Schemas made for these tests. */
final class Samples {
  private Samples() {}

  /** An order in 2020-12 that refers to a customer in draft 4. */
  static Map<String, Object> shop() {
    Path root = Path.of("src/test/resources/shop");
    Map<String, Object> out = new TreeMap<>();
    try (Stream<Path> files = Files.walk(root)) {
      for (Path file : files.filter(Files::isRegularFile).toList()) {
        out.put(
            root.relativize(file).toString().replace('\\', '/'), Json.parse(Files.readString(file)));
      }
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    return out;
  }
}
