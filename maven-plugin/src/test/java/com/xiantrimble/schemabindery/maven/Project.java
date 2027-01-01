package com.xiantrimble.schemabindery.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Stream;

/** A small project that a test builds with Maven, in a process of its own. */
final class Project {
  private final Path folder;

  Project(Path folder) {
    this.folder = folder;
  }

  Path path(String name) {
    return folder.resolve(name);
  }

  Project write(String name, String content) throws IOException {
    Path file = path(name);
    Files.createDirectories(file.getParent());
    Files.writeString(file, content);
    return this;
  }

  String read(String name) throws IOException {
    return Files.readString(path(name));
  }

  void delete(String name) throws IOException {
    Files.delete(path(name));
  }

  /** Takes what a test installed out of the local repository. */
  void forget(String name) throws IOException {
    Path start = Path.of(System.getProperty("it.repository")).resolve(name);
    try (Stream<Path> files = Files.walk(start)) {
      for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(file);
      }
    }
  }

  /** Writes a pom.xml with what is under {@code <plugin>} for this one. */
  Project pom(String plugin) throws IOException {
    return pom("", "shop", "", plugin);
  }

  Project pom(String at, String name, String more, String plugin) throws IOException {
    return write(
        at + "pom.xml",
        """
        <project xmlns="http://maven.apache.org/POM/4.0.0">
          <modelVersion>4.0.0</modelVersion>
          <groupId>com.example</groupId>
          <artifactId>%s</artifactId>
          <version>1</version>
          %s
          <properties>
            <maven.compiler.release>17</maven.compiler.release>
            <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
          </properties>
          <dependencies>
            <dependency>
              <groupId>com.xiantrimble.schemabindery</groupId>
              <artifactId>schema-bindery-jackson3</artifactId>
              <version>%s</version>
            </dependency>
            <dependency>
              <groupId>tools.jackson.core</groupId>
              <artifactId>jackson-databind</artifactId>
              <version>%s</version>
            </dependency>
          </dependencies>
          <build>
            <plugins>
              <plugin>
                <groupId>com.xiantrimble.schemabindery</groupId>
                <artifactId>schema-bindery-maven-plugin</artifactId>
                <version>%s</version>
                %s
              </plugin>
              <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-compiler-plugin</artifactId>
                <version>3.14.1</version>
              </plugin>
              <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-resources-plugin</artifactId>
                <version>3.3.1</version>
              </plugin>
              <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-surefire-plugin</artifactId>
                <version>3.5.4</version>
              </plugin>
              <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-jar-plugin</artifactId>
                <version>3.4.1</version>
              </plugin>
              <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-install-plugin</artifactId>
                <version>3.1.2</version>
              </plugin>
              <plugin>
                <groupId>org.codehaus.mojo</groupId>
                <artifactId>exec-maven-plugin</artifactId>
                <version>3.6.2</version>
              </plugin>
            </plugins>
          </build>
        </project>
        """
            .formatted(
                name,
                more,
                System.getProperty("it.version"),
                System.getProperty("it.jackson"),
                System.getProperty("it.version"),
                plugin));
  }

  /** The files under a folder. */
  List<String> files(String name) throws IOException {
    Path start = path(name);
    if (!Files.isDirectory(start)) {
      return List.of();
    }
    try (Stream<Path> files = Files.walk(start)) {
      return new ArrayList<>(
          new TreeSet<>(
              files
                  .filter(Files::isRegularFile)
                  .map(file -> start.relativize(file).toString().replace('\\', '/'))
                  .toList()));
    }
  }

  FileTime time(String name) {
    try {
      return Files.getLastModifiedTime(path(name));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Runs Maven, which must succeed, and gives what it said. */
  String build(String... arguments) throws Exception {
    return maven(true, arguments);
  }

  /** Runs Maven, which must fail, and gives what it said. */
  String fail(String... arguments) throws Exception {
    return maven(false, arguments);
  }

  private String maven(boolean works, String... arguments) throws Exception {
    boolean windows = System.getProperty("os.name").startsWith("Windows");
    List<String> command = new ArrayList<>();
    command.add(
        Path.of(System.getProperty("it.maven.home"), "bin", windows ? "mvn.cmd" : "mvn")
            .toString());
    command.addAll(List.of("-B", "-e", "-Dstyle.color=never"));
    command.add("-Dmaven.repo.local=" + System.getProperty("it.repository"));
    if (System.getProperty("it.offline").endsWith("true")) {
      command.add("-o");
    }
    command.addAll(List.of(arguments));
    Path log = Files.createTempFile("schema-bindery", ".log");
    ProcessBuilder builder =
        new ProcessBuilder(command)
            .directory(folder.toFile())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile());
    builder.environment().put("JAVA_HOME", System.getProperty("java.home"));
    // Left by the Maven that runs the tests, which may be another one.
    builder.environment().remove("MAVEN_HOME");
    builder.environment().remove("M2_HOME");
    int exit = builder.start().waitFor();
    String said = Files.readString(log);
    Files.delete(log);
    assertEquals(works, exit == 0, said);
    return said;
  }
}
