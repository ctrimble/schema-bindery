package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.runtime.JsonException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Runs the generator from the command line. */
public final class Main {
  private static final String USAGE =
      """
      Generates Java classes from JSON Schema documents.

      Usage: schema-bindery [options] <folder>

        --package <name>   package of the classes (required)
        --output <folder>  where the source goes (default: generated-sources)
        --draft <version>  version of documents without $schema: 4, 6, 7, 2019-09 or 2020-12
                           (default: 2020-12)
        --no-jackson       leave out Jackson's own annotations
        --validation       add the constraint that lets Jakarta Validation check the classes
        --style <style>    mutable, for classes with getters and setters, or records
                           (default: mutable)
        --fail-on-conflict write nothing if a schema or a property can never match, and exit with 1.
                           Without it, conflicts are warnings
        --strict-types     make every value a schema allows fit the Java type, even if that gives
                           Object where a class would do

      Reads every .json file under the folder. References between the files are paths relative to
      each other, or the documents' own addresses.
      """;

  private Main() {}

  /** Runs the generator and sets the exit code. */
  public static void main(String[] args) {
    System.exit(run(args));
  }

  static int run(String[] args) {
    String packageName = null;
    Path output = Path.of("generated-sources");
    Path input = null;
    Draft draft = Draft.DRAFT_2020_12;
    boolean jackson = true;
    boolean strict = false;
    boolean validation = false;
    boolean failOnConflict = false;
    Style style = Style.MUTABLE;
    try {
      for (int i = 0; i < args.length; i++) {
        switch (args[i]) {
          case "--package" -> packageName = next(args, i++);
          case "--output" -> output = Path.of(next(args, i++));
          case "--draft" -> draft = draft(next(args, i++));
          case "--no-jackson" -> jackson = false;
          case "--style" -> style = style(next(args, i++));
          case "--strict-types" -> strict = true;
          case "--validation" -> validation = true;
          case "--fail-on-conflict" -> failOnConflict = true;
          case "--help" -> {
            System.out.println(USAGE);
            return 0;
          }
          default -> {
            if (args[i].startsWith("--") || input != null) {
              throw new IllegalArgumentException("Don't know what to do with " + args[i]);
            }
            input = Path.of(args[i]);
          }
        }
      }
      if (packageName == null || input == null) {
        throw new IllegalArgumentException("A package and a folder are needed");
      }
    } catch (IllegalArgumentException e) {
      System.err.println(e.getMessage() + "\n\n" + USAGE);
      return 2;
    }
    try {
      boolean failing = failOnConflict;
      Generator generator =
          new Generator(new Options(packageName, draft, jackson, strict, style, validation));
      try (Stream<Path> files = Files.walk(input)) {
        for (Path file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
          String name = input.relativize(file).toString().replace('\\', '/');
          try {
            generator.add(name, Files.readString(file));
          } catch (JsonException e) {
            throw new JsonException(name + ": " + e.getMessage(), e);
          }
        }
      }
      List<Conflict> conflicts = generator.conflicts();
      conflicts.forEach(
          conflict -> System.err.println((failing ? "Error: " : "Warning: ") + conflict));
      if (failing && !conflicts.isEmpty()) {
        return 1;
      }
      List<GeneratedFile> generated = generator.generate();
      for (GeneratedFile file : generated) {
        Path target = output.resolve(file.path());
        Files.createDirectories(target.getParent());
        Files.writeString(target, file.content());
      }
      System.out.println("Wrote " + generated.size() + " files to " + output);
      return 0;
    } catch (JsonException | IOException e) {
      System.err.println(e.getMessage());
      return 1;
    }
  }

  private static String next(String[] args, int i) {
    if (i + 1 >= args.length) {
      throw new IllegalArgumentException(args[i] + " needs a value");
    }
    return args[i + 1];
  }

  private static Style style(String text) {
    return switch (text) {
      case "mutable" -> Style.MUTABLE;
      case "records" -> Style.RECORDS;
      default -> throw new IllegalArgumentException("There is no style " + text);
    };
  }

  private static Draft draft(String text) {
    return switch (text) {
      case "4" -> Draft.DRAFT_4;
      case "6" -> Draft.DRAFT_6;
      case "7" -> Draft.DRAFT_7;
      case "2019-09" -> Draft.DRAFT_2019_09;
      case "2020-12" -> Draft.DRAFT_2020_12;
      default -> throw new IllegalArgumentException("There is no version " + text);
    };
  }
}
