package com.xiantrimble.schemabindery.maven;

import com.xiantrimble.schemabindery.generator.ConflictException;
import com.xiantrimble.schemabindery.generator.SchemaFolder;
import com.xiantrimble.schemabindery.generator.Setting;
import com.xiantrimble.schemabindery.generator.Settings;
import com.xiantrimble.schemabindery.runtime.JsonException;
import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

/** What both goals have in common. */
abstract class AbstractGenerateMojo extends AbstractMojo {
  private static final String RUNS = AbstractGenerateMojo.class.getName() + ".runs";

  @Parameter(defaultValue = "${project}", readonly = true, required = true)
  private MavenProject project;

  @Parameter(defaultValue = "${mojoExecution}", readonly = true, required = true)
  private MojoExecution execution;

  /** What each run wrote is remembered here, so that the next one knows what to do. */
  @Parameter(
      defaultValue = "${project.build.directory}/schema-bindery",
      readonly = true,
      required = true)
  private File records;

  /**
   * The encoding of the source. Without one the source has only ASCII in it, which every compiler
   * reads the same way.
   */
  @Parameter(property = "schemaBindery.encoding", defaultValue = "${project.build.sourceEncoding}")
  private String encoding;

  /** The package of the classes. Each execution needs its own. */
  @Parameter(property = "schemaBindery.packageName", required = true)
  private String packageName;

  /**
   * The version of documents without <code>$schema</code>. It is one of <code>4</code>,
   * <code>6</code>, <code>7</code>, <code>2019-09</code> and <code>2020-12</code>, and
   * <code>2020-12</code> if left out.
   */
  @Parameter(property = "schemaBindery.draft")
  private String draft;

  /** Whether the classes have Jackson's own annotations. They do if this is left out. */
  @Parameter(property = "schemaBindery.jackson")
  private Boolean jackson;

  /**
   * Whether the classes have the constraint that lets Jakarta Validation check them. They don't if
   * this is left out.
   */
  @Parameter(property = "schemaBindery.validation")
  private Boolean validation;

  /**
   * <code>mutable</code>, for classes with getters and setters, or <code>records</code>. It is
   * <code>mutable</code> if left out.
   */
  @Parameter(property = "schemaBindery.style")
  private String style;

  /**
   * Which builders the classes come with: <code>none</code>, <code>plain</code>, which take the
   * properties in any order, or <code>staged</code>, which ask for the required ones first. Records
   * have plain ones and mutable classes none if this is left out.
   */
  @Parameter(property = "schemaBindery.builders")
  private String builders;

  /**
   * Whether the build fails if a schema or a property can never match. It goes on with a warning if
   * this is left out.
   */
  @Parameter(property = "schemaBindery.failOnConflict")
  private Boolean failOnConflict;

  /**
   * Whether every value a schema allows must fit the Java type, even if that gives
   * <code>Object</code> where a class would do. It doesn't have to if this is left out.
   */
  @Parameter(property = "schemaBindery.strictTypes")
  private Boolean strictTypes;

  /** Whether to do nothing. */
  @Parameter(property = "schemaBindery.skip", defaultValue = "false")
  private boolean skip;

  /** The folder with the schemas. */
  abstract File schemas();

  /** The folder for the source. */
  abstract File output();

  /** Where the schemas are if nothing else is said. */
  abstract String usualSchemas();

  /** Has the folder compiled with the project's own source. */
  abstract void compile(MavenProject project, String folder);

  @Override
  public void execute() throws MojoExecutionException, MojoFailureException {
    if (skip) {
      getLog().info("Skipped");
      return;
    }
    Path schemas = schemas().toPath();
    Path output = output().toPath();
    try {
      forgetOldRuns();
      if (!Files.isDirectory(schemas)) {
        String message = "There is no folder " + shown(schemas);
        if (schemas.equals(project.getBasedir().toPath().resolve(usualSchemas()))) {
          getLog().info(message);
        } else {
          getLog().warn(message);
        }
      }
      Path record = record(execution.getGoal(), execution.getExecutionId());
      List<Path> runs = runs();
      SchemaFolder.Result result =
          new SchemaFolder(schemas, output, settings(), charset()).update(record, runs);
      runs.add(record);
      result.conflicts().forEach(getLog()::warn);
      report(result, output);
      if (result.files() > 0) {
        compile(project, output.toString());
      }
    } catch (ConflictException e) {
      e.conflicts().forEach(conflict -> getLog().error(conflict.toString()));
      throw new MojoFailureException(
          "Some of the schemas in " + shown(schemas) + " have rules that can't all hold", e);
    } catch (JsonException e) {
      throw new MojoFailureException(
          "Can't generate classes from " + shown(schemas) + ": " + e.getMessage(), e);
    } catch (IllegalArgumentException e) {
      throw new MojoFailureException(e.getMessage(), e);
    } catch (IOException e) {
      throw new MojoExecutionException("Can't generate classes from " + shown(schemas), e);
    }
  }

  private void report(SchemaFolder.Result result, Path output) {
    if (result.upToDate()) {
      if (result.files() > 0) {
        getLog().info("Nothing changed, so the " + result.files() + " files stay as they are");
      }
      return;
    }
    getLog()
        .info(
            "Generated "
                + result.files()
                + (result.files() == 1 ? " file" : " files")
                + " from "
                + result.schemas()
                + (result.schemas() == 1 ? " schema" : " schemas")
                + " in "
                + shown(output)
                + (result.removed() > 0 ? " and removed " + result.removed() : ""));
  }

  private Settings settings() {
    Map<Setting, String> values = new EnumMap<>(Setting.class);
    for (Setting setting : Setting.values()) {
      Object value = value(setting);
      if (value != null) {
        values.put(setting, value.toString());
      }
    }
    return Settings.of(values);
  }

  /** Has no default case, so a new setting doesn't compile until it has a parameter here. */
  private Object value(Setting setting) {
    return switch (setting) {
      case PACKAGE -> packageName;
      case DRAFT -> draft;
      case JACKSON -> jackson;
      case VALIDATION -> validation;
      case STYLE -> style;
      case BUILDERS -> builders;
      case FAIL_ON_CONFLICT -> failOnConflict;
      case STRICT_TYPES -> strictTypes;
    };
  }

  private Charset charset() {
    if (encoding == null || encoding.isEmpty()) {
      return StandardCharsets.US_ASCII;
    }
    try {
      return Charset.forName(encoding);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("There is no encoding " + encoding, e);
    }
  }

  private Path record(String goal, String id) {
    // The way Maven writes it on its command line.
    String name = goal + "@" + URLEncoder.encode(id, StandardCharsets.UTF_8);
    return records.toPath().resolve(name + ".json");
  }

  /** The records of the runs in this project so far in this build. */
  @SuppressWarnings("unchecked")
  private List<Path> runs() {
    return (List<Path>) getPluginContext().computeIfAbsent(RUNS, key -> new ArrayList<Path>());
  }

  /** Cleans up after executions that are no longer in the project. */
  private void forgetOldRuns() throws IOException {
    if (!records.isDirectory()) {
      return;
    }
    Set<Path> known = new HashSet<>(runs());
    known.add(record(execution.getGoal(), execution.getExecutionId()));
    Plugin plugin = project.getPlugin(execution.getPlugin().getKey());
    if (plugin != null) {
      for (PluginExecution other : plugin.getExecutions()) {
        for (String goal : other.getGoals()) {
          known.add(record(goal, other.getId()));
        }
      }
    }
    List<Path> old;
    try (Stream<Path> files = Files.list(records.toPath())) {
      old = files.filter(file -> !known.contains(file)).sorted().toList();
    }
    for (Path record : old) {
      SchemaFolder.forget(record);
    }
  }

  private String shown(Path folder) {
    Path base = project.getBasedir().toPath();
    return folder.startsWith(base) ? base.relativize(folder).toString() : folder.toString();
  }
}
