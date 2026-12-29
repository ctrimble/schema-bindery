package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.annotation.Position;
import com.xiantrimble.schemabindery.annotation.Property;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.MisfitException;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Takes every schema of the official suite through the whole trip: classes are generated and
 * compiled, the schemas are recreated from them, and the suite's values are checked, read and
 * written with them.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class RoundTripSuite {
  private final Map<Suite.Case, String> packages = new LinkedHashMap<>();
  private final List<String> failed = new ArrayList<>();
  private final boolean strict;
  private final Style style;
  private Compiled compiled;

  RoundTripSuite(boolean strict, Style style) {
    this.strict = strict;
    this.style = style;
  }

  @BeforeAll
  void generate() {
    List<GeneratedFile> files = new ArrayList<>();
    int i = 0;
    for (Suite.Case c : Suite.cases()) {
      String name = "suite.s" + i++;
      try {
        Generator generator = new Generator(Options.of(name).withDefaultDraft(c.draft()).withStrictTypes(strict).withStyle(style));
        c.others().forEach(generator::add);
        files.addAll(generator.add("schema.json", c.schema()).generate());
        packages.put(c, name);
      } catch (RuntimeException e) {
        java.io.StringWriter trace = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(trace));
        failed.add(c + ": " + trace.toString().lines().limit(6).toList());
      }
    }
    compiled = Compiled.compile(files);
  }

  @Test
  void everySchemaGivesClasses() {
    assertEquals("", String.join("\n", failed));
  }

  private SchemaCatalog catalog(String packageName) {
    return SchemaCatalog.of(compiled.type(packageName + ".Schemas"));
  }

  private Class<?> root(String packageName) {
    for (Catalog.Document document :
        compiled.type(packageName + ".Schemas").getAnnotation(Catalog.class).value()) {
      if (document.uri().equals("schema.json")) {
        return document.type();
      }
    }
    throw new AssertionError();
  }

  @Test
  void everySchemaComesBack() {
    List<String> wrong = new ArrayList<>();
    packages.forEach(
        (c, name) -> {
          Map<String, Object> documents = catalog(name).documents();
          Map<String, Object> expected = new TreeMap<>(c.others());
          expected.put("schema.json", c.schema());
          expected.forEach(
              (uri, schema) -> {
                String before = Json.normalize(schema);
                String after = Json.normalize(documents.get(uri));
                if (!before.equals(after)) {
                  wrong.add(c + " " + uri + "\n  " + before + "\n  " + after);
                }
              });
        });
    assertEquals("", String.join("\n", wrong));
  }

  @Test
  void theRecreatedSchemasGiveTheSuitesAnswers() {
    List<String> wrong = new ArrayList<>();
    packages.forEach(
        (c, name) -> {
          SchemaCatalog catalog = catalog(name);
          for (Suite.Instance i : c.instances()) {
            boolean valid =
                catalog.validator().isValid(catalog.location(root(name)), i.data());
            if (valid != i.valid()) {
              wrong.add(c + " / " + i.description());
            }
          }
        });
    assertEquals("", String.join("\n", wrong));
  }

  /**
   * Reads each of the suite's values, right or wrong. The object must get the suite's answer, and
   * give the value back as it was.
   */
  @Test
  void valuesSurviveTheClasses() {
    Binder binder = Binder.create().checkOnWrite(false);
    Binder checking = Binder.create().checkOnRead(true);
    List<String> wrong = new ArrayList<>();
    int[] count = new int[4];
    packages.forEach(
        (c, name) -> {
          Class<?> type = root(name);
          for (Suite.Instance i : c.instances()) {
            String label = c + " / " + i.description();
            try {
              Object read = binder.read(i.data(), type);
              count[i.valid() ? 0 : 1]++;
              if (binder.validate(read, type).isEmpty() != i.valid()) {
                wrong.add(label + " got the wrong answer: " + binder.validate(read, type));
              }
              Object written = binder.write(read);
              if (!Json.equal(i.data(), written)) {
                wrong.add(label + ": " + Json.write(i.data()) + " became " + Json.write(written));
              }
            } catch (MisfitException e) {
              count[i.valid() ? 2 : 3]++;
              if (strict && i.valid()) {
                wrong.add(label + ": " + e.getMessage() + " " + Json.write(c.schema()));
              }
            } catch (RuntimeException e) {
              wrong.add(label + " threw " + e);
            }
            try {
              checking.read(i.data(), type);
              if (!i.valid()) {
                wrong.add(label + " wasn't refused");
              }
            } catch (SchemaViolationException e) {
              if (i.valid()) {
                wrong.add(label + ": " + e.getMessage());
              }
            } catch (MisfitException e) {
              // Counted above.
            }
          }
        });
    System.out.println(
        "%s, %s types. Read and written: %d valid, %d invalid. Of the wrong kind for the class: %d valid, %d invalid"
            .formatted(
                style, strict ? "strict" : "usual", count[0], count[1], count[2], count[3]));
    assertEquals("", String.join("\n", wrong));
  }

  /**
   * Tries every value in the suite against every schema. Whatever can be read must come out as it
   * went in and get the answer that the JSON gets. What the rules accept can always be read.
   */
  @Test
  void anyValueSurvivesAnyClass() {
    Map<String, Object> values = new TreeMap<>();
    for (Suite.Case c : packages.keySet()) {
      c.instances().forEach(i -> values.put(Json.normalize(i.data()), i.data()));
    }
    Binder binder = Binder.create().checkOnWrite(false);
    List<String> wrong = Collections.synchronizedList(new ArrayList<>());
    Map<String, Integer> count = new ConcurrentSkipListMap<>();
    packages.entrySet().parallelStream().forEach(
        entry -> {
          SchemaCatalog catalog = catalog(entry.getValue());
          Class<?> type = root(entry.getValue());
          for (Object value : values.values()) {
            boolean valid = catalog.validator().isValid(catalog.location(type), value);
            String label = entry.getKey() + " / " + Json.write(value);
            try {
              Object read = binder.read(value, type);
              Object written = binder.write(read);
              if (!Json.equal(value, written)) {
                wrong.add(label + " became " + Json.write(written));
              } else if (binder.validate(read, type).isEmpty() != valid) {
                wrong.add(label + " got the wrong answer");
              }
              count.merge(valid ? "valid" : "invalid", 1, Integer::sum);
            } catch (MisfitException e) {
              count.merge("wrong kind", 1, Integer::sum);
              if (strict && valid) {
                wrong.add(label + ": " + e.getMessage());
              }
              if (!e.getMessage().startsWith("The value")
                  || value instanceof Map && has(type, Property.class)
                  || value instanceof List && has(type, Position.class)) {
                wrong.add(label + " stopped the reading: " + e.getMessage());
              }
            } catch (RuntimeException e) {
              wrong.add(label + " threw " + e);
            }
          }
        });
    System.out.println("Any value in any class: " + count);
    assertEquals("", String.join("\n", wrong.stream().sorted().limit(20).toList()));
  }

  private static boolean has(Class<?> type, Class<? extends Annotation> annotation) {
    return Arrays.stream(type.getDeclaredFields()).anyMatch(f -> f.isAnnotationPresent(annotation));
  }
}
