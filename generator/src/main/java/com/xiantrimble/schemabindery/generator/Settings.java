package com.xiantrimble.schemabindery.generator;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * All that is chosen about a run of the generator.
 *
 * @param options what to generate
 * @param failOnConflict whether rules that can't all hold are an error
 * @param uses the packages of classes that were generated elsewhere, for the schemas that these
 *     refer to
 */
public record Settings(Options options, boolean failOnConflict, List<String> uses) {
  /** Settings for schemas that only refer to each other. */
  public Settings(Options options, boolean failOnConflict) {
    this(options, failOnConflict, List.of());
  }

  /**
   * Reads settings from text.
   *
   * @param values what was chosen. The rest keeps its default. {@link Setting#PACKAGE} has none.
   * @throws IllegalArgumentException if a value makes no sense or the package is missing
   */
  public static Settings of(Map<Setting, String> values) {
    if (values.get(Setting.PACKAGE) == null) {
      throw new IllegalArgumentException("The classes need a package");
    }
    Settings settings = new Settings(Options.of(""), false);
    for (Map.Entry<Setting, String> entry : new EnumMap<>(values).entrySet()) {
      if (entry.getValue() != null) {
        settings = entry.getKey().apply(settings, entry.getValue());
      }
    }
    return settings;
  }

  Settings with(Options other) {
    return new Settings(other, failOnConflict, uses);
  }
}
