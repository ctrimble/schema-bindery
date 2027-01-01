package com.xiantrimble.schemabindery.generator;

import com.palantir.javapoet.ClassName;
import com.xiantrimble.schemabindery.generator.JavaType.Form;
import com.xiantrimble.schemabindery.generator.JavaType.Key;
import com.xiantrimble.schemabindery.runtime.Dialect;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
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
  /** The simple name of the class that lists the documents. */
  static final String CATALOG = "Schemas";

  private final String basePackage;
  private final Linked linked;
  private final Map<Key, ClassName> names = new HashMap<>();
  private final Set<ClassName> all = new HashSet<>();
  private final Map<Key, Key> containers = new HashMap<>();

  /** The types side by side in the class of a document, by its address. */
  private final Map<String, List<Key>> members = new HashMap<>();

  private final Map<String, ClassName> outers = new HashMap<>();
  private final Map<String, String> roots = new HashMap<>();

  /**
   * A type that is being written.
   *
   * @param hidden the names of the types inside it and of those it inherits
   * @param unknown the types inside it that JavaPoet doesn't know about yet
   * @param self whether its own name means something else inside it
   */
  private record Scope(
      ClassName type, Set<String> hidden, Set<ClassName> unknown, boolean self) {}

  /** What each type that was written so far inherits. JavaPoet doesn't know about these. */
  private final Map<ClassName, Set<ClassName>> inherited = new HashMap<>();

  private final Deque<Scope> writing = new ArrayDeque<>();

  /** Finds a word for the alternative at a pointer, or {@code null}. */
  private final BiFunction<Location, String, String> options;

  Names(
      String basePackage,
      Collection<SchemaStore.Document> documents,
      Collection<Key> keys,
      Linked linked,
      BiFunction<Location, String, String> options) {
    this.options = options;
    this.linked = linked;
    this.basePackage = basePackage;
    Map<String, Key> whole = new HashMap<>();
    for (Key key : keys) {
      if (!key.part()) {
        whole.put(key.schema().toString(), key);
      }
    }
    Map<Key, List<Key>> nested = new HashMap<>();
    for (Key key : keys) {
      Key container = container(key, whole);
      if (container == null) {
        members.computeIfAbsent(key.schema().document().uri(), k -> new ArrayList<>()).add(key);
      } else {
        containers.put(key, container);
        nested.computeIfAbsent(container, k -> new ArrayList<>()).add(key);
      }
    }
    nameDocuments(documents);
    // Outer types first, since a nested type's name must differ from theirs.
    for (SchemaStore.Document document : documents) {
      List<Key> inside = members.getOrDefault(document.uri(), List.of());
      nameAll(outers.get(document.uri()), null, inside);
      inside.forEach(key -> nameNested(key, nested));
    }
    all.addAll(names.values());
  }

  ClassName of(Key key) {
    if (linked.has(key.schema())) {
      return linked.name(key);
    }
    ClassName name = names.get(key);
    if (name == null) {
      throw new IllegalStateException("No name for " + key);
    }
    return name;
  }

  /**
   * The name to write for a type inside another one. JavaPoet knows which names mean something else
   * there, except for those that the header of a record sees or that come from a supertype. Such a
   * type gets its whole name, from the class of the document on.
   */
  ClassName reference(Key key) {
    ClassName name = of(key);
    if (writing.isEmpty()) {
      return name;
    }
    Scope scope = writing.element();
    if (scope.self && isAround(scope.type, name)) {
      return whole(name);
    }
    if (name.enclosingClassName().equals(scope.type)
        || !name.topLevelClassName().equals(scope.type.topLevelClassName())
        || !scope.hidden.contains(name.simpleName()) && !startsWrong(name, scope)) {
      return name;
    }
    return whole(name);
  }

  /** The name to write for a type inside itself. */
  ClassName self(Key key) {
    ClassName name = of(key);
    return writing.element().self ? whole(name) : name;
  }

  private static ClassName whole(ClassName name) {
    List<String> all = name.simpleNames();
    return ClassName.get("", all.get(0), all.subList(1, all.size()).toArray(String[]::new));
  }

  /**
   * Whether JavaPoet would start to write a name with one that means another type there. It starts
   * with the innermost type that is right inside one around the place, such as {@code Order.Line}.
   */
  private boolean startsWrong(ClassName name, Scope scope) {
    for (ClassName start = name; start.enclosingClassName() != null; ) {
      ClassName around = start.enclosingClassName();
      if (around.equals(scope.type)) {
        return false;
      }
      if (isAround(around, scope.type) && !isHiddenBetween(start, scope.type)) {
        if (clashes(scope.unknown, start)) {
          return true;
        }
        for (ClassName each = scope.type; !each.equals(around); each = each.enclosingClassName()) {
          if (clashes(inherited.getOrDefault(each, Set.of()), start)) {
            return true;
          }
        }
        return false;
      }
      start = around;
    }
    return false;
  }

  /** Whether another type has the simple name of a type. */
  private static boolean clashes(Set<ClassName> types, ClassName name) {
    return types.stream()
        .anyMatch(type -> type.simpleName().equals(name.simpleName()) && !type.equals(name));
  }

  private static boolean isAround(ClassName outer, ClassName inner) {
    for (ClassName each = inner; each != null; each = each.enclosingClassName()) {
      if (each.equals(outer)) {
        return true;
      }
    }
    return false;
  }

  /** Whether a type further in, around a place, has a type of the same simple name inside. */
  private boolean isHiddenBetween(ClassName name, ClassName place) {
    for (ClassName each = place.enclosingClassName();
        !each.equals(name.enclosingClassName());
        each = each.enclosingClassName()) {
      if (all.contains(each.nestedClass(name.simpleName()))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Starts writing a type in which some simple names don't mean what they mean around it.
   *
   * @param hidden the names of the types inside it and of those it inherits
   * @param inherits the types that it inherits
   * @param unknown the types inside it that JavaPoet doesn't know about yet
   */
  void enter(Key key, Set<String> hidden, Set<ClassName> inherits, Set<ClassName> unknown) {
    ClassName name = of(key);
    inherited.put(name, inherits);
    writing.push(new Scope(name, hidden, unknown, clashes(inherits, name)));
  }

  void leave() {
    writing.pop();
  }

  /** The class around the types of a document. */
  ClassName of(SchemaStore.Document document) {
    return outers.get(document.uri());
  }

  /** The type that a type is written inside, or {@code null} if that is the document's class. */
  Key containerOf(Key key) {
    return containers.get(key);
  }

  /**
   * The type around a type. Those of the root and the definitions have none, so that they are side
   * by side. That lets each of them build on any other.
   */
  private static Key container(Key key, Map<String, Key> whole) {
    if (key.part() && key.form() != Form.SHARED) {
      return whole.get(key.schema().toString());
    }
    String all = key.schema().pointer();
    String pointer = all;
    while (!pointer.isEmpty()) {
      pointer = pointer.substring(0, pointer.lastIndexOf('/'));
      Key outer = whole.get(key.schema().document().uri() + "#" + pointer);
      if (outer != null) {
        return isDefinition(outer.schema().schema(), all.substring(pointer.length() + 1))
            ? null
            : outer;
      }
    }
    if (all.isEmpty()) {
      return null;
    }
    throw new IllegalStateException("No class for the document around " + key);
  }

  /** Keywords that put a schema to use where it is written. */
  private static final Set<String> INLINE =
      Set.of(
          "properties", "patternProperties", "additionalProperties", "unevaluatedProperties",
          "propertyNames", "items", "prefixItems", "additionalItems", "unevaluatedItems", "contains",
          "oneOf", "anyOf", "allOf", "not", "if", "then", "else", "dependentSchemas", "dependencies",
          "contentSchema");

  /** Whether the way from a schema to one inside it leads through a place that only holds schemas. */
  private static boolean isDefinition(Object from, String way) {
    Object value = from;
    String[] tokens = way.split("/", -1);
    for (int i = 0; i < tokens.length; i++) {
      String keyword = unescape(tokens[i]);
      if (!INLINE.contains(keyword)) {
        return true;
      }
      value = value instanceof Map<?, ?> map ? map.get(keyword) : null;
      if (i + 1 < tokens.length && hasStep(keyword, value)) {
        String step = unescape(tokens[++i]);
        value =
            value instanceof List<?> list
                ? list.get(Integer.parseInt(step))
                : ((Map<?, ?>) value).get(step);
      }
    }
    return false;
  }

  /** Whether a keyword's value holds several schemas, so that the next step picks one. */
  private static boolean hasStep(String keyword, Object value) {
    return value instanceof List
        || value instanceof Map
            && Set.of("properties", "$defs", "definitions", "patternProperties",
                    "dependentSchemas", "dependencies").contains(keyword);
  }

  // Documents

  /**
   * Names the class around each document's types after the file: {@code order.json} gives {@code
   * OrderSchema}, with {@code Order} inside.
   */
  private void nameDocuments(Collection<SchemaStore.Document> documents) {
    Map<String, List<String>> groups = new TreeMap<>();
    Map<String, ClassName> plain = new HashMap<>();
    for (SchemaStore.Document document : documents) {
      String uri = document.uri();
      boolean absolute = uri.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*");
      String path = uri.replaceFirst("[?#].*$", "").replaceFirst("/$", "");
      String file = path.substring(path.lastIndexOf('/') + 1);
      String folder = absolute || path.indexOf('/') < 0 ? "" : path.substring(0, path.lastIndexOf('/'));
      String name =
          typeName(file.replaceFirst("(?i)(\\.schema|\\.jsonschema)?\\.(json|jsonschema)$", ""));
      if (name.endsWith("Schema") && name.length() > "Schema".length()) {
        // The class around it says so.
        name = name.substring(0, name.length() - "Schema".length());
      }
      roots.put(uri, clear(name));
      ClassName outer = ClassName.get(packageName(folder), name + "Schema");
      plain.put(uri, outer);
      groups
          .computeIfAbsent(outer.toString().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
          .add(uri);
    }
    for (List<String> group : groups.values()) {
      for (String uri : group) {
        ClassName outer = plain.get(uri);
        outers.put(
            uri,
            group.size() == 1
                ? outer
                : ClassName.get(outer.packageName(), outer.simpleName() + "_" + hash(uri)));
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

  /** Where the class that lists the documents goes. No document's class ends like that. */
  ClassName catalog() {
    return ClassName.get(basePackage, CATALOG);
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
    nameAll(names.get(container), container, keys);
    keys.forEach(key -> nameNested(key, nested));
  }

  /** Names the types inside another one, or inside a document's class if there is no container. */
  private void nameAll(ClassName outer, Key container, List<Key> keys) {
    Set<String> outerNames = new HashSet<>();
    outer.simpleNames().forEach(name -> outerNames.add(name.toLowerCase(Locale.ROOT)));
    List<Candidate> candidates = new ArrayList<>();
    for (Key key : keys) {
      Candidate candidate = candidate(container, key);
      if (outerNames.contains(candidate.name.toLowerCase(Locale.ROOT))) {
        String free = unlike(outerNames, outer, container, candidate);
        candidate = new Candidate(key, free, null, candidate.rank, false);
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
        String longer = c.longer != null ? c.longer : longer(outer, container, c.name);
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
  }

  /** A name for a type that wants the name of a type around it. Java allows no such thing. */
  private static String unlike(
      Set<String> outerNames, ClassName outer, Key container, Candidate candidate) {
    for (String name :
        List.of(longer(outer, container, candidate.name), candidate.name + "Type")) {
      if (!outerNames.contains(name.toLowerCase(Locale.ROOT))) {
        return name;
      }
    }
    return candidate.name + "_" + hash(candidate.key.schema().toString());
  }

  private static String longer(ClassName outer, Key container, String name) {
    return container == null ? name + "Definition" : outer.simpleName() + name;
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
    if (key.schema().pointer().isEmpty()) {
      return new Candidate(key, roots.get(key.schema().document().uri()), null, -1, true);
    }
    // Reads the way from the container to the schema and names each step.
    StringBuilder name = new StringBuilder();
    // The same without the conditions on the way to a property.
    StringBuilder brief = new StringBuilder();
    Location from =
        container == null ? key.schema().document().location() : container.schema();
    Object value = from.schema();
    int rank = 2;
    boolean exact = false;
    String[] tokens =
        key.schema().pointer().substring(from.pointer().length() + 1).split("/", -1);
    // Where the name of the innermost definition starts.
    int definition = 0;
    for (int i = 0; i < tokens.length; i++) {
      String keyword = unescape(tokens[i]);
      Object inner = value instanceof Map<?, ?> map ? map.get(keyword) : null;
      boolean hasStep = i + 1 < tokens.length && hasStep(keyword, inner);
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
          if (container == null && !keyword.equals("properties")) {
            definition = before;
          }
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
              from.pointer()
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
    if (definition > 0) {
      return new Candidate(key, clear(name.substring(definition)), whole, 3, false);
    }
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
