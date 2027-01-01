package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.annotation.Position;
import com.xiantrimble.schemabindery.annotation.Property;
import com.xiantrimble.schemabindery.annotation.Required;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import com.xiantrimble.schemabindery.generator.Builders;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.MisfitException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import com.xiantrimble.schemabindery.runtime.Violation;
import com.xiantrimble.schemabindery.validation.MatchesSchema;
import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
  private final Builders builders;
  private Compiled compiled;

  RoundTripSuite(boolean strict, Style style) {
    this.strict = strict;
    this.style = style;
    // Each kind of builder with each style, once with the strict types and once with the usual ones.
    this.builders = strict == (style == Style.RECORDS) ? Builders.STAGED : Builders.PLAIN;
  }

  @BeforeAll
  void generate() {
    List<GeneratedFile> files = new ArrayList<>();
    int i = 0;
    for (Suite.Case c : Suite.cases()) {
      String name = "suite.s" + i++;
      try {
        Generator generator =
            new Generator(
                Options.of(name)
                    .withDefaultDraft(c.draft())
                    .withStrictTypes(strict)
                    .withStyle(style)
                    .withBuilders(builders)
                    .withJsonb(true)
                    .withValidation(true));
        c.others().forEach(generator::add);
        files.addAll(generator.add("schema.json", c.schema()).generate());
        packages.put(c, name);
      } catch (RuntimeException e) {
        java.io.StringWriter trace = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(trace));
        failed.add(c + ": " + trace.toString().lines().limit(6).toList());
      }
    }
    // A class of the application's own around each root.
    Map<String, String> roots = new LinkedHashMap<>();
    for (GeneratedFile file : files) {
      Matcher root =
          Pattern.compile("uri = \"schema\\.json\",.*?root = ([\\w.]+)\\.class", Pattern.DOTALL)
              .matcher(file.content());
      if (root.find()) {
        roots.put(file.path().replaceFirst("/[^/]*$", ""), root.group(1));
      }
    }
    roots.forEach(
        (folder, root) ->
            files.add(
                new GeneratedFile(
                    folder + "/Box.java",
                    """
                    package %s;
                    public class Box {
                      public %s one;
                      public java.util.List<%s> several;
                      public java.util.Map<String, %s> named;
                    }
                    """
                        .formatted(folder.replace('/', '.'), root, root, root))));
    roots.forEach(
        (folder, root) ->
            files.add(
                new GeneratedFile(
                    folder + "/Holder.java",
                    "package %s;\nrecord Holder(@%s(%s.class) %s value) {}\n"
                        .formatted(
                            folder.replace('/', '.'),
                            MatchesSchema.class.getName(),
                            root,
                            root))));
    compiled = Compiled.compile(files);
  }

  @Test
  void everySchemaGivesClasses() {
    assertEquals("", String.join("\n", failed));
  }

  @Test
  void everyTypeLeadsBackToItsSchema() {
    List<String> wrong = new ArrayList<>();
    int[] count = new int[1];
    packages.forEach(
        (c, name) -> {
          Map<String, Object> documents = new TreeMap<>(c.others());
          documents.put("schema.json", c.schema());
          List<Class<?>> types =
              compiled.all(name + ".").stream()
                  .filter(type -> !List.of("Holder", "Box").contains(type.getSimpleName()))
                  .toList();
          count[0] += types.size();
          Origins.problems(types, documents).forEach(problem -> wrong.add(c + ": " + problem));
        });
    System.out.println(style + ", classes followed back: " + count[0]);
    assertEquals("", String.join("\n", wrong));
  }

  /** Staged builders ask for each required property that has a member, unless its value is fixed. */
  @Test
  void stagedBuildersAskForWhatIsRequired() throws ReflectiveOperationException {
    List<String> wrong = new ArrayList<>();
    int asked = 0;
    for (var entry : packages.entrySet()) {
      for (Class<?> type : compiled.all(entry.getValue() + ".")) {
        Method start;
        try {
          start = type.getMethod("builder");
        } catch (NoSuchMethodException e) {
          continue;
        }
        Class<?> builder = type.getMethod("toBuilder").getReturnType();
        List<String> stages = new ArrayList<>();
        Class<?> stage = start.getReturnType();
        while (stage != builder) {
          assertEquals(1, stage.getMethods().length);
          stages.add(stage.getMethods()[0].getName());
          stage = stage.getMethods()[0].getReturnType();
        }
        asked += stages.size();
        Required required = type.getAnnotation(Required.class);
        Object empty = start.invoke(null);
        for (Field field : type.getDeclaredFields()) {
          Property property = field.getAnnotation(Property.class);
          if (property == null
              || required == null
              || !List.of(required.value()).contains(property.value())) {
            continue;
          }
          Field held = builder.getDeclaredField(field.getName());
          held.setAccessible(true);
          boolean open = held.get(empty) == null;
          if (stages.contains(field.getName()) != (open && builders == Builders.STAGED)) {
            wrong.add(entry.getKey() + ": " + type.getName() + " and " + field.getName());
          }
        }
      }
    }
    System.out.println(style + ", " + builders + " builders ask for " + asked);
    assertEquals(builders == Builders.STAGED, asked > 0);
    assertEquals("", String.join("\n", wrong));
  }

  /**
   * The same through Jakarta Validation, once as the property of another object and once by itself.
   */
  @Test
  void jakartaValidationGivesTheSuitesAnswers() throws ReflectiveOperationException {
    Binder binder = Binder.create();
    List<String> wrong = new ArrayList<>();
    int count = 0;
    for (var entry : packages.entrySet()) {
      Class<?> type = root(entry.getValue());
      Constructor<?> holder =
          compiled.type(entry.getValue() + ".Holder").getDeclaredConstructor(type);
      holder.setAccessible(true);
      for (Suite.Instance i : entry.getKey().instances()) {
        Object read;
        try {
          read = binder.read(i.data(), type);
        } catch (MisfitException e) {
          continue;
        }
        Object held = holder.newInstance(read);
        for (var validator : Validators.ALL.entrySet()) {
          String label = entry.getKey() + " / " + i.description() + " with " + validator.getKey();
          if (validator.getValue().validate(held).isEmpty() != (i.valid() || read == null)) {
            wrong.add(label + " got the wrong answer");
          }
          if (read != null
              && !type.isInterface()
              && validator.getValue().validate(read).isEmpty() != i.valid()) {
            wrong.add(label + " got the wrong answer by itself");
          }
          count++;
        }
      }
    }
    System.out.println(style + ", checked through Jakarta Validation: " + count);
    assertEquals("", String.join("\n", wrong));
  }

  private SchemaCatalog catalog(String packageName) {
    return SchemaCatalog.of(compiled.type(packageName + ".Schemas"));
  }

  private Class<?> root(String packageName) {
    for (Class<?> each :
        compiled.type(packageName + ".Schemas").getAnnotation(Catalog.class).value()) {
      SchemaDocument document = each.getAnnotation(SchemaDocument.class);
      if (document.uri().equals("schema.json")) {
        return document.root();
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
              if (!Objects.equals(read, rebuilt(read))) {
                wrong.add(label + " isn't the same from its builder");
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

  /** Reads and writes the suite's values as text, through each framework's own mapper. */
  @Test
  void everyFrameworkGivesTheSame() {
    Binder binder = Binder.create().checkOnWrite(false);
    Map<String, Framework> frameworks = Framework.all(binder);
    List<String> wrong = new ArrayList<>();
    Map<String, Integer> count = new TreeMap<>();
    packages.forEach(
        (c, name) -> {
          Class<?> type = root(name);
          for (Suite.Instance i : c.instances()) {
            Object expected;
            try {
              expected = binder.read(i.data(), type);
            } catch (MisfitException e) {
              continue;
            }
            String json = Json.write(i.data());
            frameworks.forEach(
                (framework, mapper) -> {
                  if (!mapper.asksFor(i.data(), type, expected)) {
                    return;
                  }
                  String label = c + " / " + i.description() + " with " + framework;
                  try {
                    Object read = mapper.read(json, type);
                    if (!Objects.equals(expected, read)) {
                      wrong.add(label + " read " + read);
                    }
                    String written = mapper.write(read);
                    if (!Json.equal(i.data(), Json.parse(written))) {
                      wrong.add(label + ": " + json + " became " + written);
                    }
                    count.merge(framework, 1, Integer::sum);
                  } catch (Exception e) {
                    wrong.add(label + " threw " + e);
                  }
                });
          }
        });
    System.out.println(style + ", read and written through frameworks: " + count);
    assertEquals("", String.join("\n", wrong));
  }

  /**
   * Checks the suite's values while the frameworks parse them. That must refuse what a check of the
   * whole value refuses, and give the same objects.
   */
  @Test
  void checkingWhileParsingRefusesTheSame() {
    Binder after = Binder.create().checkOnRead(true);
    List<String> wrong = new ArrayList<>();
    Map<String, Integer> count = new TreeMap<>();
    for (OnViolation onViolation : List.of(OnViolation.FAIL_FAST, OnViolation.FAIL_AT_END)) {
      Map<String, Framework> frameworks = Framework.all(Binder.create(), onViolation);
      packages.forEach(
          (c, name) -> {
            Class<?> type = root(name);
            for (Suite.Instance i : c.instances()) {
              Object expected = result(() -> after.read(i.data(), type));
              String json = Json.write(i.data());
              frameworks.forEach(
                  (framework, mapper) -> {
                    if (!mapper.asksFor(i.data(), type, expected)) {
                      return;
                    }
                    Object actual = result(() -> mapper.read(json, type));
                    // A null never gets to most of the adapters, and they all leave it alone.
                    if (!isSame(i.data() == null && !(actual instanceof Set) ? actual : expected, actual, onViolation)) {
                      wrong.add(
                          "%s / %s with %s, %s: %s"
                              .formatted(c, i.description(), framework, onViolation, actual));
                    }
                    String what = expected instanceof Set ? " refused" : " read";
                    count.merge(framework + what, 1, Integer::sum);
                  });
            }
          });
    }
    System.out.println(style + ", checked while parsing: " + count);
    assertEquals("", String.join("\n", wrong));
  }

  private interface Attempt {
    Object run() throws Exception;
  }

  /** The object, or the set of broken rules. The set is empty if something else is wrong. */
  private static Object result(Attempt attempt) {
    try {
      return attempt.run();
    } catch (Exception e) {
      List<Violation> violations = Framework.violations(e);
      return violations == null ? Set.of() : Set.copyOf(violations);
    }
  }

  private static boolean isSame(Object expected, Object actual, OnViolation onViolation) {
    return onViolation == OnViolation.FAIL_FAST && expected instanceof Set<?> all && !all.isEmpty()
        ? actual instanceof Set<?> one && one.size() == 1
        : Objects.equals(expected, actual);
  }

  /** The same for objects inside a class of the application's own, in a field, a list and a map. */
  @Test
  void objectsInsideOtherClassesAreTheSame() {
    List<String> wrong = new ArrayList<>();
    Map<String, Integer> count = new TreeMap<>();
    for (OnViolation onViolation : OnViolation.values()) {
      Binder after = Binder.create().checkOnRead(onViolation != OnViolation.REPORT);
      Map<String, Framework> frameworks = Framework.all(Binder.create(), onViolation);
      packages.forEach(
          (c, name) -> {
            Class<?> type = root(name);
            Class<?> box = compiled.type(name + ".Box");
            for (Suite.Instance i : c.instances()) {
              Object expected = result(() -> after.read(i.data(), type));
              if (i.data() == null) {
                continue;
              }
              String json = Json.write(i.data());
              // Something follows each, which is only read right if the adapter stops in time.
              String inside =
                  "{\"one\":%s,\"several\":[%s,%s],\"named\":{\"a\":%s,\"b\":%s}}"
                      .formatted(json, json, json, json, json);
              frameworks.forEach(
                  (framework, mapper) -> {
                    if (!mapper.asksInside(i.data(), type, expected)) {
                      return;
                    }
                    Object actual =
                        result(
                            () -> {
                              Object read = mapper.read(inside, box);
                              List<Object> all = new ArrayList<>();
                              all.add(box.getField("one").get(read));
                              all.addAll((List<?>) box.getField("several").get(read));
                              all.addAll(((Map<?, ?>) box.getField("named").get(read)).values());
                              return all;
                            });
                    Object all =
                        expected instanceof Set ? expected : Collections.nCopies(5, expected);
                    if (!isSame(all, actual, onViolation)) {
                      wrong.add(
                          "%s / %s with %s, %s: %s"
                              .formatted(c, i.description(), framework, onViolation, actual));
                    }
                    count.merge(framework, 1, Integer::sum);
                  });
            }
          });
    }
    System.out.println(style + ", read inside other classes: " + count);
    assertEquals("", String.join("\n", wrong.stream().limit(20).toList()));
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
              } else if (!Json.equal(value, binder.write(rebuilt(read)))) {
                wrong.add(label + " isn't the same from its builder");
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

  /** The same object once more, from its builder if it has one. */
  private static Object rebuilt(Object value) {
    if (value == null) {
      return null;
    }
    try {
      Object builder = value.getClass().getMethod("toBuilder").invoke(value);
      return builder.getClass().getMethod("build").invoke(builder);
    } catch (NoSuchMethodException e) {
      return value;
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  private static boolean has(Class<?> type, Class<? extends Annotation> annotation) {
    return Arrays.stream(type.getDeclaredFields()).anyMatch(f -> f.isAnnotationPresent(annotation));
  }
}
