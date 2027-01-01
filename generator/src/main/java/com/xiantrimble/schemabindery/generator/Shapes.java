package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.generator.Facts.Kind;
import com.xiantrimble.schemabindery.generator.JavaType.Form;
import com.xiantrimble.schemabindery.generator.JavaType.Generated;
import com.xiantrimble.schemabindery.generator.JavaType.Key;
import com.xiantrimble.schemabindery.generator.JavaType.ListOf;
import com.xiantrimble.schemabindery.generator.JavaType.MapOf;
import com.xiantrimble.schemabindery.generator.JavaType.Scalar;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.Patterns;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import com.xiantrimble.schemabindery.runtime.Validator;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Decides which Java type a schema gets.
 *
 * <p>The rule is to start from what the schema rules out and pick the narrowest type that covers the
 * rest. A type promises only what the schema guarantees. Everything finer is checked at run time.
 *
 * <p>Three choices go further than that, because the strict answer would be {@code Object} almost
 * everywhere: a schema that lists properties but no type is taken to be about objects, an {@code
 * integer} without bounds is a {@code Long}, and a property that only a {@code then} describes has
 * the type it gets there. Strict types leave them out.
 */
final class Shapes {
  private static final Set<String> SHAPING =
      Set.of("enum", "const", "properties", "patternProperties", "items", "prefixItems");
  private static final EnumSet<Kind> VALUES = EnumSet.complementOf(EnumSet.of(Kind.NULL));

  private final SchemaStore store;
  private final Facts facts;
  private final Map<Location, JavaType> known = new HashMap<>();
  private final Map<Location, JavaType> answers = new HashMap<>();
  private final Map<Location, JavaType> contents = new HashMap<>();
  private final Map<Location, JavaType> guesses = new HashMap<>();
  private final Map<Key, List<Member>> members = new HashMap<>();
  private Set<Location> used = new HashSet<>();

  private final boolean strictTypes;
  private final Linked linked;

  Shapes(SchemaStore store, Options options, Linked linked) {
    this.strictTypes = options.strictTypes();
    this.linked = linked;
    this.store = store;
    this.facts = new Facts(store);
  }

  /** Whether a schema's type must fit every value. A class from elsewhere stays what it is. */
  private boolean strict(Location schema) {
    return linked.has(schema) ? linked.isStrict(schema) : strictTypes;
  }

  /**
   * A member of a generated class.
   *
   * @param schema the first place that describes it
   * @param from that place as seen from the class, empty if it is the class's own
   * @param also the other places whose description always applies
   */
  record Member(
      String name,
      JavaType type,
      boolean nullable,
      boolean required,
      Location schema,
      String from,
      List<String> also) {}

  /** A map for the properties that match a pattern. */
  record Matching(String pattern, JavaType value) {}

  /**
   * A class with a member per property.
   *
   * @param bases the classes it builds on. It repeats their members and can share an interface with
   *     each.
   */
  record ObjectPlan(
      List<Generated> bases, List<Member> members, List<Matching> matching, JavaType others) {}

  /** A class with a member per position. */
  record TuplePlan(List<Member> positions, JavaType rest) {}

  /** A sealed interface's possible types, in the order they are tried. */
  record Branch(JavaType type, List<String> when, String at) {}

  // The type of a schema

  boolean nullable(Location schema) {
    return facts.of(schema).possible().contains(Kind.NULL);
  }

  JavaType typeOf(Location schema) {
    JavaType found = known.get(schema);
    if (found == null && guesses.isEmpty()) {
      found = answers.get(schema);
    }
    if (found != null) {
      return found;
    }
    if (schema.schema() instanceof Boolean allowed) {
      return allowed ? JavaType.ANY : JavaType.NEVER;
    }
    if (guesses.containsKey(schema)) {
      used.add(schema);
      return guesses.get(schema);
    }
    return settle(schema);
  }

  /**
   * Finds the type of a schema that may contain itself. It starts from a guess, that the schema
   * gets a type of its own, and tries again with the outcome until the two agree.
   */
  private JavaType settle(Location schema) {
    Set<Location> outer = used;
    boolean first = guesses.isEmpty();
    JavaType guess = new Generated(new Key(schema, Form.UNION, false), Form.UNION);
    JavaType result = null;
    boolean settled = false;
    Set<Location> inner = new HashSet<>();
    for (int i = 0; i < 4 && !settled; i++) {
      used = new HashSet<>();
      guesses.put(schema, guess);
      result = compute(schema);
      guesses.remove(schema);
      inner = used;
      settled = !inner.remove(schema) || result.equals(guess);
      guess = result;
    }
    if (!settled) {
      // A list of itself, for example. A document has a class that can stand for it. Anywhere else
      // the inner one stays untyped.
      boolean document = schema.pointer().isEmpty();
      guess =
          document
              ? new Generated(new Key(schema, Form.WRAPPER, false), Form.WRAPPER)
              : JavaType.ANY;
      used = new HashSet<>();
      guesses.put(schema, guess);
      result = compute(schema);
      guesses.remove(schema);
      inner = used;
      inner.remove(schema);
      if (document) {
        contents.put(schema, result);
        result = guess;
      }
    }
    used = outer;
    used.addAll(inner);
    if (inner.isEmpty() && (settled || schema.pointer().isEmpty())) {
      known.put(schema, result);
    } else if (first) {
      // This depends on where the question started, so it only answers the same question again.
      answers.put(schema, result);
    }
    return result;
  }

  /** The class that a document gets, whatever its root allows. */
  Generated rootClass(Location root) {
    JavaType type = typeOf(root);
    if (type instanceof Generated generated && generated.key().schema().equals(root)) {
      return generated;
    }
    if (root.map() != null && type instanceof Generated generated && generated.form() == Form.OBJECT) {
      // The root only refers to an object described elsewhere. It gets the same members.
      return objectClass(root, false);
    }
    return new Generated(new Key(root, Form.WRAPPER, false), Form.WRAPPER);
  }

  /** The type of the value inside a document's wrapper class. */
  JavaType content(Location root) {
    JavaType type = typeOf(root);
    return contents.getOrDefault(root, type);
  }

  private JavaType compute(Location schema) {
    JavaType type = classify(schema);
    if (schema.pointer().isEmpty()
        && type instanceof Generated generated
        && generated.form() == Form.OBJECT
        && linked.has(generated.key().schema())
        && !linked.hasClass(generated.key())) {
      // A document elsewhere whose root only refers to an object that nothing else there uses. The
      // root's own class has the same members.
      return objectClass(schema, false);
    }
    return type;
  }

  private JavaType classify(Location schema) {
    if (schema.document().metaschema()) {
      return JavaType.ANY;
    }
    Location same = alias(schema);
    if (same != null) {
      return typeOf(same);
    }
    EnumSet<Kind> kinds = valueKinds(schema);
    if (kinds.isEmpty()) {
      return nullable(schema) ? JavaType.ANY : JavaType.NEVER;
    }
    JavaType listed = listedValues(schema);
    if (listed != null) {
      return listed;
    }
    if (kinds.equals(EnumSet.of(Kind.STRING))) {
      Map<String, Location> texts = knownTexts(schema);
      if (texts != null) {
        return texts.isEmpty()
            ? Scalar.STRING
            : new Generated(new Key(schema, Form.TEXT, false), Form.TEXT);
      }
    }
    boolean object = kinds.equals(EnumSet.of(Kind.OBJECT)) || !strict(schema) && kinds.equals(VALUES);
    if (object && !sureNames(schema).isEmpty()) {
      return objectClass(schema, false);
    }
    List<Branch> branches = branches(schema);
    if (branches != null) {
      Set<JavaType> types = new LinkedHashSet<>();
      branches.forEach(branch -> types.add(branch.type()));
      return types.size() == 1
          ? types.iterator().next()
          : new Generated(new Key(schema, Form.UNION, false), Form.UNION);
    }
    if (kinds.equals(EnumSet.of(Kind.OBJECT)) && !names(schema).isEmpty()) {
      return objectClass(schema, false);
    }
    if (kinds.equals(VALUES)) {
      return strict(schema) ? JavaType.ANY : impliedType(schema);
    }
    return single(kinds) ? kindType(schema, kinds, false) : JavaType.ANY;
  }

  /** The type of a schema that names no type and lists no properties. */
  private JavaType impliedType(Location schema) {
    for (Location part : together(schema)) {
      if (part.map().get("items") != null || part.map().get("prefixItems") != null) {
        return arrayType(schema, false);
      }
    }
    for (Location part : together(schema)) {
      if (part.map().get("additionalProperties") instanceof Map
          || !Facts.named(store, part, "patternProperties").isEmpty()) {
        return mapType(schema);
      }
    }
    return JavaType.ANY;
  }

  /**
   * The one schema that gives this one its type, if the rest of it only adds rules or descriptions,
   * as in a {@code $ref} with a {@code description} beside it.
   */
  private Location alias(Location schema) {
    if (shapes(schema)) {
      return null;
    }
    List<Location> links = new ArrayList<>(Facts.references(store, schema));
    if (!Facts.referenceStandsAlone(schema)) {
      if (Facts.hasOpenReference(store, schema)) {
        return null;
      }
      links.addAll(Facts.list(store, schema, "allOf"));
    }
    Location only = null;
    for (Location link : links) {
      if (!isAnything(link)) {
        if (only != null) {
          return null;
        }
        only = link;
      }
    }
    if (only == null
        || !valueKinds(only).equals(valueKinds(schema))
        || !names(only).equals(names(schema))) {
      return null;
    }
    return only;
  }

  /** True when a schema's own keywords say what the value looks like. */
  private boolean shapes(Location schema) {
    if (schema.map() == null || Facts.referenceStandsAlone(schema)) {
      return false;
    }
    for (String keyword : SHAPING) {
      if (schema.map().containsKey(keyword)) {
        return true;
      }
    }
    for (Group group : ownGroups(schema)) {
      for (Location branch : group.branches()) {
        if (shapes(branch) || branch.map() != null && !Facts.references(store, branch).isEmpty()) {
          return true;
        }
      }
    }
    return false;
  }

  /** True when a schema has nothing to say about types. */
  private boolean isAnything(Location schema) {
    if (schema.map() == null) {
      return Boolean.TRUE.equals(schema.schema());
    }
    for (Location part : together(schema)) {
      if (shapes(part)) {
        return false;
      }
    }
    return facts.of(schema).possible().size() == Kind.values().length;
  }

  private EnumSet<Kind> valueKinds(Location schema) {
    EnumSet<Kind> kinds = EnumSet.copyOf(facts.of(schema).possible());
    kinds.remove(Kind.NULL);
    return kinds;
  }

  private static boolean single(EnumSet<Kind> kinds) {
    return kinds.size() == 1 || kinds.equals(EnumSet.of(Kind.INTEGER, Kind.FRACTION));
  }

  private JavaType kindType(Location schema, EnumSet<Kind> kinds, boolean part) {
    if (kinds.contains(Kind.FRACTION)) {
      return Scalar.DECIMAL;
    }
    return switch (kinds.iterator().next()) {
      case BOOLEAN -> Scalar.BOOLEAN;
      case STRING -> Scalar.STRING;
      case INTEGER -> integerType(schema);
      case ARRAY -> arrayType(schema, part);
      case OBJECT -> names(schema).isEmpty() ? mapType(schema) : objectClass(schema, part);
      default -> JavaType.ANY;
    };
  }

  private static Generated objectClass(Location schema, boolean part) {
    return new Generated(new Key(schema, Form.OBJECT, part), Form.OBJECT);
  }

  private JavaType integerType(Location schema) {
    BigDecimal min = null;
    BigDecimal max = null;
    for (Location part : together(schema)) {
      for (String keyword : List.of("minimum", "exclusiveMinimum")) {
        if (part.map().get(keyword) instanceof BigDecimal limit) {
          min = min == null ? limit : min.max(limit);
        }
      }
      for (String keyword : List.of("maximum", "exclusiveMaximum")) {
        if (part.map().get(keyword) instanceof BigDecimal limit) {
          max = max == null ? limit : max.min(limit);
        }
      }
    }
    BigDecimal longMin = BigDecimal.valueOf(Long.MIN_VALUE);
    BigDecimal longMax = BigDecimal.valueOf(Long.MAX_VALUE);
    if (min != null && min.compareTo(longMin) < 0 || max != null && max.compareTo(longMax) > 0) {
      return Scalar.BIG_INTEGER;
    }
    if (min != null
        && max != null
        && min.compareTo(BigDecimal.valueOf(Integer.MIN_VALUE)) >= 0
        && max.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0) {
      return Scalar.INTEGER;
    }
    boolean unbounded = min == null || max == null;
    return strict(schema) && unbounded ? Scalar.BIG_INTEGER : Scalar.LONG;
  }

  // Values that the schema lists

  /**
   * The values that {@code enum}, {@code const} and lists of constants leave, or {@code null} if
   * there is none of them.
   */
  List<Object> enumValues(Location schema) {
    return enumValues(schema, true);
  }

  private List<Object> enumValues(Location schema, boolean constants) {
    List<List<?>> lists = new ArrayList<>();
    for (Location part : together(schema)) {
      lists.addAll(ownValues(part));
      if (constants) {
        ownGroups(part).stream().map(this::constants).filter(Objects::nonNull).forEach(lists::add);
      }
    }
    if (lists.isEmpty()) {
      return null;
    }
    EnumSet<Kind> possible = facts.of(schema).possible();
    List<Object> out = new ArrayList<>();
    for (Object value : lists.get(0)) {
      if (possible.contains(Facts.kind(value))
          && lists.stream().allMatch(list -> list.stream().anyMatch(v -> Json.equal(v, value)))
          && out.stream().noneMatch(v -> Json.equal(v, value))) {
        out.add(value);
      }
    }
    return out;
  }

  /**
   * The values of an {@code anyOf} or {@code oneOf} that lists constants, each with a description
   * perhaps, or {@code null} if it holds anything else. A branch may list several values, unless it
   * leads to an enum defined elsewhere, which keeps a type of its own.
   */
  private List<Object> constants(Group group) {
    List<Object> out = new ArrayList<>();
    for (Location branch : group.branches()) {
      if (branch.map() == null) {
        return null;
      }
      List<Object> values = enumValues(branch, false);
      if (values == null && valueKinds(branch).isEmpty() && nullable(branch)) {
        out.add(null);
        continue;
      }
      if (values == null || values.size() > 1 && !Facts.references(store, branch).isEmpty()) {
        return null;
      }
      out.addAll(values);
    }
    return out.stream().filter(Objects::nonNull).map(Json::normalize).distinct().count() > 1
        ? out
        : null;
  }

  /** The branch that stands for one constant, or {@code null}. */
  Location constantBranch(Location schema, Object value) {
    for (Group group : groups(schema)) {
      if (constants(group) != null) {
        for (Location branch : group.branches()) {
          List<Object> values = enumValues(branch, false);
          if (values != null && values.size() == 1 && Json.equal(values.get(0), value)) {
            return branch;
          }
        }
      }
    }
    return null;
  }

  /**
   * The strings that a schema names among the ones it allows, as in {@code {"anyOf": [{"enum":
   * ["MIT"]}, {"type": "string"}]}}, each with the branch that describes it, or {@code null} if the
   * schema isn't like that. Strings that break one of its other rules are left out.
   */
  Map<String, Location> knownTexts(Location schema) {
    Map<String, Location> out = new LinkedHashMap<>();
    boolean named = false;
    for (Group group : groups(schema)) {
      boolean open = false;
      Map<String, Location> found = new LinkedHashMap<>();
      for (Location branch : group.branches()) {
        List<Object> values = branch.map() == null ? null : enumValues(branch);
        if (values == null) {
          open |= facts.of(branch).possible().contains(Kind.STRING);
          continue;
        }
        for (Object value : values) {
          if (value instanceof String text) {
            found.putIfAbsent(text, values.size() == 1 ? branch : null);
          }
        }
      }
      if (open && !found.isEmpty()) {
        named = true;
        found.forEach(out::putIfAbsent);
      }
    }
    if (!named) {
      return null;
    }
    Validator validator = new Validator(store);
    out.keySet().removeIf(text -> !validator.isValid(schema, text));
    return out;
  }

  private static List<List<?>> ownValues(Location part) {
    List<List<?>> out = new ArrayList<>();
    if (!part.dialect().validation()) {
      return out;
    }
    if (hasConst(part)) {
      List<Object> one = new ArrayList<>();
      one.add(part.map().get("const"));
      out.add(one);
    }
    if (part.map().get("enum") instanceof List<?> values) {
      out.add(values);
    }
    return out;
  }

  private static boolean hasConst(Location part) {
    return part.map().containsKey("const") && part.dialect().draft().from(Draft.DRAFT_6);
  }

  private JavaType listedValues(Location schema) {
    List<Object> values = enumValues(schema);
    if (values == null) {
      return null;
    }
    values.removeIf(value -> value == null);
    if (values.isEmpty()) {
      return JavaType.ANY;
    }
    if (values.stream().allMatch(Boolean.class::isInstance)) {
      return Scalar.BOOLEAN;
    }
    List<Location> owners = new ArrayList<>();
    boolean constant = false;
    for (Location part : together(schema)) {
      if (!ownValues(part).isEmpty()
          || ownGroups(part).stream().anyMatch(group -> constants(group) != null)) {
        owners.add(part);
        constant |= hasConst(part);
      }
    }
    if (constant) {
      return typeOfValue(values.get(0));
    }
    Location owner = owners.size() == 1 ? owners.get(0) : schema;
    return new Generated(new Key(owner, Form.ENUM, false), Form.ENUM);
  }

  private static JavaType typeOfValue(Object value) {
    return switch (Facts.kind(value)) {
      case STRING -> Scalar.STRING;
      case BOOLEAN -> Scalar.BOOLEAN;
      case INTEGER -> {
        BigDecimal number = (BigDecimal) value;
        yield number.abs().compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) <= 0
            ? Scalar.LONG
            : Scalar.BIG_INTEGER;
      }
      case FRACTION -> Scalar.DECIMAL;
      case ARRAY -> new ListOf(JavaType.ANY);
      case OBJECT -> new MapOf(JavaType.ANY);
      case NULL -> JavaType.ANY;
    };
  }

  /** The value a property must have, or {@code null} if there is a choice. */
  Object constant(Location schema) {
    List<Object> values = schema.map() == null ? null : enumValues(schema);
    return values != null && values.size() == 1 ? values.get(0) : null;
  }

  // Schemas that apply together, and those that are alternatives

  /**
   * The schemas that all apply to the same value: this one, what its {@code $ref} leads to, and the
   * branches of {@code allOf}, all the way down. Booleans are left out.
   */
  private List<Location> together(Location schema) {
    Set<Location> out = new LinkedHashSet<>();
    collect(schema, out, new HashSet<>());
    return List.copyOf(out);
  }

  private void collect(Location schema, Set<Location> out, Set<Location> seen) {
    if (schema.map() == null || !seen.add(schema)) {
      return;
    }
    if (!Facts.referenceStandsAlone(schema)) {
      out.add(schema);
    }
    Facts.references(store, schema).forEach(target -> collect(target, out, seen));
    if (!Facts.referenceStandsAlone(schema)) {
      Facts.list(store, schema, "allOf").forEach(branch -> collect(branch, out, seen));
    }
  }

  /** The alternatives of one {@code anyOf} or {@code oneOf}. */
  private record Group(Location owner, String keyword, List<Location> branches) {}

  private List<Group> ownGroups(Location schema) {
    List<Group> out = new ArrayList<>();
    for (String keyword : List.of("anyOf", "oneOf")) {
      List<Location> branches = Facts.list(store, schema, keyword);
      if (!branches.isEmpty()) {
        out.add(new Group(schema, keyword, branches));
      }
    }
    return out;
  }

  private List<Group> groups(Location schema) {
    List<Group> out = new ArrayList<>();
    together(schema).forEach(part -> out.addAll(ownGroups(part)));
    return out;
  }

  /**
   * The types a schema's values are split into, or {@code null} if no split helps.
   *
   * <p>Either the branches of the schema's one {@code anyOf} or {@code oneOf}, or the kinds of value
   * it allows.
   */
  List<Branch> branches(Location schema) {
    List<Group> groups = groups(schema);
    groups.removeIf(group -> group.branches().stream().noneMatch(branch -> !isAnything(branch)));
    if (groups.size() == 1) {
      List<Branch> branches = alternatives(schema, groups.get(0));
      if (branches != null && !branches.isEmpty()) {
        return branches;
      }
    }
    return kindBranches(schema);
  }

  private List<Branch> alternatives(Location schema, Group group) {
    String at = group.owner().pointer();
    if (group.owner().document() != schema.document() || !at.startsWith(schema.pointer())) {
      return null;
    }
    EnumSet<Kind> allowed = valueKinds(schema);
    JavaType around =
        single(allowed) && names(schema).isEmpty()
            ? kindType(schema, allowed, false)
            : JavaType.ANY;
    List<Branch> out = new ArrayList<>();
    Set<JavaType> types = new HashSet<>();
    for (Location branch : group.branches()) {
      EnumSet<Kind> kinds = valueKinds(branch);
      kinds.retainAll(allowed);
      if (kinds.isEmpty()) {
        continue;
      }
      JavaType type = meet(around, typeOf(branch));
      if (type instanceof JavaType.Any) {
        return null;
      }
      if (type instanceof JavaType.Never) {
        continue;
      }
      types.add(type);
      out.add(
          new Branch(
              type, List.of(), branch.pointer().substring(schema.pointer().length())));
    }
    return out;
  }

  /**
   * A word for one of the alternatives of an {@code anyOf} or {@code oneOf}, or {@code null}.
   *
   * <p>That is the value of its tag, a property with one fixed text that no other alternative
   * gives it, or else a required property that no other alternative mentions.
   */
  String optionName(List<Location> branches, int position) {
    Location branch = branches.get(position);
    if (names(branch).isEmpty()) {
      return null;
    }
    String found = null;
    int most = 1;
    for (Map.Entry<String, String> tag : fixedTexts(branch).entrySet()) {
      int with = 0;
      int same = 0;
      for (Location other : branches) {
        String text = fixedTexts(other).get(tag.getKey());
        with += text == null ? 0 : 1;
        same += tag.getValue().equals(text) ? 1 : 0;
      }
      if (same == 1 && with > most) {
        found = tag.getValue();
        most = with;
      }
    }
    if (found != null) {
      return found;
    }
    for (Location part : together(branch)) {
      if (part.map().get("required") instanceof List<?> required) {
        for (Object name : required) {
          boolean alone = true;
          for (int i = 0; i < branches.size(); i++) {
            alone &= i == position || !names(branches.get(i)).contains(name);
          }
          if (alone && branches.size() > 1 && name instanceof String text) {
            return text;
          }
        }
      }
    }
    return null;
  }

  /** The properties for which a schema allows a single text, sorted by name. */
  private Map<String, String> fixedTexts(Location schema) {
    Map<String, String> out = new java.util.TreeMap<>();
    for (Location part : together(schema)) {
      Facts.named(store, part, "properties")
          .forEach(
              (name, value) -> {
                if (constant(value) instanceof String text) {
                  out.put(name, text);
                }
              });
    }
    return out;
  }

  private List<Branch> kindBranches(Location schema) {
    EnumSet<Kind> kinds = valueKinds(schema);
    if (kinds.equals(VALUES) || single(kinds) || kinds.isEmpty()) {
      return null;
    }
    List<Branch> out = new ArrayList<>();
    for (Kind kind : List.of(Kind.STRING, Kind.BOOLEAN, Kind.INTEGER, Kind.ARRAY, Kind.OBJECT)) {
      if (kind == Kind.INTEGER && kinds.contains(Kind.FRACTION)) {
        out.add(new Branch(Scalar.DECIMAL, List.of("number"), ""));
      } else if (kinds.contains(kind)) {
        String name = kind.name().toLowerCase(java.util.Locale.ROOT);
        out.add(new Branch(kindType(schema, EnumSet.of(kind), true), List.of(name), ""));
      }
    }
    return out;
  }

  // Objects

  /** Every property that a schema mentions, wherever it does so, in the schema's order. */
  Set<String> names(Location schema) {
    Set<String> out = new LinkedHashSet<>();
    names(schema, out, new HashSet<>(), Mentions.ALL);
    return out;
  }

  /** The properties that a schema mentions outside of alternatives and conditions. */
  private Set<String> sureNames(Location schema) {
    Set<String> out = new LinkedHashSet<>();
    names(schema, out, new HashSet<>(), Mentions.SURE);
    return out;
  }

  /** Which mentions of a property count. */
  private enum Mentions {
    /** Those that always apply. */
    SURE,
    /** Also those in alternatives, and in conditions themselves. */
    WITHOUT_OUTCOMES,
    /** Also those that a condition or another property brings with it. */
    ALL
  }

  private void names(
      Location schema, Set<String> out, Set<Location> seen, Mentions which) {
    if (schema.map() == null || !seen.add(schema)) {
      return;
    }
    List<Location> next = new ArrayList<>(Facts.references(store, schema));
    if (!Facts.referenceStandsAlone(schema)) {
      out.addAll(Facts.named(store, schema, "properties").keySet());
      next.addAll(Facts.list(store, schema, "allOf"));
      if (which != Mentions.SURE) {
        ownGroups(schema).forEach(group -> next.addAll(group.branches()));
        Location condition = Facts.single(store, schema, "if");
        if (condition != null) {
          next.add(condition);
        }
      }
      if (which == Mentions.ALL) {
        next.addAll(outcomes(schema));
      }
    }
    next.forEach(location -> names(location, out, seen, which));
  }

  /** The schemas that apply only when a condition holds or fails, or another property is there. */
  private List<Location> outcomes(Location schema) {
    List<Location> out = new ArrayList<>();
    if (schema.map().containsKey("if")) {
      for (String keyword : List.of("then", "else")) {
        Location location = Facts.single(store, schema, keyword);
        if (location != null) {
          out.add(location);
        }
      }
    }
    out.addAll(Facts.named(store, schema, "dependentSchemas").values());
    out.addAll(Facts.named(store, schema, "dependencies").values());
    return out;
  }

  /** What is known about a part of a value: its type, and whether it can be null. */
  private record Known(JavaType type, boolean nullable) {
    static final Known NOTHING = new Known(JavaType.ANY, true);
    static final Known IMPOSSIBLE = new Known(JavaType.NEVER, false);
  }

  private Known known(Location schema) {
    return new Known(typeOf(schema), nullable(schema));
  }

  private Known both(Known a, Known b) {
    return new Known(meet(a.type, b.type), a.nullable && b.nullable);
  }

  private Known either(Known a, Known b) {
    return new Known(join(a.type, b.type), a.nullable || b.nullable);
  }

  /**
   * Walks a schema and everything that applies with it, combining what each says about one part of
   * the value.
   */
  private Known about(
      Location schema, Kind container, Function<Location, Known> own, Set<Location> seen) {
    if (schema.schema() instanceof Boolean allowed) {
      return allowed ? Known.NOTHING : Known.IMPOSSIBLE;
    }
    if (!facts.of(schema).possible().contains(container)) {
      return Known.IMPOSSIBLE;
    }
    if (!seen.add(schema)) {
      return Known.NOTHING;
    }
    Known out = Known.NOTHING;
    if (!Facts.referenceStandsAlone(schema)) {
      out = both(out, own.apply(schema));
    }
    for (Location target : Facts.references(store, schema)) {
      out = both(out, about(target, container, own, seen));
    }
    if (!Facts.referenceStandsAlone(schema)) {
      for (Location branch : Facts.list(store, schema, "allOf")) {
        out = both(out, about(branch, container, own, seen));
      }
      for (Group group : ownGroups(schema)) {
        Known any = Known.IMPOSSIBLE;
        for (Location branch : group.branches()) {
          any = either(any, about(branch, container, own, seen));
        }
        out = both(out, any);
      }
      Location condition = Facts.single(store, schema, "if");
      if (condition != null) {
        Known then = about(condition, container, own, seen);
        Location first = Facts.single(store, schema, "then");
        Location second = Facts.single(store, schema, "else");
        then = first == null ? then : both(then, about(first, container, own, seen));
        Known otherwise =
            second == null ? Known.NOTHING : about(second, container, own, seen);
        out = both(out, either(then, otherwise));
      }
    }
    seen.remove(schema);
    return out;
  }

  private Known property(Location schema, String name) {
    Known out = about(schema, Kind.OBJECT, part -> ownProperty(part, name), new HashSet<>());
    if (strict(schema) || !(out.type() instanceof JavaType.Any)) {
      return out;
    }
    JavaType described = outcomeType(schema, name);
    return described == null ? out : new Known(described, out.nullable());
  }

  /**
   * The type of a property that only the outcomes of conditions describe, if they agree on one, or
   * else {@code null}. The schema allows any value for it when no condition holds.
   */
  private JavaType outcomeType(Location schema, String name) {
    Set<String> elsewhere = new HashSet<>();
    names(schema, elsewhere, new HashSet<>(), Mentions.WITHOUT_OUTCOMES);
    if (elsewhere.contains(name)) {
      return null;
    }
    JavaType out = JavaType.NEVER;
    for (Location part : together(schema)) {
      for (Location outcome : outcomes(part)) {
        if (names(outcome).contains(name)) {
          out = join(out, property(outcome, name).type());
        }
      }
    }
    return out instanceof JavaType.Any || out instanceof JavaType.Never ? null : out;
  }

  private Known ownProperty(Location part, String name) {
    Known out = Known.NOTHING;
    boolean mentioned = false;
    Location declared = Facts.named(store, part, "properties").get(name);
    if (declared != null) {
      mentioned = true;
      out = known(declared);
    }
    for (Map.Entry<String, Location> pattern :
        Facts.named(store, part, "patternProperties").entrySet()) {
      if (Patterns.compile(pattern.getKey()).matcher(name).find()) {
        mentioned = true;
        out = both(out, known(pattern.getValue()));
      }
    }
    Location others = Facts.single(store, part, "additionalProperties");
    return mentioned || others == null ? out : known(others);
  }

  /** The type of properties that no part of the schema mentions, by name or by pattern. */
  private JavaType others(Location schema) {
    JavaType out = JavaType.ANY;
    for (Location part : together(schema)) {
      Location others = Facts.single(store, part, "additionalProperties");
      if (others != null) {
        out = meet(out, typeOf(others));
      }
    }
    return out;
  }

  private JavaType mapType(Location schema) {
    JavaType value = others(schema);
    for (Matching matching : matching(schema)) {
      value = join(value, matching.value());
    }
    return new MapOf(value instanceof JavaType.Never ? JavaType.ANY : value);
  }

  private List<Matching> matching(Location schema) {
    Map<String, JavaType> out = new java.util.TreeMap<>();
    for (Location part : together(schema)) {
      Facts.named(store, part, "patternProperties")
          .forEach((pattern, value) -> out.merge(pattern, typeOf(value), this::meet));
    }
    List<Matching> list = new ArrayList<>();
    out.forEach((pattern, type) -> list.add(new Matching(pattern, type)));
    return list;
  }

  private Set<String> required(Location schema) {
    Set<String> out = new HashSet<>();
    for (Location part : together(schema)) {
      if (part.map().get("required") instanceof List<?> names) {
        names.forEach(name -> out.add(String.valueOf(name)));
      }
    }
    return out;
  }

  /** The properties that a schema requires and that no member stands for, sorted. */
  List<String> requiredElsewhere(Key key) {
    Set<String> out = new java.util.TreeSet<>(required(key.schema()));
    members(key).forEach(member -> out.remove(member.name()));
    return List.copyOf(out);
  }

  /** How many items a list must have. */
  private int least(Location schema) {
    int out = 0;
    for (Location part : together(schema)) {
      if (part.map().get("minItems") instanceof BigDecimal least) {
        out = Math.max(out, least.min(BigDecimal.valueOf(Integer.MAX_VALUE)).intValue());
      }
    }
    return out;
  }

  ObjectPlan objectPlan(Key key) {
    Location schema = key.schema();
    return new ObjectPlan(
        key.part() ? List.of() : bases(key), members(key), matching(schema), others(schema));
  }

  private List<Member> members(Key key) {
    List<Member> known = members.get(key);
    if (known != null) {
      return known;
    }
    Location schema = key.schema();
    Set<String> required = required(schema);
    Map<String, Location> own = Facts.referenceStandsAlone(schema)
        ? Map.of()
        : Facts.named(store, schema, "properties");
    Map<String, List<Location>> described = new HashMap<>();
    for (Location part : together(schema)) {
      Facts.named(store, part, "properties")
          .forEach((name, at) -> described.computeIfAbsent(name, n -> new ArrayList<>()).add(at));
    }
    List<Member> out = new ArrayList<>();
    for (String name : names(schema)) {
      Known property = property(schema, name);
      boolean never = property.type() instanceof JavaType.Never && !property.nullable();
      if (never && !own.containsKey(name)) {
        continue;
      }
      Location declared = own.containsKey(name) ? own.get(name) : declaration(schema, name);
      out.add(
          new Member(
              name,
              never ? JavaType.ANY : property.type(),
              !never && property.nullable(),
              required.contains(name),
              declared,
              own.containsKey(name) && !key.part() ? "" : from(schema, declared),
              described.getOrDefault(name, List.of()).stream()
                  .filter(place -> !place.equals(declared))
                  .map(place -> from(schema, place))
                  .toList()));
    }
    members.put(key, out);
    return out;
  }

  /** The first place that declares a property. */
  private Location declaration(Location schema, String name) {
    Set<Location> seen = new LinkedHashSet<>();
    names(schema, new LinkedHashSet<>(), seen, Mentions.ALL);
    for (Location part : seen) {
      if (!Facts.referenceStandsAlone(part)) {
        Location declared = Facts.named(store, part, "properties").get(name);
        if (declared != null) {
          return declared;
        }
      }
    }
    throw new IllegalStateException("Nothing declares " + name + " in " + schema);
  }

  /** A pointer from the class's schema if the property is declared inside it, or else its address. */
  private static String from(Location schema, Location declared) {
    return declared.document() == schema.document()
            && declared.pointer().startsWith(schema.pointer() + "/")
        ? declared.pointer().substring(schema.pointer().length())
        : declared.toString();
  }

  /**
   * The classes that a schema builds on, with {@code allOf} or with keywords beside a {@code $ref}.
   *
   * <p>They count if the schema has all their properties, with types that can stand in for theirs.
   */
  private List<Generated> bases(Key key) {
    Set<Location> targets = new LinkedHashSet<>();
    references(key.schema(), targets, new HashSet<>());
    Map<String, JavaType> types = new HashMap<>();
    members(key).forEach(member -> types.put(member.name(), member.type()));
    Set<Generated> out = new LinkedHashSet<>();
    for (Location target : targets) {
      if (typeOf(target) instanceof Generated base
          && base.form() == Form.OBJECT
          && !base.key().part()
          && !base.key().equals(key)
          && members(base.key()).stream()
              .allMatch(
                  theirs ->
                      theirs.type() instanceof JavaType.Any && types.containsKey(theirs.name())
                          || theirs.type().equals(types.get(theirs.name())))) {
        out.add(base);
      }
    }
    return List.copyOf(out);
  }

  /** What a schema refers to itself, or in an {@code allOf}, however deep that is nested. */
  private void references(Location schema, Set<Location> out, Set<Location> seen) {
    if (schema.map() == null || !seen.add(schema)) {
      return;
    }
    out.addAll(Facts.references(store, schema));
    if (!Facts.referenceStandsAlone(schema)) {
      Facts.list(store, schema, "allOf").forEach(branch -> references(branch, out, seen));
    }
  }

  // Arrays

  private static final int REST = -1;

  private Known item(Location schema, int position) {
    return about(schema, Kind.ARRAY, part -> ownItem(part, position), new HashSet<>());
  }

  private Known ownItem(Location part, int position) {
    List<Location> first = positions(part);
    if (position >= 0 && position < first.size()) {
      return known(first.get(position));
    }
    Location rest = Facts.single(store, part, "items");
    if (rest == null && part.map().get("items") instanceof List) {
      rest = Facts.single(store, part, "additionalItems");
    }
    return rest == null ? Known.NOTHING : known(rest);
  }

  private List<Location> positions(Location part) {
    return Facts.list(
        store,
        part,
        part.dialect().draft().from(Draft.DRAFT_2020_12) ? "prefixItems" : "items");
  }

  private int tupleSize(Location schema) {
    int size = 0;
    for (Location part : together(schema)) {
      size = Math.max(size, positions(part).size());
    }
    return size;
  }

  private JavaType arrayType(Location schema, boolean part) {
    Known rest = item(schema, REST);
    int size = tupleSize(schema);
    JavaType common = size > 0 ? item(schema, 0).type() : null;
    boolean same = true;
    for (int i = 1; i < size; i++) {
      same &= item(schema, i).type().equals(common);
    }
    if (size == 0) {
      return new ListOf(rest.type() instanceof JavaType.Never ? JavaType.ANY : rest.type());
    }
    if (same && (rest.type().equals(common) || rest.type() instanceof JavaType.Never)) {
      return new ListOf(common instanceof JavaType.Never ? JavaType.ANY : common);
    }
    return new Generated(new Key(schema, Form.TUPLE, part), Form.TUPLE);
  }

  TuplePlan tuplePlan(Key key) {
    List<Member> members = new ArrayList<>();
    for (int i = 0; i < tupleSize(key.schema()); i++) {
      Known known = item(key.schema(), i);
      Location declared = null;
      for (Location part : together(key.schema())) {
        List<Location> positions = positions(part);
        if (declared == null && i < positions.size()) {
          declared = positions.get(i);
        }
      }
      members.add(
          new Member(
              Integer.toString(i),
              known.type() instanceof JavaType.Never ? JavaType.ANY : known.type(),
              known.nullable(),
              i < least(key.schema()),
              declared,
              from(key.schema(), declared),
              List.of()));
    }
    return new TuplePlan(members, item(key.schema(), REST).type());
  }

  // Combining types

  /** A type for values that have both types. */
  private JavaType meet(JavaType a, JavaType b) {
    if (a.equals(b) || b instanceof JavaType.Any || a instanceof JavaType.Never) {
      return a;
    }
    if (a instanceof JavaType.Any || b instanceof JavaType.Never) {
      return b;
    }
    if (a instanceof Scalar x && b instanceof Scalar y) {
      return x.isNumber() && y.isNumber() ? (x.compareTo(y) < 0 ? x : y) : JavaType.NEVER;
    }
    if (a instanceof ListOf x && b instanceof ListOf y) {
      return new ListOf(orAny(meet(x.item(), y.item())));
    }
    if (a instanceof MapOf x && b instanceof MapOf y) {
      return new MapOf(orAny(meet(x.value(), y.value())));
    }
    // Any of the types covers the values they share, so the most telling one wins.
    return rank(a) >= rank(b) ? a : b;
  }

  /** An empty list has no items, whatever their type. */
  private static JavaType orAny(JavaType type) {
    return type instanceof JavaType.Never ? JavaType.ANY : type;
  }

  private static int rank(JavaType type) {
    if (type instanceof Generated generated) {
      return switch (generated.form()) {
        case ENUM -> 6;
        case TEXT -> 5;
        case OBJECT, TUPLE -> 4;
        case WRAPPER -> 1;
        case UNION, SHARED -> 0;
      };
    }
    return type instanceof Scalar ? 3 : 2;
  }

  /** A type for values that have either type. */
  private JavaType join(JavaType a, JavaType b) {
    if (a.equals(b) || b instanceof JavaType.Never) {
      return a;
    }
    if (a instanceof JavaType.Never) {
      return b;
    }
    if (a instanceof Scalar x && b instanceof Scalar y && x.isNumber() && y.isNumber()) {
      return x.compareTo(y) > 0 ? x : y;
    }
    if (a instanceof ListOf x && b instanceof ListOf y) {
      return new ListOf(join(x.item(), y.item()));
    }
    if (a instanceof MapOf x && b instanceof MapOf y) {
      return new MapOf(join(x.value(), y.value()));
    }
    boolean open = isOpenText(a) || isOpenText(b);
    return open && isText(a) && isText(b) ? Scalar.STRING : JavaType.ANY;
  }

  private static boolean isOpenText(JavaType type) {
    return type == Scalar.STRING
        || type instanceof Generated generated && generated.form() == Form.TEXT;
  }

  private boolean isText(JavaType type) {
    return isOpenText(type)
        || type instanceof Generated generated
            && generated.form() == Form.ENUM
            && enumValues(generated.key().schema()).stream()
                .allMatch(value -> value == null || value instanceof String);
  }
}
