package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.MisfitException;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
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
              if (strict) {
                wrong.add(label + ": " + e.getMessage() + " " + Json.write(c.schema()));
              }
            } catch (RuntimeException e) {
              wrong.add(label + " threw " + e);
            }
          }
        });
    System.out.println(
        style + (strict ? ", strict" : ", usual") + " types. Read and written: " + count[0] + ", refused as invalid: " + count[1]
            + ", valid but no fit for the class: " + count[2] + " " + misfits);
    assertEquals("", String.join("\n", wrong));
  }

  /**
   * Tries every value in the suite against every schema. Whatever the checks accept must fit the
   * Java types, and come out as it went in.
   */
  @Test
  void acceptedValuesAlwaysFit() {
    Map<String, Object> values = new TreeMap<>();
    for (Suite.Case c : packages.keySet()) {
      c.instances().forEach(i -> values.put(Json.normalize(i.data()), i.data()));
    }
    Binder binder = Binder.create().checkOnRead(false).checkOnWrite(false);
    List<String> wrong = java.util.Collections.synchronizedList(new ArrayList<>());
    java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();
    packages.entrySet().parallelStream().forEach(
        entry -> {
          SchemaCatalog catalog = catalog(entry.getValue());
          Class<?> type = root(entry.getValue());
          for (Object value : values.values()) {
            if (!catalog.validator().isValid(catalog.location(type), value)) {
              continue;
            }
            count.incrementAndGet();
            String label = entry.getKey() + " / " + Json.write(value);
            try {
              Object written = binder.write(binder.read(value, type));
              if (!Json.equal(value, written)) {
                wrong.add(label + " became " + Json.write(written));
              }
            } catch (MisfitException e) {
              if (strict) {
                wrong.add(label + ": " + e.getMessage());
              }
            } catch (RuntimeException e) {
              wrong.add(label + " threw " + e);
            }
          }
        });
    System.out.println("Accepted and tried: " + count + " of " + values.size() + " values");
    assertEquals("", String.join("\n", wrong.stream().sorted().limit(20).toList()));
  }
}
