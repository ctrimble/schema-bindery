package com.xiantrimble.schemabindery.site;

import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.annotation.JsonSchema;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import com.xiantrimble.schemabindery.generator.Builders;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.MisfitException;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Runs the generator over every example of the site and writes what came out as one JSON file.
 *
 * <p>An example is a folder with schema documents and an optional {@code example.txt} of settings,
 * {@code values.txt} of JSON values, and {@code use.java} or {@code use.mutable.java} and {@code
 * use.records.java} with code that uses the classes, and {@code fails.java} with code that the compiler
 * has to refuse. This stops with an error, and with it the
 * site's build, when a schema gives no classes, the classes or the code don't compile, a schema
 * doesn't come back equal, a type doesn't lead to its schema, or a value doesn't do what the example
 * says.
 */
public final class Examples {
  private static final String PACKAGE = "com.example";

  /** The line that starts a step in the code of an example. */
  private static final Pattern STEP = Pattern.compile("(?m)^//// (\\w+)$");

  /** What the program prints where a step starts. */
  private static final String MARK = "@@step ";

  private static final String IMPORTS =
      """
      import com.xiantrimble.schemabindery.annotation.*;
      import com.xiantrimble.schemabindery.jackson3.SchemaModule;
      import com.xiantrimble.schemabindery.runtime.*;
      import jakarta.validation.ConstraintViolation;
      import jakarta.validation.Validation;
      import jakarta.validation.Validator;
      import java.math.*;
      import java.util.*;
      import tools.jackson.core.JacksonException;
      import tools.jackson.databind.json.JsonMapper;
      """;

  private Examples() {}

  /** Takes the folder with the examples and the file to write. */
  public static void main(String[] args) throws Exception {
    Path examples = Path.of(args[0]).normalize();
    Path target = Path.of(args[1]).normalize();
    Map<String, Object> out = new TreeMap<>();
    List<String> problems = new ArrayList<>();
    try (Stream<Path> folders = Files.list(examples)) {
      for (Path folder : folders.filter(Files::isDirectory).sorted().toList()) {
        String name = folder.getFileName().toString();
        try {
          out.put(name, example(folder));
        } catch (Exception | LinkageError e) {
          problems.add("Example " + name + ": " + e.getMessage());
        }
      }
    }
    if (!problems.isEmpty()) {
      throw new IllegalStateException(String.join("\n\n", problems));
    }
    Files.createDirectories(target.getParent());
    Files.writeString(target, Json.writePretty(out));
    Files.writeString(target.resolveSibling("usage.json"), Json.writePretty(Map.of("text", usage())));
    System.out.println("Ran the generator over " + out.size() + " examples, in both styles");
  }

  private static Map<String, Object> example(Path folder) throws Exception {
    Map<String, String> settings = settings(folder.resolve("example.txt"));
    Map<String, String> schemas = new TreeMap<>();
    try (Stream<Path> files = Files.walk(folder)) {
      for (Path file : files.filter(f -> f.toString().endsWith(".json")).toList()) {
        schemas.put(
            folder.relativize(file).toString().replace('\\', '/'), Files.readString(file).strip());
      }
    }
    List<String> order = new ArrayList<>(words(settings.get("order")));
    schemas.keySet().stream().filter(s -> !order.contains(s)).forEach(order::add);

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("title", settings.get("title"));
    out.put(
        "schemas",
        order.stream().map(s -> Map.<String, Object>of("name", s, "text", schemas.get(s))).toList());
    Map<String, Object> styles = new LinkedHashMap<>();
    for (Style style : Style.values()) {
      styles.put(style.name().toLowerCase(), style(folder, settings, schemas, order, style));
    }
    out.put("styles", styles);
    Object first = values(styles, "mutable");
    if (!first.equals(values(styles, "records"))) {
      throw new IllegalStateException("The styles disagree about the values");
    }
    out.put("values", first);
    return out;
  }

  private static Object values(Map<String, Object> styles, String style) {
    return ((Map<?, ?>) styles.get(style)).remove("values");
  }

  private static Map<String, Object> style(
      Path folder,
      Map<String, String> settings,
      Map<String, String> schemas,
      List<String> order,
      Style style)
      throws Exception {
    Options options =
        Options.of(PACKAGE)
            .withStyle(style)
            .withStrictTypes(Boolean.parseBoolean(settings.get("strict")))
            .withValidation(Boolean.parseBoolean(settings.get("validation")));
    if (settings.containsKey("draft")) {
      options = options.withDefaultDraft(Draft.valueOf(settings.get("draft")));
    }
    if (settings.containsKey("builders")) {
      options = options.withBuilders(Builders.valueOf(settings.get("builders").toUpperCase()));
    }
    Generator generator = new Generator(options);
    schemas.forEach(generator::add);
    List<String> conflicts =
        generator.conflicts().stream().map(conflict -> "Warning: " + conflict).toList();
    if (conflicts.isEmpty() == Boolean.parseBoolean(settings.get("conflicts"))) {
      throw new IllegalStateException("Conflicts, which isn't what it says: " + conflicts);
    }
    Map<String, String> generated = new TreeMap<>();
    for (GeneratedFile file : generator.generate()) {
      generated.put(file.path(), file.content());
    }

    Compiled classes = Compiled.compile(generated, classPath());
    Class<?> catalog = classes.loadClass(PACKAGE + ".Schemas");
    List<Class<?>> documents = List.of(catalog.getAnnotation(Catalog.class).value());
    Map<String, Object> recreated = SchemaCatalog.of(catalog).documents();
    schemas.forEach(
        (name, text) -> {
          if (!Json.normalize(Json.parse(text)).equals(Json.normalize(recreated.get(name)))) {
            throw new IllegalStateException(name + " doesn't come back equal");
          }
        });

    for (Class<?> document : documents) {
      Object schema = Json.parse(schemas.get(document.getAnnotation(SchemaDocument.class).uri()));
      for (Class<?> type : document.getDeclaredClasses()) {
        trace(type, schema);
      }
    }

    Set<String> hidden = words(settings.get("hide"));
    Set<String> kept = words(settings.get("keep"));
    List<Object> files = new ArrayList<>();
    Map<String, String> paths = new LinkedHashMap<>();
    for (String schema : order) {
      paths.put(document(documents, schema).getName().replace('.', '/') + ".java", schema);
    }
    generated.keySet().forEach(path -> paths.putIfAbsent(path, ""));
    for (String path : paths.keySet()) {
      Map<String, Object> file = new LinkedHashMap<>();
      file.put("path", path);
      file.put("full", generated.get(path).strip());
      if (!path.endsWith("/Schemas.java")) {
        file.put("short", Trim.trim(generated.get(path), hidden, kept));
      }
      files.add(file);
    }

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("files", files);
    out.put("warnings", conflicts);
    String use = use(folder, style);
    if (use != null) {
      String imports = imports(use, catalog, documents);
      Map<String, String> sources = new TreeMap<>(generated);
      sources.put("com/example/Use.java", program(imports, use));
      String output = run(Compiled.compile(sources, classPath()).loadClass(PACKAGE + ".Use"));
      out.put("use", steps(imports + "\n\n" + use, output));
    }
    Path fails = folder.resolve("fails.java");
    if (Files.exists(fails)) {
      out.put(
          "fails", refused(Files.readString(fails).strip(), generated, catalog, documents));
    }
    Path values = folder.resolve("values.txt");
    List<Object> read = new ArrayList<>();
    if (Files.exists(values)) {
      Class<?> root =
          document(documents, order.get(0)).getAnnotation(SchemaDocument.class).root();
      for (String line : Files.readAllLines(values)) {
        if (!line.isBlank()) {
          read.add(value(line, root));
        }
      }
    }
    out.put("values", read);
    return out;
  }

  /**
   * Reads a value. The line starts with + if it follows the schema, with - if it breaks a rule, and
   * with ! if there is no object to make of it.
   */
  private static Map<String, Object> value(String line, Class<?> type) {
    String text = line.substring(1).strip();
    Object json = Json.parse(text);
    Binder binder = Binder.create().checkOnWrite(false);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("json", text);
    Object read;
    try {
      read = binder.read(json, type);
    } catch (MisfitException e) {
      if (line.charAt(0) != '!') {
        throw new IllegalStateException("Can't be read: " + text + "\n" + e.getMessage(), e);
      }
      out.put("result", "unreadable");
      out.put("problems", List.of(Map.of("at", "", "message", e.getMessage())));
      return out;
    }
    if (!Json.normalize(json).equals(Json.normalize(binder.write(read)))) {
      throw new IllegalStateException("Changed by reading and writing: " + text);
    }
    List<Violation> violations = binder.validate(read);
    char expected = violations.isEmpty() ? '+' : '-';
    if (line.charAt(0) != expected) {
      throw new IllegalStateException("Should be " + expected + ": " + line + "\n" + violations);
    }
    out.put("result", violations.isEmpty() ? "fits" : "broken");
    out.put(
        "problems",
        violations.stream()
            .map(v -> (Object) Map.of("at", v.at(), "rule", v.rule(), "message", v.message()))
            .toList());
    return out;
  }

  /** Code that must not compile, and what the compiler says about it. */
  private static Object refused(
      String code, Map<String, String> generated, Class<?> catalog, List<Class<?>> documents)
      throws IOException {
    Map<String, String> sources = new TreeMap<>(generated);
    sources.put("com/example/Use.java", program(imports(code, catalog, documents), code));
    try {
      Compiled.compile(sources, classPath());
    } catch (Compiled.Refused e) {
      return Map.of("code", code, "output", e.first.strip());
    }
    throw new IllegalStateException("This compiles, but must not: " + code);
  }

  private static String use(Path folder, Style style) throws IOException {
    for (String name : List.of("use." + style.name().toLowerCase() + ".java", "use.java")) {
      Path file = folder.resolve(name);
      if (Files.exists(file)) {
        return Files.readString(file).strip();
      }
    }
    return null;
  }

  /**
   * Follows a type and those inside it to the schemas they were made from, the way the site says
   * that a reader can.
   */
  private static void trace(Class<?> type, Object document) {
    if (Set.of("Builder", "Stages").contains(type.getSimpleName())) {
      return;
    }
    JsonSchema made = type.getAnnotation(JsonSchema.class);
    if (made == null) {
      throw new IllegalStateException(type.getName() + " doesn't say which schema it comes from");
    }
    find(document, made.at(), type);
    for (Class<?> inner : type.getDeclaredClasses()) {
      trace(inner, document);
    }
  }

  /** Follows a JSON Pointer. */
  private static void find(Object document, String pointer, Class<?> type) {
    Object at = document;
    for (String step : pointer.isEmpty() ? new String[0] : pointer.substring(1).split("/", -1)) {
      String key = step.replace("~1", "/").replace("~0", "~");
      if (at instanceof Map<?, ?> object) {
        at = object.get(key);
      } else if (at instanceof List<?> list && key.matches("\\d+")) {
        at = Integer.parseInt(key) < list.size() ? list.get(Integer.parseInt(key)) : null;
      } else {
        at = null;
      }
      if (at == null) {
        throw new IllegalStateException(type.getName() + " points to nothing: " + pointer);
      }
    }
  }

  /** The class around everything that was made from a document. */
  private static Class<?> document(List<Class<?>> documents, String uri) {
    return documents.stream()
        .filter(d -> d.getAnnotation(SchemaDocument.class).uri().equals(uri))
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("No class for " + uri));
  }

  /** The imports of the generated classes that some code names. */
  private static String imports(String use, Class<?> catalog, List<Class<?>> documents) {
    return Stream.concat(
            Stream.of(catalog),
            documents.stream().flatMap(document -> Stream.of(document.getDeclaredClasses())))
        .filter(type -> Pattern.compile("\\b" + type.getSimpleName() + "\\b").matcher(use).find())
        .map(type -> "import " + type.getCanonicalName() + ";")
        .sorted()
        .collect(Collectors.joining("\n"));
  }

  private static String program(String imports, String use) {
    return "package "
        + PACKAGE
        + ";\n"
        + imports
        + "\n"
        + IMPORTS
        + "class Use {\n"
        + "  static final JsonMapper mapper =\n"
        + "      JsonMapper.builder().addModule(new SchemaModule()).build();\n"
        + "  public static void main(String[] args) throws Exception {\n"
        + STEP.matcher(use).replaceAll("System.out.println(\"" + MARK + "$1\");")
        + "\n  }\n}\n";
  }

  /**
   * Splits an example's code, and what it prints, into its steps. The imports go with the first
   * one. Code without steps is one step without a name.
   */
  private static List<Object> steps(String code, String output) {
    String[] codes = STEP.split(code);
    String[] outputs = output.split(MARK + ".*\\R?", -1);
    if (codes.length != outputs.length) {
      throw new IllegalStateException("A step of the code doesn't run once");
    }
    if (codes.length == 1) {
      return List.of(Map.of("code", code, "output", output));
    }
    List<Object> steps = new ArrayList<>();
    List<String> names = STEP.matcher(code).results().map(step -> step.group(1)).toList();
    for (int i = 1; i < codes.length; i++) {
      String own = codes[i].strip();
      steps.add(
          Map.of(
              "name", names.get(i - 1),
              "code", i == 1 ? codes[0].strip() + "\n\n" + own : own,
              "output", outputs[i].strip()));
    }
    return steps;
  }

  /** Runs the code of an example and returns what it prints. */
  private static String run(Class<?> program) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    PrintStream before = System.out;
    try (PrintStream capture = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
      System.setOut(capture);
      var main = program.getDeclaredMethod("main", String[].class);
      main.setAccessible(true);
      main.invoke(null, (Object) new String[0]);
    } catch (InvocationTargetException e) {
      throw new IllegalStateException("The code fails: " + e.getCause(), e.getCause());
    } finally {
      System.setOut(before);
    }
    return bytes.toString(StandardCharsets.UTF_8).strip();
  }

  /** What the generator's command line says about itself. */
  private static String usage() throws IOException, InterruptedException {
    Process process =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                classPath(),
                "com.xiantrimble.schemabindery.generator.Main",
                "--help")
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    String text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    if (process.waitFor() != 0 || text.isBlank()) {
      throw new IllegalStateException("The generator's --help doesn't work");
    }
    return text.strip();
  }

  /** What a project needs to compile and run generated classes. */
  static String classPath() {
    return classPath(
        Generator.class,
        Catalog.class,
        Json.class,
        com.xiantrimble.schemabindery.jackson3.SchemaModule.class,
        tools.jackson.databind.json.JsonMapper.class,
        tools.jackson.core.JsonParser.class,
        com.xiantrimble.schemabindery.validation.MatchesSchema.class,
        jakarta.validation.Validation.class,
        com.fasterxml.jackson.annotation.JsonProperty.class);
  }

  /** The places that some classes come from. */
  static String classPath(Class<?>... types) {
    return Stream.of(types)
        .map(Examples::home)
        .distinct()
        .collect(Collectors.joining(java.io.File.pathSeparator));
  }

  private static String home(Class<?> type) {
    CodeSource source = type.getProtectionDomain().getCodeSource();
    try {
      return Path.of(source.getLocation().toURI()).toString();
    } catch (java.net.URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Map<String, String> settings(Path file) throws IOException {
    Map<String, String> out = new LinkedHashMap<>();
    for (String line : Files.readAllLines(file)) {
      int colon = line.indexOf(':');
      if (colon > 0) {
        out.put(line.substring(0, colon).strip(), line.substring(colon + 1).strip());
      }
    }
    return out;
  }

  private static Set<String> words(String text) {
    return text == null || text.isBlank()
        ? Set.of()
        : new LinkedHashSet<>(List.of(text.split("[,\\s]+")));
  }
}
