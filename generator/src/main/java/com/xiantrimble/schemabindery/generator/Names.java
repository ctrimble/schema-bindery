package com.xiantrimble.schemabindery.generator;

import com.palantir.javapoet.ClassName;
import com.xiantrimble.schemabindery.generator.JavaType.Form;
import com.xiantrimble.schemabindery.generator.JavaType.Key;
import com.xiantrimble.schemabindery.runtime.Dialect;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.CRC32;
import javax.lang.model.SourceVersion;

/**
 * Names the generated types.
 *
 * <p>A name depends on where the schema is, never on the order things were found in, so adding a
 * schema leaves the names of the others alone.
 */
final class Names {
  private final String basePackage;
  private final Map<Key, ClassName> names = new HashMap<>();
  private final Map<Key, Key> containers = new HashMap<>();

  /** Finds a word for the alternative at a pointer, or {@code null}. */
  private final BiFunction<Location, String, String> options;

  Names(String basePackage, Collection<Key> keys, BiFunction<Location, String, String> options) {
    this.options = options;
    this.basePackage = basePackage;
    Map<String, Key> whole = new HashMap<>();
    List<Key> roots = new ArrayList<>();
    for (Key key : keys) {
      if (!key.part()) {
        whole.put(key.schema().toString(), key);
      }
      if (isRoot(key)) {
        roots.add(key);
      }
    }
    nameRoots(roots);
    // Outer types first, since a nested type's name must differ from theirs.
    Map<Key, List<Key>> nested = new HashMap<>();
    for (Key key : keys) {
      if (!isRoot(key)) {
        Key container = container(key, whole);
        containers.put(key, container);
        nested.computeIfAbsent(container, k -> new ArrayList<>()).add(key);
      }
    }
    roots.forEach(root -> nameNested(root, nested));
  }

  private static boolean isRoot(Key key) {
    return key.schema().pointer().isEmpty() && (!key.part() || key.form() == Form.SHARED);
  }

  ClassName of(Key key) {
    ClassName name = names.get(key);
    if (name == null) {
      throw new IllegalStateException("No name for " + key);
    }
    return name;
  }

  Key containerOf(Key key) {
    return containers.get(key);
  }

  private static Key container(Key key, Map<String, Key> whole) {
    if (key.part() && key.form() != Form.SHARED) {
      return whole.get(key.schema().toString());
    }
    String pointer = key.schema().pointer();
    while (!pointer.isEmpty()) {
      pointer = pointer.substring(0, pointer.lastIndexOf('/'));
      Key outer = whole.get(key.schema().document().uri() + "#" + pointer);
      if (outer != null) {
        return outer;
      }
    }
    throw new IllegalStateException("No class for the document around " + key);
  }

  // Documents

  private void nameRoots(List<Key> roots) {
    Map<String, List<Key>> groups = new TreeMap<>();
    Map<Key, String> packages = new HashMap<>();
    Map<Key, String> raw = new HashMap<>();
    for (Key key : roots) {
      String uri = key.schema().document().uri();
      boolean absolute = uri.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*");
      String path = uri.replaceFirst("[?#].*$", "").replaceFirst("/$", "");
      String file = path.substring(path.lastIndexOf('/') + 1);
      String folder = absolute || path.indexOf('/') < 0 ? "" : path.substring(0, path.lastIndexOf('/'));
      String plain = file.replaceFirst("(?i)(\\.schema|\\.jsonschema)?\\.(json|jsonschema)$", "");
      plain += key.form() == Form.SHARED ? "-like" : "";
      raw.put(key, plain);
      packages.put(key, packageName(folder));
      groups
          .computeIfAbsent(
              (packages.get(key) + "." + clear(typeName(plain))).toLowerCase(Locale.ROOT),
              k -> new ArrayList<>())
          .add(key);
    }
    for (List<Key> group : groups.values()) {
      for (Key key : group) {
        String name = clear(typeName(raw.get(key)));
        if (group.size() > 1) {
          name += "_" + hash(key.schema().document().uri());
        }
        names.put(key, ClassName.get(packages.get(key), name));
      }
    }
  }

  private String packageName(String folder) {
    StringBuilder out = new StringBuilder(basePackage);
    for (String part : folder.split("/")) {
      String name = part.replaceAll("[^A-Za-z0-9_]", "").toLowerCase(Locale.ROOT);
      if (name.isEmpty()) {
        continue;
      }
      if (Character.isDigit(name.charAt(0)) || SourceVersion.isKeyword(name)) {
        name = "_" + name;
      }
      out.append(out.isEmpty() ? "" : ".").append(name);
    }
    return out.toString();
  }

  /** Where the class that lists the documents goes. */
  ClassName catalog() {
    ClassName name = ClassName.get(basePackage, "Schemas");
    for (ClassName taken : names.values()) {
      if (taken.packageName().equals(basePackage)
          && taken.simpleNames().get(0).equalsIgnoreCase("Schemas")) {
        return ClassName.get(basePackage, "SchemaDocuments");
      }
    }
    return name;
  }

  // Nested types

  /**
   * A name that a type could have.
   *
   * @param longer the name to try if others want this one too
   */
  private record Candidate(Key key, String name, String longer, int rank, boolean exact) {}

  private void nameNested(Key container, Map<Key, List<Key>> nested) {
    List<Key> keys = nested.getOrDefault(container, List.of());
    ClassName outer = names.get(container);
    Set<String> outerNames = new HashSet<>();
    outer.simpleNames().forEach(name -> outerNames.add(name.toLowerCase(Locale.ROOT)));
    List<Candidate> candidates = new ArrayList<>();
    for (Key key : keys) {
      Candidate candidate = candidate(container, key);
      if (outerNames.contains(candidate.name.toLowerCase(Locale.ROOT))) {
        String longer = outer.simpleName() + candidate.name;
        candidate = new Candidate(key, longer, null, candidate.rank, false);
      }
      candidates.add(candidate);
    }
    Map<Key, String> settled =
        settle(
            candidates,
            Candidate::key,
            Candidate::name,
            c -> c.rank * 2 + (c.exact ? 0 : 1),
            c -> c.key.schema().pointer() + (c.key.form() == Form.SHARED ? "#" : ""));
    // A name that says more, or has the outer type's in front, reads better than a code, if that is
    // still free.
    Set<String> taken = new HashSet<>(outerNames);
    candidates.forEach(c -> taken.add(c.name.toLowerCase(Locale.ROOT)));
    List<Candidate> renamed = new ArrayList<>();
    for (Candidate c : candidates) {
      if (!settled.get(c.key).equals(c.name)) {
        String longer = c.longer != null ? c.longer : outer.simpleName() + c.name;
        renamed.add(new Candidate(c.key, longer, null, 0, true));
      }
    }
    Map<String, Long> wanted =
        renamed.stream()
            .collect(Collectors.groupingBy(c -> c.name.toLowerCase(Locale.ROOT), Collectors.counting()));
    for (Candidate c : renamed) {
      String name = c.name.toLowerCase(Locale.ROOT);
      if (wanted.get(name) == 1 && !taken.contains(name)) {
        settled.put(c.key, c.name);
      }
    }
    settled.forEach((key, name) -> names.put(key, outer.nestedClass(name)));
    keys.forEach(key -> nameNested(key, nested));
  }

  private Candidate candidate(Key container, Key key) {
    if (key.form() == Form.SHARED) {
      Candidate type =
          candidate(container, new Key(key.schema(), Form.OBJECT, false));
      return new Candidate(key, type.name + "Like", null, 2, false);
    }
    if (key.part()) {
      return new Candidate(key, key.form() == Form.TUPLE ? "OfTuple" : "OfObject", null, 0, true);
    }
    // Reads the way from the container to the schema and names each step.
    StringBuilder name = new StringBuilder();
    // The same without the conditions on the way to a property.
    StringBuilder brief = new StringBuilder();
    Object value = container.schema().schema();
    int rank = 2;
    boolean exact = false;
    String[] tokens =
        key.schema().pointer().substring(container.schema().pointer().length() + 1).split("/", -1);
    for (int i = 0; i < tokens.length; i++) {
      String keyword = unescape(tokens[i]);
      Object inner = value instanceof Map<?, ?> map ? map.get(keyword) : null;
      boolean hasStep =
          i + 1 < tokens.length
              && (inner instanceof List
                  || inner instanceof Map
                      && Set.of("properties", "$defs", "definitions", "patternProperties",
                              "dependentSchemas", "dependencies").contains(keyword));
      String step = hasStep ? unescape(tokens[++i]) : null;
      if (inner instanceof List<?> list) {
        inner = step == null ? null : list.get(Integer.parseInt(step));
      } else if (hasStep) {
        inner = ((Map<?, ?>) inner).get(step);
      }
      String title =
          inner instanceof Map<?, ?> map && map.get("title") instanceof String text ? text : null;
      int before = name.length();
      switch (keyword) {
        case "properties", "$defs", "definitions" -> {
          name.append(typeName(step));
          if (i == 1 || tokens.length == 2) {
            rank = keyword.equals("properties") ? 1 : 0;
            exact = step.equals(typeName(step)) || typeName(step).equals(capital(step));
          }
        }
        case "patternProperties" -> name.append("Matching").append(typeName(step));
        case "dependentSchemas", "dependencies" -> name.append("With").append(typeName(step));
        case "additionalProperties", "unevaluatedProperties" -> name.append("Value");
        case "items", "prefixItems", "additionalItems", "unevaluatedItems", "contains" ->
            name.append(
                title != null && step != null
                    ? typeName(title)
                    : "Item" + (step == null ? "" : Integer.parseInt(step) + 1));
        case "oneOf", "anyOf" -> {
          String at =
              container.schema().pointer()
                  + "/"
                  + String.join("/", Arrays.copyOf(tokens, i + 1));
          String word = title != null ? title : options.apply(key.schema(), at);
          name.append(
              word != null && (title != null || startsWell(typeName(word)))
                  ? typeName(word)
                  : "Option" + (Integer.parseInt(step) + 1));
        }
        case "allOf" ->
            name.append(title != null ? typeName(title) : "Part" + (Integer.parseInt(step) + 1));
        default -> name.append(typeName(keyword));
      }
      boolean passing =
          Set.of("allOf", "then", "else", "dependentSchemas", "dependencies").contains(keyword);
      if (!passing) {
        brief.append(name, before, name.length());
      }
      value = inner;
    }
    String whole = clear(name.toString());
    return tokens.length > 2
            && tokens[tokens.length - 2].equals("properties")
            && brief.length() < name.length()
        ? new Candidate(key, clear(brief.toString()), whole, 3, false)
        : new Candidate(key, whole, null, rank, exact);
  }

  /** A tag such as {@code 2.0} makes a worse name than a number does. */
  private static boolean startsWell(String typeName) {
    return Character.isLetter(typeName.charAt(0)) && !typeName.startsWith("Type_");
  }

  /**
   * Gives each item its own name. If several want the same one, the best keeps it, provided it is
   * alone at its rank. The others get a suffix made from their own place.
   */
  static <T, K> Map<K, String> settle(
      List<T> items,
      Function<T, K> key,
      Function<T, String> name,
      Function<T, Integer> rank,
      Function<T, String> place) {
    Map<String, List<T>> groups = new TreeMap<>();
    for (T item : items) {
      groups
          .computeIfAbsent(name.apply(item).toLowerCase(Locale.ROOT), k -> new ArrayList<>())
          .add(item);
    }
    Map<K, String> out = new HashMap<>();
    for (List<T> group : groups.values()) {
      group.sort(Comparator.comparing(rank).thenComparing(place));
      int best = rank.apply(group.get(0));
      long alone = group.stream().filter(item -> rank.apply(item) == best).count();
      for (T item : group) {
        boolean keeps = alone == 1 && item == group.get(0);
        out.put(
            key.apply(item),
            keeps ? name.apply(item) : name.apply(item) + "_" + hash(place.apply(item)));
      }
    }
    return out;
  }

  static String hash(String text) {
    CRC32 crc = new CRC32();
    crc.update(text.getBytes(StandardCharsets.UTF_8));
    return String.format("%08x", crc.getValue());
  }

  // Turning names from JSON into Java's

  /** The name of a type: {@code order-line} becomes {@code OrderLine}. */
  static String typeName(String text) {
    StringBuilder out = new StringBuilder();
    for (String word : words(text)) {
      out.append(capital(word));
    }
    if (out.isEmpty()) {
      return "Type_" + hash(text);
    }
    if (!Character.isJavaIdentifierStart(out.charAt(0))) {
      out.insert(0, '_');
    }
    return out.toString();
  }

  /** Keeps clear of the names in {@code java.lang}, which need no import and so would be hidden. */
  private static String clear(String typeName) {
    try {
      Class.forName("java.lang." + typeName, false, null);
      return typeName + "Type";
    } catch (ClassNotFoundException | LinkageError e) {
      return typeName;
    }
  }

  /** The name of a member: {@code first_name} becomes {@code firstName}. */
  static String memberName(String text) {
    List<String> words = words(text);
    if (words.isEmpty()) {
      return "value_" + hash(text);
    }
    StringBuilder out = new StringBuilder(small(words.get(0)));
    words.subList(1, words.size()).forEach(word -> out.append(capital(word)));
    if (!Character.isJavaIdentifierStart(out.charAt(0))) {
      out.insert(0, '_');
    }
    String name = out.toString();
    return SourceVersion.isKeyword(name) || name.equals("record") ? name + "_" : name;
  }

  private static final Set<String> TAKEN_BY_OBJECT =
      Set.of(
          "clone", "finalize", "getClass", "hashCode", "notify", "notifyAll", "toString", "wait",
          "builder", "toBuilder", "asList", "jacksonNeedsSchemaModule");

  /** The name of a record's component, which can't be the name of a method without parameters. */
  static String componentName(String memberName) {
    return TAKEN_BY_OBJECT.contains(memberName) ? memberName + "_" : memberName;
  }

  /** The name of an enum constant: {@code inProgress} becomes {@code IN_PROGRESS}. */
  static String constantName(String text) {
    String spaced = text.replaceAll("([a-z0-9])([A-Z])", "$1_$2");
    String name = String.join("_", words(spaced)).toUpperCase(Locale.ROOT);
    if (name.isEmpty()) {
      return text.isEmpty() ? "EMPTY" : "VALUE_" + hash(text);
    }
    return Character.isJavaIdentifierStart(name.charAt(0)) ? name : "_" + name;
  }

  private static List<String> words(String text) {
    List<String> out = new ArrayList<>();
    StringBuilder word = new StringBuilder();
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (Character.isLetterOrDigit(c) && !Character.isSurrogate(c)) {
        word.append(c);
      } else if (!word.isEmpty()) {
        out.add(word.toString());
        word.setLength(0);
      }
    }
    if (!word.isEmpty()) {
      out.add(word.toString());
    }
    return out;
  }

  static String capital(String word) {
    return word.isEmpty() ? word : word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1);
  }

  /** Lowers the capitals a word starts with: {@code URLPath} becomes {@code urlPath}. */
  private static String small(String word) {
    int end = 0;
    while (end < word.length() && Character.isUpperCase(word.charAt(end))) {
      end++;
    }
    if (end > 1 && end < word.length() && Character.isLowerCase(word.charAt(end))) {
      end--;
    }
    return word.substring(0, end).toLowerCase(Locale.ROOT) + word.substring(end);
  }

  private static String unescape(String token) {
    return token.replace("~1", "/").replace("~0", "~");
  }

  static String escape(String name) {
    return Dialect.escape(name);
  }
}
