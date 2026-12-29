package com.xiantrimble.jsonschema.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.xiantrimble.jsonschema.annotation.Catalog;
import com.xiantrimble.jsonschema.generator.GeneratedFile;
import com.xiantrimble.jsonschema.generator.Generator;
import com.xiantrimble.jsonschema.generator.Options;
import com.xiantrimble.jsonschema.runtime.Binder;
import com.xiantrimble.jsonschema.runtime.Json;
import com.xiantrimble.jsonschema.runtime.MisfitException;
import com.xiantrimble.jsonschema.runtime.SchemaCatalog;
import com.xiantrimble.jsonschema.runtime.SchemaViolationException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
  private Compiled compiled;

  RoundTripSuite(boolean strict) {
    this.strict = strict;
  }

  @BeforeAll
  void generate() {
    List<GeneratedFile> files = new ArrayList<>();
    int i = 0;
    for (Suite.Case c : Suite.cases()) {
      String name = "suite.s" + i++;
      try {
        Generator generator = new Generator(Options.of(name).withDefaultDraft(c.draft()).withStrictTypes(strict));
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

  @Test
  void valuesSurviveTheClasses() {
    Binder binder = Binder.create();
    List<String> wrong = new ArrayList<>();
    Map<String, Integer> misfits = new TreeMap<>();
    int[] count = new int[3];
    packages.forEach(
        (c, name) -> {
          Class<?> type = root(name);
          for (Suite.Instance i : c.instances()) {
            String label = c + " / " + i.description();
            try {
              Object read = binder.read(i.data(), type);
              if (!i.valid()) {
                wrong.add(label + " was read, though it is invalid");
                continue;
              }
              Object written = binder.write(read);
              if (!Json.equal(i.data(), written)) {
                wrong.add(label + ": " + Json.write(i.data()) + " became " + Json.write(written));
              }
              count[0]++;
            } catch (SchemaViolationException e) {
              if (i.valid()) {
                wrong.add(label + ": " + e.getMessage());
              }
              count[1]++;
            } catch (MisfitException e) {
              count[2]++;
              misfits.merge(c.file(), 1, Integer::sum);
            } catch (RuntimeException e) {
              wrong.add(label + " threw " + e);
            }
          }
        });
    System.out.println(
        (strict ? "Strict" : "Usual") + " types. Read and written: " + count[0] + ", refused as invalid: " + count[1]
            + ", valid but no fit for the class: " + count[2] + " " + misfits);
    assertEquals("", String.join("\n", wrong));
    if (strict) {
      assertEquals(Map.of(), misfits);
    }
  }
}
