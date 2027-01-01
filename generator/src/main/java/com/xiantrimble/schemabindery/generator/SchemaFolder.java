package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.annotation.JsonSchema;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Generates the classes for a folder of schemas. This is what the command line and the build tools
 * run.
 *
 * <p>Every {@code .json} file under the folder is read. Its address is its path in the folder.
 */
public final class SchemaFolder {
  /** What each generated file starts with. */
  static final String HEADER = "Generated from JSON Schema. Changes are lost on the next run.";

  /**
   * What a run did.
   *
   * @param upToDate whether there was nothing to do
   * @param schemas how many schemas there are
   * @param files how many files there are for them
   * @param removed how many files are gone because their schemas are
   * @param conflicts what was found of rules that can't all hold, as text
   */
  public record Result(
      boolean upToDate, int schemas, int files, int removed, List<String> conflicts) {}

  private final Path schemas;
  private final Path output;
  private final Settings settings;
  private final Charset encoding;
  private final ClassLoader classes;

  /**
   * Prepares a run.
   *
   * @param schemas the folder with the schemas
   * @param output the folder for the source. It is made if it isn't there.
   * @param encoding how to write the source
   */
  public SchemaFolder(Path schemas, Path output, Settings settings, Charset encoding) {
    this(schemas, output, settings, encoding, SchemaFolder.class.getClassLoader());
  }

  /**
   * Prepares a run that can use classes which were generated before.
   *
   * @param schemas the folder with the schemas
   * @param output the folder for the source. It is made if it isn't there.
   * @param encoding how to write the source
   * @param classes where the classes of {@link Settings#uses} are, with what they need. It has to
   *     get this library's own annotations from the same place as this class.
   */
  public SchemaFolder(
      Path schemas, Path output, Settings settings, Charset encoding, ClassLoader classes) {
    this.classes = classes;
    this.schemas = schemas;
    this.output = output.toAbsolutePath().normalize();
    this.settings = settings;
    this.encoding = encoding;
  }

  /**
   * Generates the classes.
   *
   * @throws ConflictException if there are conflicts and the settings make them an error. Then
   *     nothing is written.
   * @throws JsonException if a schema can't be read
   */
  public Result generate() throws IOException {
    Map<String, byte[]> documents = read();
    Generated generated = generate(documents);
    for (Map.Entry<String, byte[]> file : generated.files.entrySet()) {
      write(file.getKey(), file.getValue());
    }
    return new Result(
        false, documents.size(), generated.files.size(), 0, generated.conflicts);
  }

  /**
   * Generates the classes if the schemas or the settings have changed since the last run, or if
   * someone touched the files. Removes the files of schemas that are gone. No schemas or no folder
   * at all means no files.
   *
   * @param record the file that remembers the last run. Each run needs its own, side by side in a
   *     folder with nothing else in it.
   * @param earlier the records of the runs before this one whose classes are used together with
   *     these
   * @throws ConflictException if there are conflicts and the settings make them an error. Then
   *     nothing is written.
   * @throws JsonException if a schema can't be read, if one of the earlier runs has a class of the
   *     same name, or if a file is in the way that wasn't generated
   */
  public Result update(Path record, Collection<Path> earlier) throws IOException {
    Map<String, byte[]> documents = Files.isDirectory(schemas) ? read() : Map.of();
    Record last = Record.read(record);
    if (documents.isEmpty() && last == Record.NONE) {
      return new Result(true, 0, 0, 0, List.of());
    }
    String fingerprint = fingerprint(documents);
    boolean moved = !last.isFor(output);
    if (!moved && last.fingerprint.equals(fingerprint) && isUntouched(last)) {
      return new Result(true, documents.size(), last.files.size(), 0, last.conflicts);
    }
    Generated generated =
        documents.isEmpty() ? new Generated(Map.of(), List.of()) : generate(documents);
    Map<String, String> files = new TreeMap<>();
    generated.files.forEach((path, content) -> files.put(path, hash(content)));
    checkNothingIsInTheWay(files.keySet(), earlier);

    int removed = 0;
    Map<String, String> both = new TreeMap<>(files);
    if (moved) {
      removed = remove(record, last, Set.of());
    } else {
      last.files.forEach(both::putIfAbsent);
    }
    // A run that breaks off from here on leaves a record of all that it may have written.
    new Record("", output, both, List.of()).write(record);
    for (Map.Entry<String, byte[]> file : generated.files.entrySet()) {
      write(file.getKey(), file.getValue());
    }
    if (!moved) {
      removed = remove(record, last, files.keySet());
    }
    new Record(fingerprint, output, files, generated.conflicts).write(record);
    return new Result(false, documents.size(), files.size(), removed, generated.conflicts);
  }

  /**
   * Removes what a run wrote that no longer takes place.
   *
   * @param record the file that remembers it
   * @return how many files are gone
   */
  public static int forget(Path record) throws IOException {
    int removed = remove(record, Record.read(record), Set.of());
    Files.deleteIfExists(record);
    return removed;
  }

  private Map<String, byte[]> read() throws IOException {
    Map<String, byte[]> out = new TreeMap<>();
    try (Stream<Path> files = Files.walk(schemas)) {
      for (Path file : files.filter(f -> f.toString().endsWith(".json")).toList()) {
        if (Files.isRegularFile(file)) {
          out.put(
              schemas.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
        }
      }
    }
    return out;
  }

  private List<Class<?>> used() {
    List<Class<?>> out = new ArrayList<>();
    for (String name : settings.uses()) {
      out.add(Linked.catalog(name, classes));
    }
    return out;
  }

  private record Generated(Map<String, byte[]> files, List<String> conflicts) {}

  private Generated generate(Map<String, byte[]> documents) {
    Generator generator = new Generator(settings.options());
    used().forEach(generator::use);
    documents.forEach(
        (name, content) -> {
          try {
            generator.add(
                name,
                StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString());
          } catch (CharacterCodingException e) {
            throw new JsonException(name + ": this isn't UTF-8 text", e);
          } catch (JsonException e) {
            throw new JsonException(name + ": " + e.getMessage(), e);
          }
        });
    List<Conflict> conflicts = generator.conflicts();
    if (settings.failOnConflict() && !conflicts.isEmpty()) {
      throw new ConflictException(conflicts);
    }
    Map<String, byte[]> files = new TreeMap<>();
    for (GeneratedFile file : generator.generate()) {
      files.put(file.path(), encode(file.content()));
    }
    return new Generated(files, conflicts.stream().map(Conflict::toString).toList());
  }

  /** What the encoding has no way to write becomes an escape that Java reads anywhere. */
  private byte[] encode(String text) {
    CharsetEncoder encoder = encoding.newEncoder();
    if (encoder.canEncode(text)) {
      return text.getBytes(encoding);
    }
    StringBuilder out = new StringBuilder();
    for (char c : text.toCharArray()) {
      if (!Character.isSurrogate(c) && encoder.canEncode(c)) {
        out.append(c);
      } else {
        out.append(String.format("\\u%04x", (int) c));
      }
    }
    return out.toString().getBytes(encoding);
  }

  /** Writes a file unless it is that way already, so that nothing is compiled again for it. */
  private void write(String path, byte[] content) throws IOException {
    Path target = output.resolve(path);
    if (Files.isRegularFile(target)
        && Arrays.equals(Files.readAllBytes(target), content)) {
      return;
    }
    Files.createDirectories(target.getParent());
    Files.write(target, content);
  }

  private boolean isUntouched(Record last) throws IOException {
    for (Map.Entry<String, String> file : last.files.entrySet()) {
      Path path = output.resolve(file.getKey());
      if (!Files.isRegularFile(path)
          || !hash(Files.readAllBytes(path)).equals(file.getValue())) {
        return false;
      }
    }
    return true;
  }

  private void checkNothingIsInTheWay(Set<String> files, Collection<Path> earlier)
      throws IOException {
    for (Path other : earlier) {
      for (String file : Record.read(other).files.keySet()) {
        if (files.contains(file)) {
          throw new JsonException(
              file
                  + " also comes from "
                  + other.getFileName().toString().replaceFirst("\\.json$", "")
                  + ". Each needs a package of its own");
        }
      }
    }
    for (String file : files) {
      Path target = output.resolve(file);
      if (Files.exists(target) && !isGenerated(target)) {
        throw new JsonException(
            target + " is in the way. It wasn't generated, so it is left as it is");
      }
    }
  }

  /** Whether a file starts the way generated ones do, in any encoding that has ASCII in it. */
  private static boolean isGenerated(Path file) throws IOException {
    if (!Files.isRegularFile(file)) {
      return false;
    }
    try (InputStream in = Files.newInputStream(file)) {
      return new String(in.readNBytes(4 * HEADER.length()), StandardCharsets.ISO_8859_1)
          .replace("\0", "")
          .contains("// " + HEADER);
    }
  }

  /**
   * Removes the files of an earlier run but for some, and the folders that are empty then. Leaves
   * what someone else put in their place and what another run writes too.
   */
  private static int remove(Path record, Record last, Set<String> keep) throws IOException {
    if (last.output == null) {
      return 0;
    }
    Set<String> others = new TreeSet<>();
    try (Stream<Path> records = Files.list(record.toAbsolutePath().getParent())) {
      for (Path other : records.toList()) {
        Record theirs = Record.read(other);
        if (!other.getFileName().equals(record.getFileName()) && theirs.isFor(last.output)) {
          others.addAll(theirs.files.keySet());
        }
      }
    }
    int removed = 0;
    for (String file : last.files.keySet()) {
      Path path = last.output.resolve(file).normalize();
      if (keep.contains(file)
          || others.contains(file)
          || !path.startsWith(last.output)
          || !isGenerated(path)) {
        continue;
      }
      Files.delete(path);
      removed++;
      for (Path folder = path.getParent();
          !folder.equals(last.output) && isEmpty(folder);
          folder = folder.getParent()) {
        Files.delete(folder);
      }
    }
    return removed;
  }

  private static boolean isEmpty(Path folder) throws IOException {
    try (Stream<Path> files = Files.list(folder)) {
      return files.findAny().isEmpty();
    }
  }

  /** A text that is another one whenever the classes could be. */
  private String fingerprint(Map<String, byte[]> documents) throws IOException {
    MessageDigest digest = digest();
    digest.update((settings + "\n" + encoding + "\n").getBytes(StandardCharsets.UTF_8));
    // The generator and what it uses to write. A new version may write other files.
    Set<String> tools = new TreeSet<>();
    for (Class<?> tool :
        List.of(
            SchemaFolder.class,
            SchemaStore.class,
            JsonSchema.class,
            com.palantir.javapoet.JavaFile.class)) {
      tools.add(tool(tool));
    }
    if (!settings.uses().isEmpty()) {
      digest.update(new Linked(used()).summary().getBytes(StandardCharsets.UTF_8));
    }
    tools.forEach(tool -> digest.update((tool + "\n").getBytes(StandardCharsets.UTF_8)));
    documents.forEach(
        (name, content) ->
            digest.update((name + "\n" + hash(content) + "\n").getBytes(StandardCharsets.UTF_8)));
    return HexFormat.of().formatHex(digest.digest());
  }

  private static String tool(Class<?> type) throws IOException {
    CodeSource source = type.getProtectionDomain().getCodeSource();
    try {
      Path path = source == null ? null : Path.of(source.getLocation().toURI());
      if (path != null && Files.isRegularFile(path)) {
        return hash(Files.readAllBytes(path));
      }
      if (path != null && Files.isDirectory(path)) {
        // Classes that were just built, as in a build of this project.
        MessageDigest digest = digest();
        try (Stream<Path> files = Files.walk(path)) {
          for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
            digest.update(Files.readAllBytes(file));
          }
        }
        return HexFormat.of().formatHex(digest.digest());
      }
    } catch (URISyntaxException | IllegalArgumentException e) {
      // Not a file, so its version has to do.
    }
    return type.getName() + " " + type.getPackage().getImplementationVersion();
  }

  private static MessageDigest digest() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String hash(byte[] content) {
    return HexFormat.of().formatHex(digest().digest(content));
  }

  /**
   * What is remembered of a run.
   *
   * @param fingerprint of what went into it, or empty if it broke off
   * @param output the folder it wrote to, or {@code null} if nothing is remembered. In the file it
   *     is relative to the file, so that a copy of a project doesn't lead back to the original.
   * @param files their hashes by their paths in the output folder
   */
  private record Record(
      String fingerprint, Path output, Map<String, String> files, List<String> conflicts) {
    static final Record NONE = new Record("", null, Map.of(), List.of());

    boolean isFor(Path folder) {
      return folder.equals(output);
    }

    /** Reads a record. One that is missing or makes no sense counts as none. */
    static Record read(Path file) throws IOException {
      if (!Files.isRegularFile(file)) {
        return NONE;
      }
      try {
        Map<?, ?> all = (Map<?, ?>) Json.parse(Files.readString(file));
        Map<String, String> files = new TreeMap<>();
        ((Map<?, ?>) all.get("files"))
            .forEach((path, hash) -> files.put((String) path, (String) hash));
        List<String> conflicts = new ArrayList<>();
        ((List<?>) all.get("conflicts")).forEach(text -> conflicts.add((String) text));
        Path output = folder(file).resolve((String) all.get("output")).normalize();
        return new Record(
            Objects.requireNonNull((String) all.get("fingerprint")), output, files, conflicts);
      } catch (JsonException
          | ClassCastException
          | NullPointerException
          | InvalidPathException
          | CharacterCodingException e) {
        return NONE;
      }
    }

    void write(Path file) throws IOException {
      Map<String, Object> all = new LinkedHashMap<>();
      all.put("fingerprint", fingerprint);
      Path folder = folder(file);
      boolean sameDrive = Objects.equals(folder.getRoot(), output.getRoot());
      all.put(
          "output",
          (sameDrive ? folder.relativize(output) : output).toString().replace('\\', '/'));
      all.put("files", new LinkedHashMap<>(files));
      all.put("conflicts", new ArrayList<>(conflicts));
      Files.createDirectories(folder);
      Files.writeString(file, Json.writePretty(all) + "\n");
    }

    private static Path folder(Path file) {
      return file.toAbsolutePath().normalize().getParent();
    }
  }
}
