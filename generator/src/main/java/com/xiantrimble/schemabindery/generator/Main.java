package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.runtime.JsonException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

/** Runs the generator from the command line. */
public final class Main {
  private static final String OUTPUT = "--output";

  private Main() {}

  /** Runs the generator and sets the exit code. */
  public static void main(String[] args) {
    System.exit(run(args));
  }

  static int run(String[] args) {
    Path output = Path.of("generated-sources");
    Path input = null;
    Settings settings;
    try {
      Map<Setting, String> values = new EnumMap<>(Setting.class);
      for (int i = 0; i < args.length; i++) {
        if (args[i].equals("--help")) {
          System.out.println(usage());
          return 0;
        }
        Setting setting = setting(args[i]);
        if (setting != null) {
          values.put(setting, setting.takesValue() ? next(args, i++) : setting.flagValue());
        } else if (args[i].equals(OUTPUT)) {
          output = Path.of(next(args, i++));
        } else if (args[i].startsWith("--") || input != null) {
          throw new IllegalArgumentException("Don't know what to do with " + args[i]);
        } else {
          input = Path.of(args[i]);
        }
      }
      settings = Settings.of(values);
      if (input == null) {
        throw new IllegalArgumentException("A folder with schemas is needed");
      }
    } catch (IllegalArgumentException e) {
      System.err.println(e.getMessage() + "\n\n" + usage());
      return 2;
    }
    try {
      SchemaFolder.Result result =
          new SchemaFolder(input, output, settings, StandardCharsets.UTF_8).generate();
      result.conflicts().forEach(conflict -> System.err.println("Warning: " + conflict));
      System.out.println("Wrote " + result.files() + " files to " + output);
      return 0;
    } catch (ConflictException e) {
      e.conflicts().forEach(conflict -> System.err.println("Error: " + conflict));
      return 1;
    } catch (NoSuchFileException e) {
      System.err.println("There is no " + e.getFile());
      return 1;
    } catch (JsonException | IOException e) {
      System.err.println(e.getMessage());
      return 1;
    }
  }

  private static Setting setting(String flag) {
    for (Setting setting : Setting.values()) {
      if (setting.flag().equals(flag)) {
        return setting;
      }
    }
    return null;
  }

  private static String next(String[] args, int i) {
    if (i + 1 >= args.length) {
      throw new IllegalArgumentException(args[i] + " needs a value");
    }
    return args[i + 1];
  }

  private static String usage() {
    StringBuilder out =
        new StringBuilder(
            """
            Generates Java classes from JSON Schema documents.

            Usage: schema-bindery [options] <folder>

            """);
    option(out, OUTPUT + " <folder>", "where the source goes (default: generated-sources)");
    for (Setting setting : Setting.values()) {
      option(
          out,
          setting.flag() + (setting.takesValue() ? " " + setting.placeholder() : ""),
          setting.help());
    }
    return out.append(
            """

            Reads every .json file under the folder. References between the files are paths relative to
            each other, or the documents' own addresses.
            """)
        .toString();
  }

  /** Adds a line for an option, and more if its description needs them. */
  private static void option(StringBuilder out, String name, String help) {
    StringBuilder line = new StringBuilder(String.format("  %-19s", name));
    for (String word : help.split(" ")) {
      if (line.length() + 1 + word.length() > 98) {
        out.append(line).append('\n');
        line = new StringBuilder(" ".repeat(21));
      }
      line.append(line.toString().isBlank() ? "" : " ").append(word);
    }
    out.append(line).append('\n');
  }
}
