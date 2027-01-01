package com.xiantrimble.schemabindery.maven;

import java.io.File;
import java.util.List;
import java.util.Set;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

/** Generates classes from the project's schemas and has them compiled with its source. */
@Mojo(name = "generate", defaultPhase = LifecyclePhase.GENERATE_SOURCES, threadSafe = true)
public final class GenerateMojo extends AbstractGenerateMojo {
  private static final String SCHEMAS = "src/main/json-schema";

  /**
   * The folder with the schemas. Every <code>.json</code> file in it and in the folders under it is
   * read.
   */
  @Parameter(
      property = "schemaBindery.schemas",
      defaultValue = "${project.basedir}/" + SCHEMAS,
      required = true)
  private File schemas;

  /** The folder for the source. */
  @Parameter(
      property = "schemaBindery.output",
      defaultValue = "${project.build.directory}/generated-sources/schema-bindery",
      required = true)
  private File output;

  /** Creates the goal. */
  public GenerateMojo() {}

  @Override
  File schemas() {
    return schemas;
  }

  @Override
  File output() {
    return output;
  }

  @Override
  String usualSchemas() {
    return SCHEMAS;
  }

  @Override
  Set<String> scopes() {
    return Set.of("compile", "provided", "system");
  }

  @Override
  List<String> compiled(MavenProject project) {
    return List.of();
  }

  @Override
  void compile(MavenProject project, String folder) {
    project.addCompileSourceRoot(folder);
  }
}
