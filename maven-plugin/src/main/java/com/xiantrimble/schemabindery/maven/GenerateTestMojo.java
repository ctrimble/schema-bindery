package com.xiantrimble.schemabindery.maven;

import java.io.File;
import java.util.List;
import java.util.Set;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

/** Generates classes from the schemas of the project's tests and has them compiled with those. */
@Mojo(
    name = "generate-test",
    defaultPhase = LifecyclePhase.GENERATE_TEST_SOURCES,
    threadSafe = true)
public final class GenerateTestMojo extends AbstractGenerateMojo {
  private static final String SCHEMAS = "src/test/json-schema";

  /**
   * The folder with the schemas. Every <code>.json</code> file in it and in the folders under it is
   * read.
   */
  @Parameter(
      property = "schemaBindery.testSchemas",
      defaultValue = "${project.basedir}/" + SCHEMAS,
      required = true)
  private File schemas;

  /** The folder for the source. */
  @Parameter(
      property = "schemaBindery.testOutput",
      defaultValue = "${project.build.directory}/generated-test-sources/schema-bindery",
      required = true)
  private File output;

  /** Creates the goal. */
  public GenerateTestMojo() {}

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
    return Set.of("compile", "provided", "system", "runtime", "test");
  }

  @Override
  List<String> compiled(MavenProject project) {
    return List.of(project.getBuild().getOutputDirectory());
  }

  @Override
  void compile(MavenProject project, String folder) {
    project.addTestCompileSourceRoot(folder);
  }
}
