package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.annotation.Draft;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import javax.lang.model.SourceVersion;

/**
 * Something that can be chosen about a run of the generator, by the same name wherever it is run.
 * The command line and the Maven plugin both offer all of these.
 */
public enum Setting {
  /** The package of the classes. */
  PACKAGE(
      "packageName",
      "--package",
      "<name>",
      "package of the classes (required)",
      (settings, value) -> {
        if (!SourceVersion.isName(value)) {
          throw new IllegalArgumentException("\"" + value + "\" can't be the name of a package");
        }
        Options o = settings.options();
        return settings.with(
            new Options(
                value,
                o.defaultDraft(),
                o.jackson(),
                o.jsonb(),
                o.strictTypes(),
                o.style(),
                o.validation(),
                o.builders(),
                o.sharedInterfaces()));
      }),
  /** The packages of classes that were generated elsewhere. */
  USES(
      "uses",
      "--uses",
      "<packages>",
      "packages of classes that were generated before, for the schemas that these refer to, with"
          + " commas between them",
      (settings, value) ->
          new Settings(settings.options(), settings.failOnConflict(), packages(value))),
  /** The version of documents without {@code $schema}. */
  DRAFT(
      "draft",
      "--draft",
      "<version>",
      "version of documents without $schema: 4, 6, 7, 2019-09 or 2020-12 (default: 2020-12)",
      (settings, value) -> settings.with(settings.options().withDefaultDraft(draft(value)))),
  /** Whether the classes have Jackson's own annotations. */
  JACKSON(
      "jackson",
      "--no-jackson",
      null,
      "leave out Jackson's own annotations",
      (settings, value) -> settings.with(settings.options().withJackson(isTrue(value)))),
  /** Whether JSON-B can find the adapter for the classes. */
  JSONB(
      "jsonb",
      "--jsonb",
      null,
      "have the classes implement SchemaValue, which JSON-B needs to read and write them",
      (settings, value) -> settings.with(settings.options().withJsonb(isTrue(value)))),
  /** Whether the classes have the constraint for Jakarta Validation. */
  VALIDATION(
      "validation",
      "--validation",
      null,
      "add the constraint that lets Jakarta Validation check the classes",
      (settings, value) -> settings.with(settings.options().withValidation(isTrue(value)))),
  /** Mutable classes or records. */
  STYLE(
      "style",
      "--style",
      "<style>",
      "mutable, for classes with getters and setters, or records (default: mutable)",
      (settings, value) -> settings.with(settings.options().withStyle(style(value)))),
  /** Which builders the classes come with. */
  BUILDERS(
      "builders",
      "--builders",
      "<kind>",
      "none, plain, for builders that take the properties in any order, or staged, for builders that"
          + " ask for the required ones first (default: plain for records, none for mutable"
          + " classes)",
      (settings, value) -> settings.with(settings.options().withBuilders(builders(value)))),
  /** Whether every class that others can build on has an interface. */
  SHARED_INTERFACES(
      "sharedInterfaces",
      "--shared-interfaces",
      null,
      "give the class of every document and definition an interface, such as PersonLike, that"
          + " classes generated elsewhere can share",
      (settings, value) ->
          settings.with(settings.options().withSharedInterfaces(isTrue(value)))),
  /** Whether conflicts are errors. */
  FAIL_ON_CONFLICT(
      "failOnConflict",
      "--fail-on-conflict",
      null,
      "write nothing if a schema or a property can never match, and fail."
          + " Without it, conflicts are warnings",
      (settings, value) -> new Settings(settings.options(), isTrue(value), settings.uses())),
  /** Whether every value a schema allows must fit the Java type. */
  STRICT_TYPES(
      "strictTypes",
      "--strict-types",
      null,
      "make every value a schema allows fit the Java type, even if that gives Object where a class"
          + " would do",
      (settings, value) -> settings.with(settings.options().withStrictTypes(isTrue(value))));

  private final String parameter;
  private final String flag;
  private final String placeholder;
  private final String help;
  private final BiFunction<Settings, String, Settings> change;

  Setting(
      String parameter,
      String flag,
      String placeholder,
      String help,
      BiFunction<Settings, String, Settings> change) {
    this.parameter = parameter;
    this.flag = flag;
    this.placeholder = placeholder;
    this.help = help;
    this.change = change;
  }

  /** Its name in a build file. */
  public String parameter() {
    return parameter;
  }

  /** Its name on the command line. */
  public String flag() {
    return flag;
  }

  /** Whether a value follows the flag, or the flag says it all. */
  boolean takesValue() {
    return placeholder != null;
  }

  String placeholder() {
    return placeholder;
  }

  String help() {
    return help;
  }

  /** The value that a flag without one stands for. */
  String flagValue() {
    return flag.startsWith("--no-") ? "false" : "true";
  }

  Settings apply(Settings settings, String value) {
    return change.apply(settings, value);
  }

  private static List<String> packages(String text) {
    List<String> out = new ArrayList<>();
    for (String name : text.split(",")) {
      if (!SourceVersion.isName(name.strip())) {
        throw new IllegalArgumentException("\"" + name.strip() + "\" can't be the name of a package");
      }
      out.add(name.strip());
    }
    return List.copyOf(out);
  }

  private static boolean isTrue(String text) {
    return switch (text) {
      case "true" -> true;
      case "false" -> false;
      default -> throw new IllegalArgumentException("Use true or false, not " + text);
    };
  }

  private static Style style(String text) {
    return switch (text) {
      case "mutable" -> Style.MUTABLE;
      case "records" -> Style.RECORDS;
      default ->
          throw new IllegalArgumentException(
              "There is no style " + text + ". Use mutable or records");
    };
  }

  private static Builders builders(String text) {
    return switch (text) {
      case "none" -> Builders.NONE;
      case "plain" -> Builders.PLAIN;
      case "staged" -> Builders.STAGED;
      default ->
          throw new IllegalArgumentException(
              "There are no " + text + " builders. Use none, plain or staged");
    };
  }

  private static Draft draft(String text) {
    return switch (text) {
      case "4" -> Draft.DRAFT_4;
      case "6" -> Draft.DRAFT_6;
      case "7" -> Draft.DRAFT_7;
      case "2019-09" -> Draft.DRAFT_2019_09;
      case "2020-12" -> Draft.DRAFT_2020_12;
      default ->
          throw new IllegalArgumentException(
              "There is no version " + text + ". Use 4, 6, 7, 2019-09 or 2020-12");
    };
  }
}
