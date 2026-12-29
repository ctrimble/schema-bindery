package com.xiantrimble.schemabindery.tests;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.runtime.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Reads the official JSON Schema Test Suite. */
final class Suite {
  record Case(
      String file,
      String description,
      Draft draft,
      Object schema,
      Map<String, Object> others,
      List<Instance> instances) {
    @Override
    public String toString() {
      return draft + " " + file + ": " + description;
    }
  }

  record Instance(String description, Object data, boolean valid) {}

  /** Optional behavior this project leaves out: it treats formats and contents as descriptions. */
  private static final Set<String> LEFT_OUT = Set.of("optional/content", "optional/format-assertion");

  private Suite() {}

  static List<Case> cases() {
    Path root = Path.of("src/test/resources/suite/tests");
    List<Case> out = new ArrayList<>();
    try (Stream<Path> files = Files.walk(root)) {
      for (Path file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
        String name = root.relativize(file).toString().replace('\\', '/').replace(".json", "");
        if (LEFT_OUT.contains(name)) {
          continue;
        }
        Map<?, ?> content = (Map<?, ?>) Json.parse(Files.readString(file));
        for (Object item : (List<?>) content.get("tests")) {
          Map<?, ?> test = (Map<?, ?>) item;
          for (Draft draft : Draft.values()) {
            if (fits((String) test.get("compatibility"), draft) && !assertsFormat(test)) {
              out.add(read(name, test, draft));
            }
          }
        }
      }
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    return out;
  }

  private static boolean assertsFormat(Map<?, ?> test) {
    return test.get("tags") instanceof List<?> tags && tags.contains("format-assertion");
  }

  private static Case read(String file, Map<?, ?> test, Draft draft) {
    Map<String, Object> others = new LinkedHashMap<>();
    if (test.get("externalSchemas") instanceof Map<?, ?> external) {
      external.forEach((uri, schema) -> others.put((String) uri, schema));
    }
    List<Instance> instances = new ArrayList<>();
    for (Object item : (List<?>) test.get("tests")) {
      Map<?, ?> instance = (Map<?, ?>) item;
      if (instance.containsKey("valid")) {
        instances.add(
            new Instance(
                (String) instance.get("description"),
                instance.get("data"),
                (Boolean) instance.get("valid")));
      }
    }
    return new Case(
        file, (String) test.get("description"), draft, test.get("schema"), others, instances);
  }

  private static int number(Draft draft) {
    return switch (draft) {
      case DRAFT_4 -> 4;
      case DRAFT_6 -> 6;
      case DRAFT_7 -> 7;
      case DRAFT_2019_09 -> 2019;
      case DRAFT_2020_12 -> 2020;
    };
  }

  /** The algorithm that the suite's README gives. */
  private static boolean fits(String compatibility, Draft draft) {
    if (compatibility == null) {
      return true;
    }
    boolean fits = true;
    int tested = number(draft);
    for (String constraint : compatibility.split(",")) {
      int version = Integer.parseInt(constraint.replaceAll("[^0-9]", ""));
      if (constraint.startsWith("<=")) {
        fits = tested <= version;
      } else if (constraint.startsWith("=")) {
        fits = tested == version;
      } else {
        fits = tested >= version;
      }
      if (tested <= version) {
        break;
      }
    }
    return fits;
  }
}
