package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.MisfitException;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Puts each schema of the official suite in a module, and schemas that refer to it and build on it in
 * another. They must give the suite's answers too.
 */
class LinkedSuiteTest {
  private static final Object REFERS =
      Json.parse(
          """
          {"properties":{"one":{"$ref":"schema.json"},
            "many":{"type":"array","items":{"$ref":"schema.json"}}}}""");
  private static final Object BUILDS =
      Json.parse("{\"allOf\":[{\"$ref\":\"schema.json\"}]}");

  @ParameterizedTest
  @EnumSource(Style.class)
  void theOtherModuleGivesTheSuitesAnswers(Style style) {
    List<Suite.Case> cases = Suite.cases();
    List<String> wrong = new ArrayList<>();
    List<GeneratedFile> files = new ArrayList<>();
    for (int i = 0; i < cases.size(); i++) {
      Suite.Case c = cases.get(i);
      Generator generator =
          new Generator(
              Options.of("first.s" + i)
                  .withDefaultDraft(c.draft())
                  .withStyle(style)
                  .withSharedInterfaces(true));
      c.others().forEach(generator::add);
      files.addAll(generator.add("schema.json", c.schema()).generate());
    }
    Compiled first = Compiled.compile(files);

    files = new ArrayList<>();
    List<Integer> done = new ArrayList<>();
    for (int i = 0; i < cases.size(); i++) {
      try {
        files.addAll(
            new Generator(
                    Options.of("second.s" + i)
                        .withDefaultDraft(cases.get(i).draft())
                        .withStyle(style))
                .use(first.type("first.s" + i + ".Schemas"))
                .add("refers.json", REFERS)
                .add("builds.json", BUILDS)
                .generate());
        done.add(i);
      } catch (RuntimeException e) {
        wrong.add(cases.get(i) + ": " + e);
      }
    }
    Compiled second = Compiled.compile(files, first);

    Binder binder = Binder.create().checkOnWrite(false);
    int values = 0;
    int shared = 0;
    for (int i : done) {
      Suite.Case c = cases.get(i);
      Class<?> catalog = second.type("second.s" + i + ".Schemas");
      Map<String, Object> originals =
          new TreeMap<>(Map.of("refers.json", REFERS, "builds.json", BUILDS));
      Origins.problems(second.all("second.s" + i + "."), originals)
          .forEach(problem -> wrong.add(c + ": " + problem));
      assertEquals(
          Json.normalize(originals),
          Json.normalize(new TreeMap<>(SchemaCatalog.of(catalog).documents())));
      Class<?> builds = root(catalog, "builds.json");
      shared += builds.getInterfaces().length;
      for (Suite.Instance instance : c.instances()) {
        Map<String, Object> around = new TreeMap<>();
        around.put("one", instance.data());
        around.put("many", new ArrayList<>(java.util.Collections.singletonList(instance.data())));
        check(binder, root(catalog, "refers.json"), around, c, instance, wrong);
        check(binder, builds, instance.data(), c, instance, wrong);
        values += 2;
      }
    }
    System.out.println(
        "Checked " + values + " values across modules, " + shared + " shared interfaces");
    assertEquals("", String.join("\n", wrong));
    assertTrue(shared > 50);
  }

  private static void check(
      Binder binder,
      Class<?> type,
      Object json,
      Suite.Case c,
      Suite.Instance instance,
      List<String> wrong) {
    String about = c + ", " + instance.description() + ", as " + type.getSimpleName() + ": ";
    try {
      Object value = binder.read(json, type);
      if (!Json.normalize(json).equals(Json.normalize(binder.write(value)))) {
        wrong.add(about + "came back as " + Json.write(binder.write(value)));
      }
      boolean valid =
          value == null
              ? SchemaCatalog.containing(type)
                  .validator()
                  .isValid(SchemaCatalog.containing(type).location(type), null)
              : binder.validate(value, type).isEmpty();
      if (valid != instance.valid()) {
        wrong.add(about + "is " + (valid ? "valid" : "not valid"));
      }
    } catch (MisfitException e) {
      // The usual types leave some values out. RoundTripSuite says which.
    }
  }

  private static Class<?> root(Class<?> catalog, String uri) {
    for (Class<?> document : catalog.getAnnotation(Catalog.class).value()) {
      SchemaDocument about = document.getAnnotation(SchemaDocument.class);
      if (about.uri().equals(uri)) {
        return about.root();
      }
    }
    throw new AssertionError("No " + uri);
  }
}
